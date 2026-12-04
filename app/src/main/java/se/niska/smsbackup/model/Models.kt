package se.niska.smsbackup.model

enum class Direction { INCOMING, OUTGOING }

enum class MessageKind(val tag: String) { SMS("sms"), MMS("mms") }

class Attachment(
    val contentType: String,
    val fileName: String?,
    val bytes: ByteArray,
)

/**
 * One SMS or MMS, as read from the phone.
 *
 * [recipients] are the other parties in the conversation (never the phone owner).
 * [sender] is the party that sent an incoming message (for group MMS); null for outgoing.
 */
class TextMessage(
    val kind: MessageKind,
    val id: Long,
    val dateMillis: Long,
    val direction: Direction,
    val recipients: List<String>,
    val sender: String?,
    val body: String,
    val attachments: List<Attachment> = emptyList(),
)

enum class CallType {
    INCOMING, OUTGOING, MISSED, VOICEMAIL, REJECTED, BLOCKED, ANSWERED_EXTERNALLY, UNKNOWN;

    companion object {
        /** Maps android.provider.CallLog.Calls.TYPE values. */
        fun fromProvider(type: Int): CallType = when (type) {
            1 -> INCOMING
            2 -> OUTGOING
            3 -> MISSED
            4 -> VOICEMAIL
            5 -> REJECTED
            6 -> BLOCKED
            7 -> ANSWERED_EXTERNALLY
            else -> UNKNOWN
        }
    }
}

data class CallRecord(
    val id: Long,
    val dateMillis: Long,
    val durationSeconds: Long,
    val number: String,
    val type: CallType,
    /** Name that the call log cached at call time, if any. */
    val cachedName: String?,
)

/**
 * A row from a phone provider, with the decision what to do with it.
 * Rows come in ascending `_id` order.
 */
sealed interface SourceRow<out T> {
    val id: Long

    /** Back up this item. */
    data class Ready<T>(override val id: Long, val item: T) : SourceRow<T>

    /** Never back up this row (draft, not downloaded MMS notification, blocked call). */
    data class Skip(override val id: Long) : SourceRow<Nothing>

    /**
     * The row is not final yet (for example an SMS in the outbox). Stop this stream here and try
     * again on the next run, so that the row is not lost when it becomes final with the same id.
     */
    data class Pending(override val id: Long) : SourceRow<Nothing>
}
