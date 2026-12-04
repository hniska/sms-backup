package se.niska.smsbackup.auth

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import se.niska.smsbackup.gmail.AuthRequiredException
import se.niska.smsbackup.gmail.TokenProvider

/**
 * OAuth with Google Identity Services. The first sign-in needs the UI (the result has a
 * PendingIntent). After that, [token] gets new access tokens without UI, also in the background.
 */
class GoogleAuth(
    context: Context,
    /** The signed-in account. Null before the first sign-in (Google then shows an account chooser). */
    private val accountEmail: String?,
) : TokenProvider {
    private val appContext = context.applicationContext

    fun request(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(SCOPES.map(::Scope))
        .apply { accountEmail?.let { setAccount(Account(it, "com.google")) } }
        .build()

    suspend fun authorize(): AuthorizationResult =
        Identity.getAuthorizationClient(appContext).authorize(request()).await()

    override suspend fun token(): String {
        val result = try {
            authorize()
        } catch (e: Exception) {
            throw AuthRequiredException("Google sign-in failed: ${e.message}", e)
        }
        if (result.hasResolution()) throw AuthRequiredException("Open the app and connect the Google account again.")
        return result.accessToken ?: throw AuthRequiredException("Google gave no access token.")
    }

    override suspend fun invalidate(token: String) = withContext(Dispatchers.IO) {
        try {
            GoogleAuthUtil.clearToken(appContext, token)
        } catch (_: Exception) {
            // Not important: the next authorize() still gives a token.
        }
    }

    companion object {
        val SCOPES = listOf(
            "https://www.googleapis.com/auth/gmail.insert",
            "https://www.googleapis.com/auth/gmail.labels",
            "https://www.googleapis.com/auth/userinfo.email",
        )
    }
}
