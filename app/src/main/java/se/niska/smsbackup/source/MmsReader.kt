package se.niska.smsbackup.source

import android.content.ContentResolver
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import se.niska.smsbackup.model.Attachment
import se.niska.smsbackup.model.Direction
import se.niska.smsbackup.model.MessageKind
import se.niska.smsbackup.model.SourceRow
import se.niska.smsbackup.model.TextMessage
import se.niska.smsbackup.source.RowRules.Decision
import se.niska.smsbackup.sync.MessageSource

class MmsReader(
    private val resolver: ContentResolver,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageSource {

    private val canonicalAddresses = mutableMapOf<Long, String>()

    override fun readAfter(afterId: Long, limit: Int): List<SourceRow<TextMessage>> {
        data class Head(val id: Long, val threadId: Long, val dateMillis: Long, val decision: Decision, val subject: String?)

        val heads = mutableListOf<Head>()
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(
                Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE,
                Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_TYPE, Telephony.Mms.SUBJECT,
            ),
            "${Telephony.Mms._ID} > ?",
            arrayOf(afterId.toString()),
            "${Telephony.Mms._ID} ASC",
        )?.use { c ->
            while (heads.size < limit && c.moveToNext()) {
                val dateMillis = c.getLong(2) * 1000 // MMS dates are in seconds.
                heads += Head(
                    id = c.getLong(0),
                    threadId = c.getLong(1),
                    dateMillis = dateMillis,
                    decision = RowRules.mms(c.getInt(3), c.getInt(4), dateMillis, now()),
                    subject = c.getString(5),
                )
            }
        }
        // Read parts only after the main cursor is closed, to keep few cursors open at the same time.
        return heads.map { h ->
            when (val d = h.decision) {
                Decision.Skip -> SourceRow.Skip(h.id)
                Decision.Wait -> SourceRow.Pending(h.id)
                is Decision.Backup -> SourceRow.Ready(h.id, readMessage(h.id, h.threadId, h.dateMillis, d.direction, h.subject))
            }
        }
    }

    private fun readMessage(id: Long, threadId: Long, dateMillis: Long, direction: Direction, subject: String?): TextMessage {
        val addresses = readAddresses(id)
        val sender = addresses.firstOrNull { it.second == PduType.FROM }?.first?.takeUnless(RowRules::isOwnPlaceholder)
        val recipients = threadRecipients(threadId).ifEmpty {
            when (direction) {
                Direction.INCOMING -> listOfNotNull(sender)
                Direction.OUTGOING -> addresses.filter { it.second != PduType.FROM }.map { it.first }
                    .filterNot(RowRules::isOwnPlaceholder)
            }
        }

        val texts = mutableListOf<String>()
        val attachments = mutableListOf<Attachment>()
        resolver.query(
            PART_URI,
            arrayOf("_id", "ct", "text", "name", "fn", "cl"),
            "mid = ?",
            arrayOf(id.toString()),
            "seq ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val partId = c.getLong(0)
                val type = c.getString(1).orEmpty().lowercase()
                when {
                    type == "application/smil" -> Unit
                    type == "text/plain" -> (c.getString(2) ?: readBytes(partId)?.toString(Charsets.UTF_8))
                        ?.let(texts::add)
                    else -> readBytes(partId)?.let { bytes ->
                        val name = listOf(c.getString(3), c.getString(4), c.getString(5)).firstOrNull { !it.isNullOrBlank() }
                        attachments += Attachment(type.ifBlank { "application/octet-stream" }, name, bytes)
                    }
                }
            }
        }
        val body = buildList {
            subject?.takeIf { it.isNotBlank() }?.let { add("Subject: $it") }
            addAll(texts)
        }.joinToString("\n")

        return TextMessage(MessageKind.MMS, id, dateMillis, direction, recipients, sender, body, attachments)
    }

    private fun readBytes(partId: Long): ByteArray? = try {
        resolver.openInputStream(Uri.withAppendedPath(PART_URI, partId.toString()))?.use { it.readBytes() }
    } catch (e: Exception) {
        Log.w(TAG, "Cannot read MMS part $partId", e)
        null
    }

    /** (address, PDU type) pairs of one MMS. */
    private fun readAddresses(id: Long): List<Pair<String, Int>> {
        val result = mutableListOf<Pair<String, Int>>()
        resolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { result += it to c.getInt(1) }
        }
        return result
    }

    /** The other parties of a conversation, as the Messages app sees them (never the phone owner). */
    private fun threadRecipients(threadId: Long): List<String> {
        val ids = try {
            resolver.query(CONVERSATIONS_URI, arrayOf("recipient_ids"), "_id = ?", arrayOf(threadId.toString()), null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                ?.split(' ')?.mapNotNull { it.trim().toLongOrNull() }
                .orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read thread $threadId", e)
            emptyList()
        }
        if (ids.any { it !in canonicalAddresses }) loadCanonicalAddresses()
        return ids.mapNotNull { canonicalAddresses[it] }
    }

    private fun loadCanonicalAddresses() {
        try {
            resolver.query(CANONICAL_URI, arrayOf("_id", "address"), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(1)?.let { canonicalAddresses[c.getLong(0)] = it }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read canonical addresses", e)
        }
    }

    override fun maxId(): Long = maxId(resolver, Telephony.Mms.CONTENT_URI)

    override fun countAfter(afterId: Long): Int = countAfter(resolver, Telephony.Mms.CONTENT_URI, afterId)

    private object PduType {
        const val FROM = 137
    }

    private companion object {
        const val TAG = "MmsReader"
        val PART_URI: Uri = Uri.parse("content://mms/part")
        val CONVERSATIONS_URI: Uri = Uri.parse("content://mms-sms/conversations?simple=true")
        val CANONICAL_URI: Uri = Uri.parse("content://mms-sms/canonical-addresses")
    }
}
