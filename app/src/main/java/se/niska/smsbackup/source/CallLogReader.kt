package se.niska.smsbackup.source

import android.content.ContentResolver
import android.provider.CallLog
import se.niska.smsbackup.model.CallRecord
import se.niska.smsbackup.model.CallType
import se.niska.smsbackup.model.SourceRow
import se.niska.smsbackup.sync.CallSource

class CallLogReader(private val resolver: ContentResolver) : CallSource {
    override fun readAfter(afterId: Long, limit: Int): List<SourceRow<CallRecord>> {
        val rows = mutableListOf<SourceRow<CallRecord>>()
        resolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(
                CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION,
                CallLog.Calls.TYPE, CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER_PRESENTATION,
            ),
            "${CallLog.Calls._ID} > ?",
            arrayOf(afterId.toString()),
            "${CallLog.Calls._ID} ASC",
        )?.use { c ->
            while (rows.size < limit && c.moveToNext()) {
                val id = c.getLong(0)
                val allowed = c.getInt(6) == CallLog.Calls.PRESENTATION_ALLOWED
                rows += SourceRow.Ready(
                    id,
                    CallRecord(
                        id = id,
                        dateMillis = c.getLong(2),
                        durationSeconds = c.getLong(3),
                        number = if (allowed) c.getString(1).orEmpty() else "",
                        type = CallType.fromProvider(c.getInt(4)),
                        cachedName = c.getString(5),
                    ),
                )
            }
        }
        return rows
    }

    override fun maxId(): Long = maxId(resolver, CallLog.Calls.CONTENT_URI)

    override fun countAfter(afterId: Long): Int = countAfter(resolver, CallLog.Calls.CONTENT_URI, afterId)
}
