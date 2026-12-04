package se.niska.smsbackup.sync

import se.niska.smsbackup.data.Settings

/** What WorkManager must do for the schedule settings. Pure, so that JVM tests can check it. */
data class SchedulePlan(
    /** Null: no regular backup. */
    val periodicMinutes: Long?,
    /** Start a backup when the SMS, MMS or call log database changes. */
    val observeChanges: Boolean,
    val wifiOnly: Boolean,
) {
    companion object {
        /** Android runs periodic work at most every 15 minutes. */
        const val MIN_INTERVAL = 15L
        val INTERVAL_CHOICES = listOf(15, 60, 360, 1440, 0)

        fun from(s: Settings) = SchedulePlan(
            periodicMinutes = s.intervalMinutes.takeIf { it > 0 }?.toLong()?.coerceAtLeast(MIN_INTERVAL),
            observeChanges = s.instantBackup,
            wifiOnly = s.wifiOnly,
        )

        fun intervalName(minutes: Int): String = when (minutes) {
            0 -> "Off"
            15 -> "Every 15 minutes"
            60 -> "Every hour"
            1440 -> "Once a day"
            else -> if (minutes % 60 == 0) "Every ${minutes / 60} hours" else "Every $minutes minutes"
        }
    }
}
