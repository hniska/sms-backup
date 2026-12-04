package se.niska.smsbackup.gmail

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CachingTokenProviderTest {
    private var now = 0L
    private var fetches = 0
    private val invalidated = mutableListOf<String>()
    private val upstream = object : TokenProvider {
        override suspend fun token(): String { fetches++; delay(10); return "t$fetches" }
        override suspend fun invalidate(token: String) { invalidated += token }
    }
    private val cache = CachingTokenProvider(upstream, clock = { now }, maxAgeMillis = 45 * 60_000L)

    @Test fun `token is fetched once and used again`() = runTest {
        repeat(100) { assertEquals("t1", cache.token()) }
        assertEquals(1, fetches)
    }

    @Test fun `parallel callers share one fetch`() = runTest {
        val tokens = (1..8).map { async { cache.token() } }.awaitAll()
        assertEquals(List(8) { "t1" }, tokens)
        assertEquals(1, fetches)
    }

    @Test fun `old token is fetched again`() = runTest {
        cache.token()
        now += 46 * 60_000L
        assertEquals("t2", cache.token())
    }

    @Test fun `invalidate drops the cached token and tells upstream`() = runTest {
        cache.token()
        cache.invalidate("t1")
        assertEquals(listOf("t1"), invalidated)
        assertEquals("t2", cache.token())
    }

    @Test fun `invalidate of an older token keeps the newer one`() = runTest {
        cache.token()
        cache.invalidate("t1")
        cache.token() // t2
        cache.invalidate("t1") // a parallel request with the old token got 401
        assertEquals("t2", cache.token())
        assertEquals(2, fetches)
    }
}
