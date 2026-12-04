package se.niska.smsbackup.gmail

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GmailClientTest {
    private lateinit var server: MockWebServer
    private val tokens = object : TokenProvider {
        var current = "t1"
        val invalidated = mutableListOf<String>()
        override suspend fun token() = current
        override suspend fun invalidate(token: String) {
            invalidated += token
            current = "t2"
        }
    }
    private lateinit var client: GmailClient

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        client = GmailClient(OkHttpClient(), tokens, server.url("/"), server.url("/v1/userinfo"), rateLimitRetries = emptyList())
    }

    private fun retryingClient(retries: List<Long>) =
        GmailClient(OkHttpClient(), tokens, server.url("/"), server.url("/v1/userinfo"), rateLimitRetries = retries)

    @Test fun `rate limit is retried after a short wait, then succeeds`() = runTest {
        server.enqueue(json("{}", 429))
        server.enqueue(json("""{"error":{"errors":[{"reason":"rateLimitExceeded"}]}}""", 403))
        server.enqueue(json("""{"id":"m1","threadId":"t1"}"""))
        assertEquals(InsertResult("m1", "t1"), retryingClient(listOf(0, 0)).insert("x".toByteArray(), listOf("L"), null))
        assertEquals(3, server.requestCount)
    }

    @Test fun `rate limit gives up after the retries`() = runTest {
        server.enqueue(json("{}", 429))
        server.enqueue(json("{}", 429))
        assertFailsWith<TransientException> { retryingClient(listOf(0)).insert("x".toByteArray(), listOf("L"), null) }
        assertEquals(2, server.requestCount)
    }

    @After fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun `finds existing label case-insensitively without creating`() = runTest {
        server.enqueue(json("""{"labels":[{"id":"INBOX","name":"INBOX"},{"id":"Label_7","name":"sms"}]}"""))
        assertEquals("Label_7", client.findOrCreateLabel("SMS"))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/gmail/v1/users/me/labels", req.path)
        assertEquals("Bearer t1", req.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun `creates label when missing`() = runTest {
        server.enqueue(json("""{"labels":[]}"""))
        server.enqueue(json("""{"id":"Label_9","name":"SMS"}"""))
        assertEquals("Label_9", client.findOrCreateLabel("SMS"))
        server.takeRequest()
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertContains(create.body.readUtf8(), "\"name\":\"SMS\"")
    }

    @Test fun `insert sends multipart with metadata and raw message and uses date header`() = runTest {
        server.enqueue(json("""{"id":"m1","threadId":"th1","labelIds":["Label_7"]}"""))
        val result = client.insert("Subject: hi\r\n\r\nbody".toByteArray(), listOf("Label_7"), "th0")
        assertEquals(InsertResult("m1", "th1"), result)
        val req = server.takeRequest()
        val url = req.requestUrl!!
        assertEquals("/upload/gmail/v1/users/me/messages", url.encodedPath)
        assertEquals("multipart", url.queryParameter("uploadType"))
        assertEquals("dateHeader", url.queryParameter("internalDateSource"))
        assertContains(req.getHeader("Content-Type")!!, "multipart/related")
        val body = req.body.readUtf8()
        assertContains(body, """{"labelIds":["Label_7"],"threadId":"th0"}""")
        assertContains(body, "Content-Type: message/rfc822")
        assertContains(body, "Subject: hi\r\n\r\nbody")
    }

    @Test fun `insert without thread omits threadId`() = runTest {
        server.enqueue(json("""{"id":"m1","threadId":"th1"}"""))
        client.insert("x".toByteArray(), listOf("L"), null)
        assertContains(server.takeRequest().body.readUtf8(), """{"labelIds":["L"]}""")
    }

    @Test fun `deleted thread falls back to a new thread`() = runTest {
        server.enqueue(json("""{"error":{"code":404,"message":"Requested entity was not found."}}""", 404))
        server.enqueue(json("""{"id":"m2","threadId":"thNew"}"""))
        assertEquals(InsertResult("m2", "thNew"), client.insert("x".toByteArray(), listOf("L"), "gone"))
        server.takeRequest()
        val retry = server.takeRequest().body.readUtf8()
        assertContains(retry, """{"labelIds":["L"]}""")
    }

    @Test fun `401 refreshes token once and retries`() = runTest {
        server.enqueue(json("""{"error":{"code":401}}""", 401))
        server.enqueue(json("""{"labels":[{"id":"L1","name":"SMS"}]}"""))
        assertEquals("L1", client.findOrCreateLabel("SMS"))
        assertEquals(listOf("t1"), tokens.invalidated)
        assertEquals("Bearer t1", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer t2", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun `401 twice means the user must sign in again`() = runTest {
        server.enqueue(json("{}", 401))
        server.enqueue(json("{}", 401))
        assertFailsWith<AuthRequiredException> { client.findOrCreateLabel("SMS") }
    }

    @Test fun `rate limit and server errors are transient`() = runTest {
        server.enqueue(json("""{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}""", 403))
        assertFailsWith<TransientException> { client.insert("x".toByteArray(), listOf("L"), null) }
        server.enqueue(json("{}", 429))
        assertFailsWith<TransientException> { client.insert("x".toByteArray(), listOf("L"), null) }
        server.enqueue(json("{}", 503))
        assertFailsWith<TransientException> { client.findOrCreateLabel("SMS") }
    }

    @Test fun `missing scope needs new sign-in, bad request is permanent`() = runTest {
        server.enqueue(json("""{"error":{"message":"Request had insufficient authentication scopes."}}""", 403))
        assertFailsWith<AuthRequiredException> { client.insert("x".toByteArray(), listOf("L"), null) }
        server.enqueue(json("""{"error":{"message":"Invalid label"}}""", 400))
        val e = assertFailsWith<PermanentException> { client.insert("x".toByteArray(), listOf("L"), null) }
        assertContains(e.message!!, "Invalid label")
    }

    @Test fun `network failure is transient`() = runTest {
        server.shutdown()
        assertFailsWith<TransientException> { client.findOrCreateLabel("SMS") }
    }

    @Test fun `reads user email`() = runTest {
        server.enqueue(json("""{"sub":"1","email":"me@example.com","email_verified":true}"""))
        assertEquals("me@example.com", client.userEmail())
        assertNull(server.takeRequest().requestUrl!!.queryParameter("x"))
    }
}
