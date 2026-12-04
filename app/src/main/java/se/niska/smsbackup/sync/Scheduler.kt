package se.niska.smsbackup.sync

import android.content.Context
import android.provider.CallLog
import android.provider.Telephony
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import se.niska.smsbackup.data.AppStore
import java.time.Duration

/**
 * Work layout:
 * - "sync": the only work that does a backup. Unique, so two backups never run at the same time.
 * - "periodic": at the interval from the settings, it queues "sync".
 * - "observer": starts when the SMS, MMS or call log database changes, and queues "sync".
 *   A content trigger fires only one time, so it is registered again each time.
 */
object Scheduler {
    const val SYNC = "sync"
    private const val PERIODIC = "periodic"
    private const val OBSERVER = "observer"

    private fun network(wifiOnly: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    /** Makes WorkManager match the schedule settings. Safe to call many times. */
    fun apply(context: Context, plan: SchedulePlan) {
        val wm = WorkManager.getInstance(context)
        val minutes = plan.periodicMinutes
        if (minutes == null) {
            wm.cancelUniqueWork(PERIODIC)
        } else {
            wm.enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<KickWorker>(Duration.ofMinutes(minutes))
                    .setConstraints(network(plan.wifiOnly))
                    .build(),
            )
        }
        if (plan.observeChanges) registerObserver(context, ExistingWorkPolicy.KEEP)
        else wm.cancelUniqueWork(OBSERVER)
    }

    /**
     * Queues a backup. If one runs now, the new one runs after it (so that new items are not missed).
     * [manual]: the user pushed the button, so run on any network and as soon as possible.
     */
    fun syncNow(context: Context, wifiOnly: Boolean, manual: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(network(wifiOnly && !manual))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(1))
            .apply { if (manual) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SYNC, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun registerObserver(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(Telephony.Sms.CONTENT_URI, true)
            .addContentUriTrigger(Telephony.Mms.CONTENT_URI, true)
            .addContentUriTrigger(CallLog.Calls.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(30))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            OBSERVER,
            policy,
            OneTimeWorkRequestBuilder<KickWorker>().setConstraints(constraints).build(),
        )
    }
}

/** Small worker for "periodic" and "observer": it only queues the real backup. */
class KickWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val plan = SchedulePlan.from(AppStore(applicationContext).currentSettings())
        Scheduler.syncNow(applicationContext, plan.wifiOnly)
        if (plan.observeChanges) Scheduler.registerObserver(applicationContext, ExistingWorkPolicy.KEEP)
        return Result.success()
    }
}
