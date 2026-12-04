package se.niska.smsbackup.gmail

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps an access token and uses it again until it is old (Google tokens are valid for 60 minutes).
 * Without this, each Gmail request asked Google Play services for a token, which made the backup slow.
 * Safe for parallel callers: only one fetch runs at a time.
 */
class CachingTokenProvider(
    private val upstream: TokenProvider,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxAgeMillis: Long = 45 * 60_000L,
) : TokenProvider {
    private val mutex = Mutex()
    private var cached: String? = null
    private var fetchedAt = 0L

    override suspend fun token(): String = mutex.withLock {
        cached?.takeIf { clock() - fetchedAt < maxAgeMillis }
            ?: upstream.token().also {
                cached = it
                fetchedAt = clock()
            }
    }

    override suspend fun invalidate(token: String) {
        mutex.withLock { if (cached == token) cached = null }
        upstream.invalidate(token)
    }
}
