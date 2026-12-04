package se.niska.smsbackup.sync

import se.niska.smsbackup.calendar.CallEvent
import se.niska.smsbackup.gmail.InsertResult
import se.niska.smsbackup.model.CallRecord
import se.niska.smsbackup.model.SourceRow
import se.niska.smsbackup.model.TextMessage

enum class Stream { SMS, MMS, CALLS }

/** Reads rows from a phone provider in ascending `_id` order. */
interface RowSource<T> {
    fun readAfter(afterId: Long, limit: Int): List<SourceRow<T>>

    /** Highest `_id` in the provider, or 0 when it is empty. */
    fun maxId(): Long

    /** Number of rows with `_id` greater than [afterId]. */
    fun countAfter(afterId: Long): Int
}

typealias MessageSource = RowSource<TextMessage>
typealias CallSource = RowSource<CallRecord>

fun interface ContactNames {
    fun nameOf(number: String): String?
}

interface MailSink {
    suspend fun labelId(name: String): String
    suspend fun insert(raw: ByteArray, labelId: String, threadId: String?): InsertResult
}

fun interface CalendarSink {
    fun insert(calendarId: Long, event: CallEvent)
}

/** Persistent sync state. */
interface SyncStore {
    /** All rows up to this `_id` are done. */
    suspend fun cursor(stream: Stream): Long

    /** Rows after the cursor that are also done (parallel uploads can finish out of order). */
    suspend fun doneAhead(stream: Stream): Set<Long>

    suspend fun setStreamState(stream: Stream, cursor: Long, doneAhead: Set<Long>)
    suspend fun threadId(conversationKey: String): String?
    suspend fun setThreadId(conversationKey: String, threadId: String)
}

data class SyncConfig(
    /** Email of the Google account. Null: not signed in, so SMS and MMS are not backed up. */
    val ownerEmail: String?,
    val labelName: String,
    /** Null: no calendar selected, so calls are not backed up. */
    val calendarId: Long?,
    val smsEnabled: Boolean,
    val mmsEnabled: Boolean,
    val callsEnabled: Boolean,
)

data class StreamResult(
    val stream: Stream,
    val backedUp: Int,
    /** True if the stream stopped at a row that is not final yet (for example an SMS in the outbox). */
    val waiting: Boolean = false,
    val skippedReason: String? = null,
    val error: Throwable? = null,
)

data class SyncReport(val results: List<StreamResult>) {
    val errors: List<Throwable> get() = results.mapNotNull { it.error }
    val total: Int get() = results.sumOf { it.backedUp }
}
