package se.niska.smsbackup.ui

import se.niska.smsbackup.data.ErrorKind
import se.niska.smsbackup.data.Settings
import se.niska.smsbackup.data.Status
import se.niska.smsbackup.sync.SchedulePlan

enum class SetupStep(val title: String, val action: String, val required: Boolean) {
    PERMISSIONS("Allow access to SMS, calls, contacts and calendar", "Allow", true),
    ACCOUNT("Connect your Google account", "Connect", true),
    CALENDAR("Select a calendar for calls", "Select", true),
    BACKGROUND("Let the backup run in the background", "Allow", false),
}

data class RunState(val running: Boolean, val queued: Boolean, val done: Int, val total: Int)

/** The main status card. Only one state at a time, in this priority. */
sealed interface Hero {
    data class Running(val done: Int, val total: Int) : Hero {
        val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    data object Starting : Hero
    data class NeedsSetup(val done: Int, val total: Int) : Hero
    data class Problem(val kind: ErrorKind, val details: String) : Hero
    data class UpToDate(val lastRunMillis: Long?) : Hero
}

object HomeState {
    fun steps(settings: Settings, permissionsOk: Boolean, backgroundOk: Boolean): Map<SetupStep, Boolean> = buildMap {
        put(SetupStep.PERMISSIONS, permissionsOk)
        if (settings.smsEnabled || settings.mmsEnabled) put(SetupStep.ACCOUNT, settings.accountEmail != null)
        if (settings.callsEnabled) put(SetupStep.CALENDAR, settings.calendarId != null)
        put(SetupStep.BACKGROUND, backgroundOk)
    }

    fun hero(settings: Settings, status: Status, run: RunState, steps: Map<SetupStep, Boolean>): Hero {
        val required = steps.filterKeys { it.required }
        return when {
            run.running -> Hero.Running(run.done, run.total)
            run.queued -> Hero.Starting
            required.values.any { !it } -> Hero.NeedsSetup(steps.values.count { it }, steps.size)
            status.lastError != null -> Hero.Problem(status.errorKind ?: ErrorKind.OTHER, status.lastError)
            else -> Hero.UpToDate(status.lastRunMillis)
        }
    }

    /** One line that tells when the next backup runs. */
    fun scheduleSummary(s: Settings): String {
        val plan = SchedulePlan.from(s)
        val parts = buildList {
            if (plan.observeChanges) add("after each new SMS or call")
            plan.periodicMinutes?.let { add(SchedulePlan.intervalName(it.toInt()).lowercase()) }
        }
        val base = if (parts.isEmpty()) "Automatic backup is off. Use \"Back up now\"."
        else "Backs up " + parts.joinToString(" and ") + "."
        return if (plan.wifiOnly && parts.isNotEmpty()) "$base Only on Wi-Fi." else base
    }

    fun problemTitle(kind: ErrorKind) = when (kind) {
        ErrorKind.SIGN_IN -> "Connect your Google account again"
        ErrorKind.TEMPORARY -> "Backup paused. It tries again soon."
        ErrorKind.OTHER -> "The last backup had a problem"
    }
}
