package se.niska.smsbackup.gmail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** Gives OAuth access tokens. */
interface TokenProvider {
    suspend fun token(): String

    /** Called when the server says that [token] is not valid (HTTP 401). */
    suspend fun invalidate(token: String)
}

sealed class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The user must sign in again (no token, consent removed, scope missing). */
class AuthRequiredException(message: String, cause: Throwable? = null) : BackupException(message, cause)

/** Network problem, rate limit or server error. Try again later. */
class TransientException(message: String, cause: Throwable? = null) : BackupException(message, cause)

/** The request is wrong. Trying again does not help. */
class PermanentException(message: String) : BackupException(message)

data class InsertResult(val id: String, val threadId: String)

/** Minimal Gmail REST client: only label lookup/creation and message insert. */
class GmailClient(
    private val http: OkHttpClient,
    private val tokens: TokenProvider,
    private val gmailBase: HttpUrl = "https://gmail.googleapis.com/".toHttpUrl(),
    private val userInfoUrl: HttpUrl = "https://openidconnect.googleapis.com/v1/userinfo".toHttpUrl(),
    /** Waits before each new try when Gmail says "too many requests" or has a server error. */
    private val rateLimitRetries: List<Long> = listOf(1_000, 3_000, 10_000),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class Label(val id: String, val name: String)
    @Serializable private data class LabelList(val labels: List<Label> = emptyList())
    @Serializable private data class NewLabel(
        val name: String,
        val labelListVisibility: String = "labelShow",
        val messageListVisibility: String = "show",
    )
    @Serializable private data class InsertMeta(val labelIds: List<String>, val threadId: String? = null)
    @Serializable private data class Inserted(val id: String, val threadId: String)
    @Serializable private data class UserInfo(val email: String)

    suspend fun userEmail(): String {
        val body = execute { Request.Builder().url(userInfoUrl).get() }
        return json.decodeFromString<UserInfo>(body).email
    }

    /** Returns the id of the label with [name] (case-insensitive). Creates the label if it does not exist. */
    suspend fun findOrCreateLabel(name: String): String {
        val labelsUrl = gmailBase.newBuilder().addPathSegments("gmail/v1/users/me/labels").build()
        val existing = json.decodeFromString<LabelList>(execute { Request.Builder().url(labelsUrl).get() })
        existing.labels.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it.id }
        val created = execute {
            Request.Builder().url(labelsUrl).post(json.encodeToString(NewLabel(name)).toRequestBody(JSON))
        }
        return json.decodeFromString<Label>(created).id
    }

    /**
     * Inserts a raw RFC 822 message directly into the mailbox (no sending, no spam check, not in inbox).
     * Gmail uses the Date header as the message date. If [threadId] does not exist anymore
     * (the user deleted the thread), the message is inserted in a new thread.
     */
    suspend fun insert(raw: ByteArray, labelIds: List<String>, threadId: String?): InsertResult {
        try {
            return insertOnce(raw, labelIds, threadId)
        } catch (e: HttpException) {
            if (threadId == null || (e.code != 404 && e.code != 400)) throw e.toBackupException()
        }
        try {
            return insertOnce(raw, labelIds, null)
        } catch (e: HttpException) {
            throw e.toBackupException()
        }
    }

    private suspend fun insertOnce(raw: ByteArray, labelIds: List<String>, threadId: String?): InsertResult {
        val url = gmailBase.newBuilder()
            .addPathSegments("upload/gmail/v1/users/me/messages")
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("internalDateSource", "dateHeader")
            .build()
        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(json.encodeToString(InsertMeta(labelIds, threadId)).toRequestBody(JSON))
            .addPart(raw.toRequestBody(RFC822))
            .build()
        var attempt = 0
        while (true) {
            try {
                val response = executeRaw { Request.Builder().url(url).post(body) }
                return json.decodeFromString<Inserted>(response).let { InsertResult(it.id, it.threadId) }
            } catch (e: HttpException) {
                if (!e.isBusy() || attempt >= rateLimitRetries.size) throw e
                delay(rateLimitRetries[attempt++])
            }
        }
    }

    private class HttpException(val code: Int, val body: String) : IOException("HTTP $code: ${body.take(500)}")

    private fun HttpException.isBusy(): Boolean =
        code == 429 || code >= 500 || (code == 403 && (body.contains("rateLimitExceeded") || body.contains("userRateLimitExceeded")))

    private fun HttpException.toBackupException(): BackupException {
        val rateLimited = isBusy()
        return when {
            code == 401 -> AuthRequiredException("Google rejected the sign-in (HTTP 401)")
            code == 403 && body.contains("insufficient", ignoreCase = true) && body.contains("scope", ignoreCase = true) ->
                AuthRequiredException("Missing Gmail permission. Sign in again.")
            code == 429 || code >= 500 || rateLimited -> TransientException("Gmail is busy (HTTP $code)")
            else -> PermanentException("Gmail error HTTP $code: ${body.take(300)}")
        }
    }

    private suspend fun execute(build: () -> Request.Builder): String =
        try {
            executeRaw(build)
        } catch (e: HttpException) {
            throw e.toBackupException()
        }

    /** Runs the request with a token. On 401 it gets a new token and tries one more time. */
    private suspend fun executeRaw(build: () -> Request.Builder): String {
        var token = tokens.token()
        repeat(2) { attempt ->
            val result = withContext(Dispatchers.IO) {
                try {
                    http.newCall(build().header("Authorization", "Bearer $token").build()).execute().use(::read)
                } catch (e: HttpException) {
                    throw e
                } catch (e: IOException) {
                    throw TransientException("Network error: ${e.message}", e)
                }
            }
            if (result.first == 401 && attempt == 0) {
                tokens.invalidate(token)
                token = tokens.token()
                return@repeat
            }
            if (result.first !in 200..299) throw HttpException(result.first, result.second)
            return result.second
        }
        throw HttpException(401, "unauthorized after token refresh")
    }

    private fun read(response: Response): Pair<Int, String> = response.code to (response.body?.string() ?: "")

    private companion object {
        val JSON = "application/json; charset=UTF-8".toMediaType()
        val RFC822 = "message/rfc822".toMediaType()
    }
}
