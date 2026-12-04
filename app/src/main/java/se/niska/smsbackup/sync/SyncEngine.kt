package se.niska.smsbackup.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import se.niska.smsbackup.calendar.CallEventMapper
import se.niska.smsbackup.mime.Conversation
import se.niska.smsbackup.mime.MessageComposer
import se.niska.smsbackup.model.SourceRow

class DatabaseResetException(stream: Stream) : Exception(
    "The ${stream.name} database on the phone was reset (new phone or restore). " +
        "Use 'Back up everything again' to back up everything again.",
)

/**
 * Copies new SMS/MMS to Gmail and new calls to the calendar.
 *
 * Each stream has a cursor (all rows up to this `_id` are done) and a small set of rows after the
 * cursor that are also done ("done ahead"). Uploads run in parallel, so they can finish out of order;
 * the cursor moves only over a row when all rows before it are done. Thus a stop at any point gives
 * no duplicates and no gaps.
 *
 * The first message of a conversation makes the Gmail thread; other messages of that conversation
 * wait until the thread exists, then they upload in parallel (Gmail sorts a thread by date).
 *
 * An error in one stream does not stop the other streams.
 */
class SyncEngine(
    private val store: SyncStore,
    private val sms: MessageSource,
    private val mms: MessageSource,
    private val calls: CallSource,
    private val contacts: ContactNames,
    private val mail: MailSink,
    private val calendar: CalendarSink,
    private val composer: MessageComposer,
    private val normalizeNumber: (String) -> String,
    private val pageSize: Int = 100,
    /**
     * Number of Gmail uploads at the same time. Measured on a real mailbox: 1 at a time ≈ 1 item/s,
     * 4 ≈ 1.5/s, 8 ≈ 1.8/s. Gmail handles the inserts of one mailbox mostly one after the other,
     * so more uploads mostly make each upload wait longer.
     */
    private val mailConcurrency: Int = 8,
) {
    fun interface Progress {
        suspend fun onItem(stream: Stream, doneInThisRun: Int)
    }

    suspend fun run(config: SyncConfig, progress: Progress = Progress { _, _ -> }): SyncReport {
        val results = mutableListOf<StreamResult>()
        val threadLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
        val labelLock = Mutex()
        var labelId: String? = null
        var labelError: Throwable? = null

        suspend fun label(): String = labelLock.withLock {
            labelId?.let { return@withLock it }
            labelError?.let { throw it }
            try {
                mail.labelId(config.labelName).also { labelId = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                labelError = e
                throw e
            }
        }

        for ((stream, enabled, source) in listOf(
            Triple(Stream.SMS, config.smsEnabled, sms),
            Triple(Stream.MMS, config.mmsEnabled, mms),
        )) {
            results += when {
                !enabled -> StreamResult(stream, 0, skippedReason = "off")
                config.ownerEmail == null -> StreamResult(stream, 0, skippedReason = "not signed in")
                else -> runStream(stream, source, progress, mailConcurrency) { message ->
                    val key = Conversation.key(message.recipients, normalizeNumber)
                    val raw = composer.compose(message, config.ownerEmail, key, contacts::nameOf)
                    val known = store.threadId(key) ?: threadLocks.getOrPut(key) { Mutex() }.withLock {
                        // Only one upload may make the thread of a conversation.
                        store.threadId(key) ?: run {
                            val first = mail.insert(raw, label(), null)
                            store.setThreadId(key, first.threadId)
                            return@runStream
                        }
                    }
                    val inserted = mail.insert(raw, label(), known)
                    if (inserted.threadId != known) store.setThreadId(key, inserted.threadId)
                }
            }
        }

        results += when {
            !config.callsEnabled -> StreamResult(Stream.CALLS, 0, skippedReason = "off")
            config.calendarId == null -> StreamResult(Stream.CALLS, 0, skippedReason = "no calendar selected")
            // Calendar writes are local and fast: one at a time keeps the event order simple.
            else -> runStream(Stream.CALLS, calls, progress, 1) { call ->
                CallEventMapper.map(call, contacts.nameOf(call.number))?.let { calendar.insert(config.calendarId, it) }
            }
        }
        return SyncReport(results)
    }

    /** Remaining items to back up for one stream (for the progress bar). */
    suspend fun remaining(stream: Stream): Int {
        val source: RowSource<*> = when (stream) {
            Stream.SMS -> sms
            Stream.MMS -> mms
            Stream.CALLS -> calls
        }
        val ahead = store.doneAhead(stream)
        return (source.countAfter(store.cursor(stream)) - ahead.size).coerceAtLeast(0)
    }

    private suspend fun <T> runStream(
        stream: Stream,
        source: RowSource<T>,
        progress: Progress,
        concurrency: Int,
        backup: suspend (T) -> Unit,
    ): StreamResult {
        val lock = Mutex()
        var done = 0
        var firstError: Exception? = null
        try {
            var cursor = store.cursor(stream)
            val ahead = store.doneAhead(stream).toMutableSet()
            if (cursor > 0 && source.maxId() < cursor) throw DatabaseResetException(stream)

            while (true) {
                val page = source.readAfter(cursor, pageSize)
                if (page.isEmpty()) return StreamResult(stream, done)

                // Stop at the first row that is not final yet; do the rows before it.
                val pendingAt = page.indexOfFirst { it is SourceRow.Pending }
                val rows = if (pendingAt >= 0) page.subList(0, pendingAt) else page
                val order = rows.map { it.id }
                val finished = mutableSetOf<Long>()
                var next = 0 // index in [order] of the first row that is not finished

                suspend fun markDone(id: Long) = lock.withLock {
                    finished += id
                    while (next < order.size && order[next] in finished) {
                        cursor = order[next]
                        next++
                    }
                    ahead.removeAll { it <= cursor }
                    ahead += finished.filter { it > cursor }
                    store.setStreamState(stream, cursor, ahead.toSet())
                }

                // Rows that are skipped or already done count as finished at once.
                for (row in rows) if (row !is SourceRow.Ready || row.id in ahead) markDone(row.id)

                val todo = rows.filterIsInstance<SourceRow.Ready<T>>().filter { it.id !in ahead }
                val permits = Semaphore(concurrency)
                coroutineScope {
                    for (row in todo) launch {
                        permits.withPermit {
                            if (lock.withLock { firstError != null }) return@launch
                            currentCoroutineContext().ensureActive()
                            try {
                                backup(row.item)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lock.withLock { if (firstError == null) firstError = e }
                                return@launch
                            }
                        }
                        markDone(row.id)
                        lock.withLock { progress.onItem(stream, ++done) }
                    }
                }
                firstError?.let { return StreamResult(stream, done, error = it) }
                if (pendingAt >= 0) return StreamResult(stream, done, waiting = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return StreamResult(stream, done, error = e)
        }
    }
}
