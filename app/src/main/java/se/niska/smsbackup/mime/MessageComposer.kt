package se.niska.smsbackup.mime

import se.niska.smsbackup.model.Attachment
import se.niska.smsbackup.model.Direction
import se.niska.smsbackup.model.TextMessage
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

object Conversation {
    /** Stable key for a conversation: the sorted, normalized numbers of the other parties. */
    fun key(recipients: List<String>, normalize: (String) -> String): String =
        recipients.map(normalize).filter { it.isNotBlank() }.distinct().sorted().joinToString(",")

    /** Message-ID-like value that all messages of one conversation refer to. */
    fun threadRoot(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "conv-" + digest.take(12).joinToString("") { "%02x".format(it) } + "@sms-backup.local"
    }
}

/** Turns one SMS/MMS into an RFC 822 email. */
class MessageComposer(
    private val zone: ZoneId,
    private val maxAttachmentBytes: Long = 20L * 1024 * 1024,
) {
    fun compose(
        message: TextMessage,
        ownerEmail: String,
        conversationKey: String,
        nameOf: (String) -> String?,
    ): ByteArray {
        val me = MailAddress(null, ownerEmail)
        val others = message.recipients.map { MailAddress(nameOf(it), partyEmail(it)) }
        val (from, to) = when (message.direction) {
            Direction.INCOMING -> {
                val sender = message.sender ?: message.recipients.firstOrNull() ?: "unknown"
                MailAddress(nameOf(sender), partyEmail(sender)) to listOf(me)
            }
            Direction.OUTGOING -> me to others.ifEmpty { listOf(MailAddress(null, partyEmail("unknown"))) }
        }

        val (kept, dropped) = splitBySize(message.attachments)
        val text = buildString {
            append(message.body)
            for (a in dropped) {
                if (isNotEmpty()) append("\n")
                append("[Attachment not backed up, too large: ${a.fileName ?: a.contentType}, ${a.bytes.size / 1024} KB]")
            }
        }

        return MimeBuilder.build(
            MimeInput(
                from = from,
                to = to,
                subject = subject(message.recipients, nameOf),
                date = Instant.ofEpochMilli(message.dateMillis).atZone(zone),
                messageId = "${message.kind.tag}-${message.id}-${message.dateMillis}@sms-backup.local",
                threadRoot = Conversation.threadRoot(conversationKey),
                extraHeaders = listOf(
                    "X-SmsBackup-Version" to "1",
                    "X-SmsBackup-Type" to message.kind.tag,
                    "X-SmsBackup-Id" to message.id.toString(),
                    "X-SmsBackup-Address" to message.recipients.joinToString(","),
                    "X-SmsBackup-Direction" to message.direction.name.lowercase(),
                    "X-SmsBackup-Date" to message.dateMillis.toString(),
                ),
                text = text,
                attachments = kept,
            ),
        )
    }

    /** Same subject for all messages of one conversation; Gmail needs this to keep the thread. */
    fun subject(recipients: List<String>, nameOf: (String) -> String?): String {
        val names = recipients.map { nameOf(it)?.takeIf(String::isNotBlank) ?: it }
        return "SMS with " + names.ifEmpty { listOf("unknown") }.joinToString(", ")
    }

    private fun splitBySize(attachments: List<Attachment>): Pair<List<Attachment>, List<Attachment>> {
        var total = 0L
        val kept = mutableListOf<Attachment>()
        val dropped = mutableListOf<Attachment>()
        for (a in attachments) {
            if (total + a.bytes.size <= maxAttachmentBytes) {
                kept += a
                total += a.bytes.size
            } else {
                dropped += a
            }
        }
        return kept to dropped
    }

    companion object {
        /** A fake but valid email address for a phone number or an alphanumeric sender name. */
        fun partyEmail(address: String): String {
            val digits = address.filter { it.isDigit() }
            val local = when {
                digits.isNotEmpty() && address.all { it.isDigit() || it in "+-() ." } ->
                    (if (address.trim().startsWith("+")) "+" else "") + digits
                else -> address.lowercase().filter { it in 'a'..'z' || it.isDigit() }.ifEmpty { "unknown" }
            }
            return "$local@sms.invalid"
        }
    }
}
