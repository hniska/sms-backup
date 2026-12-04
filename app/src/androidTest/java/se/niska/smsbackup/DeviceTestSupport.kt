package se.niska.smsbackup

import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.CalendarContract
import se.niska.smsbackup.gmail.InsertResult
import se.niska.smsbackup.sync.MailSink
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.SyncStore

/** A local (not synced) calendar, created as a sync adapter. Delete it with [delete]. */
class LocalTestCalendar(
    private val resolver: ContentResolver,
    accountName: String = "smsbackup-test",
    displayName: String = "SMS Backup test",
) {
    private val account = Account(accountName, CalendarContract.ACCOUNT_TYPE_LOCAL)

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, account.name)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, account.type)
        .build()

    val id: Long = resolver.insert(
        asSyncAdapter(CalendarContract.Calendars.CONTENT_URI),
        ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, account.name)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, account.type)
            put(CalendarContract.Calendars.NAME, displayName)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, account.name)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        },
    )!!.lastPathSegment!!.toLong()

    data class Row(val title: String, val description: String, val start: Long, val end: Long)

    fun events(): List<Row> {
        val rows = mutableListOf<Row>()
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DESCRIPTION, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND),
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0",
            arrayOf(id.toString()),
            null,
        )?.use { c -> while (c.moveToNext()) rows += Row(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3)) }
        return rows
    }

    fun delete() {
        resolver.delete(asSyncAdapter(CalendarContract.Calendars.CONTENT_URI), "${CalendarContract.Calendars._ID} = ?", arrayOf(id.toString()))
    }
}

class MemoryStore : SyncStore {
    val cursors = mutableMapOf<Stream, Long>()
    val ahead = mutableMapOf<Stream, Set<Long>>()
    val threads = mutableMapOf<String, String>()
    override suspend fun cursor(stream: Stream) = cursors[stream] ?: 0L
    override suspend fun doneAhead(stream: Stream) = ahead[stream].orEmpty()
    override suspend fun setStreamState(stream: Stream, cursor: Long, doneAhead: Set<Long>) {
        cursors[stream] = cursor
        ahead[stream] = doneAhead
    }
    override suspend fun threadId(conversationKey: String) = threads[conversationKey]
    override suspend fun setThreadId(conversationKey: String, threadId: String) { threads[conversationKey] = threadId }
}

class CapturingMail : MailSink {
    val messages = mutableListOf<Pair<String, String?>>()
    override suspend fun labelId(name: String) = "Label_$name"
    override suspend fun insert(raw: ByteArray, labelId: String, threadId: String?): InsertResult {
        messages += String(raw, Charsets.US_ASCII) to threadId
        return InsertResult("m${messages.size}", threadId ?: "th${messages.size}")
    }
}
