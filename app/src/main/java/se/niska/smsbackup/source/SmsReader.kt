package se.niska.smsbackup.source

import android.content.ContentResolver
import android.provider.Telephony
import se.niska.smsbackup.model.MessageKind
import se.niska.smsbackup.model.SourceRow
import se.niska.smsbackup.model.TextMessage
import se.niska.smsbackup.source.RowRules.Decision
import se.niska.smsbackup.sync.MessageSource

class SmsReader(
    private val resolver: ContentResolver,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageSource {

    override fun readAfter(afterId: Long, limit: Int): List<SourceRow<TextMessage>> {
        val rows = mutableListOf<SourceRow<TextMessage>>()
        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.BODY),
            "${Telephony.Sms._ID} > ?",
            arrayOf(afterId.toString()),
            "${Telephony.Sms._ID} ASC",
        )?.use { c ->
            while (rows.size < limit && c.moveToNext()) {
                val id = c.getLong(0)
                val address = c.getString(1).orEmpty()
                val date = c.getLong(2)
                rows += when (val d = RowRules.sms(c.getInt(3), date, now())) {
                    is Decision.Backup -> SourceRow.Ready(
                        id,
                        TextMessage(
                            kind = MessageKind.SMS,
                            id = id,
                            dateMillis = date,
                            direction = d.direction,
                            recipients = listOf(address),
                            sender = null,
                            body = c.getString(4).orEmpty(),
                        ),
                    )
                    Decision.Skip -> SourceRow.Skip(id)
                    Decision.Wait -> SourceRow.Pending(id)
                }
            }
        }
        return rows
    }

    override fun maxId(): Long = maxId(resolver, Telephony.Sms.CONTENT_URI)

    override fun countAfter(afterId: Long): Int = countAfter(resolver, Telephony.Sms.CONTENT_URI, afterId)
}
