package se.niska.smsbackup.calendar

import se.niska.smsbackup.model.CallRecord
import se.niska.smsbackup.model.CallType

data class CallEvent(
    val title: String,
    val description: String,
    val startMillis: Long,
    val endMillis: Long,
)

object CallEventMapper {
    /** Calls without a duration (missed, rejected) get this length, so that the event is visible. */
    const val MIN_EVENT_MILLIS = 60_000L

    /** Returns null for calls that we do not put in the calendar (blocked calls). */
    fun map(call: CallRecord, contactName: String?): CallEvent? {
        val prefix = when (call.type) {
            CallType.INCOMING -> "Incoming call"
            CallType.OUTGOING -> "Outgoing call"
            CallType.MISSED -> "Missed call"
            CallType.VOICEMAIL -> "Voicemail"
            CallType.REJECTED -> "Rejected call"
            CallType.ANSWERED_EXTERNALLY -> "Call answered on other device"
            CallType.UNKNOWN -> "Call"
            CallType.BLOCKED -> return null
        }
        val number = call.number.ifBlank { "Private number" }
        val who = contactName?.takeIf { it.isNotBlank() } ?: call.cachedName?.takeIf { it.isNotBlank() } ?: number
        val durationMillis = call.durationSeconds.coerceAtLeast(0) * 1000
        return CallEvent(
            title = "$prefix: $who",
            description = buildString {
                append("Number: ").append(number).append('\n')
                append("Type: ").append(prefix).append('\n')
                append("Duration: ").append(formatDuration(call.durationSeconds))
            },
            startMillis = call.dateMillis,
            endMillis = call.dateMillis + durationMillis.coerceAtLeast(MIN_EVENT_MILLIS),
        )
    }

    fun formatDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
