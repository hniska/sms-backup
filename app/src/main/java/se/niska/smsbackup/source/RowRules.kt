package se.niska.smsbackup.source

import se.niska.smsbackup.model.Direction

/** Pure rules that decide what to do with a provider row. Kept apart from Android so that JVM tests can check them. */
object RowRules {
    /** A row that stays "not final" for longer than this is skipped, so it cannot block the stream forever. */
    const val PENDING_TIMEOUT_MILLIS = 24L * 60 * 60 * 1000

    sealed interface Decision {
        data class Backup(val direction: Direction) : Decision
        data object Skip : Decision
        data object Wait : Decision
    }

    /** android.provider.Telephony.Sms.TYPE: 1 inbox, 2 sent, 3 draft, 4 outbox, 5 failed, 6 queued. */
    fun sms(type: Int, dateMillis: Long, nowMillis: Long): Decision = when (type) {
        1 -> Decision.Backup(Direction.INCOMING)
        2 -> Decision.Backup(Direction.OUTGOING)
        4, 6 -> waitOrSkip(dateMillis, nowMillis)
        else -> Decision.Skip
    }

    /**
     * android.provider.Telephony.Mms.MESSAGE_BOX: 1 inbox, 2 sent, 3 drafts, 4 outbox, 5 failed.
     * MESSAGE_TYPE 130 is a "notification" for an MMS that is not downloaded yet; the downloaded
     * MMS comes later as a new row.
     */
    fun mms(messageBox: Int, messageType: Int, dateMillis: Long, nowMillis: Long): Decision = when {
        messageType == 130 -> Decision.Skip
        messageBox == 1 -> Decision.Backup(Direction.INCOMING)
        messageBox == 2 -> Decision.Backup(Direction.OUTGOING)
        messageBox == 4 -> waitOrSkip(dateMillis, nowMillis)
        else -> Decision.Skip
    }

    private fun waitOrSkip(dateMillis: Long, nowMillis: Long) =
        if (nowMillis - dateMillis < PENDING_TIMEOUT_MILLIS) Decision.Wait else Decision.Skip

    /** MMS address values that mean "this phone" and not a real number. */
    fun isOwnPlaceholder(address: String?): Boolean =
        address.isNullOrBlank() || address == "insert-address-token"
}
