package se.niska.smsbackup.sync

import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import okhttp3.OkHttpClient
import se.niska.smsbackup.Notifications
import se.niska.smsbackup.auth.GoogleAuth
import se.niska.smsbackup.calendar.CalendarRepo
import se.niska.smsbackup.data.AppStore
import se.niska.smsbackup.gmail.AuthRequiredException
import se.niska.smsbackup.gmail.CachingTokenProvider
import se.niska.smsbackup.gmail.GmailClient
import se.niska.smsbackup.gmail.InsertResult
import se.niska.smsbackup.gmail.TransientException
import se.niska.smsbackup.mime.MessageComposer
import se.niska.smsbackup.source.CallLogReader
import se.niska.smsbackup.source.ContactResolver
import se.niska.smsbackup.source.MmsReader
import se.niska.smsbackup.source.NumberNormalizer
import se.niska.smsbackup.source.SmsReader
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = AppStore(ctx)
        val settings = store.currentSettings()
        if (settings.instantBackup) Scheduler.registerObserver(ctx)

        val resolver = ctx.contentResolver
        val http = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        val gmail = GmailClient(http, CachingTokenProvider(GoogleAuth(ctx, settings.accountEmail)))

        val engine = SyncEngine(
            store = store,
            sms = SmsReader(resolver),
            mms = MmsReader(resolver),
            calls = CallLogReader(resolver),
            contacts = ContactResolver(resolver),
            mail = object : MailSink {
                override suspend fun labelId(name: String) = gmail.findOrCreateLabel(name)
                override suspend fun insert(raw: ByteArray, labelId: String, threadId: String?): InsertResult =
                    gmail.insert(raw, listOf(labelId), threadId)
            },
            calendar = CalendarRepo(resolver),
            composer = MessageComposer(ZoneId.systemDefault()),
            normalizeNumber = NumberNormalizer(ctx),
        )

        val config = settings.toConfig()
        val active = buildList {
            if (config.ownerEmail != null && config.smsEnabled) add(Stream.SMS)
            if (config.ownerEmail != null && config.mmsEnabled) add(Stream.MMS)
            if (config.calendarId != null && config.callsEnabled) add(Stream.CALLS)
        }
        val total = active.sumOf { runCatching { engine.remaining(it) }.getOrDefault(0) }
        val doneBy = mutableMapOf<Stream, Int>()
        val savedBy = mutableMapOf<Stream, Int>()
        suspend fun saveTotals() {
            store.addTotals(doneBy.mapValues { (s, n) -> n - (savedBy[s] ?: 0) })
            savedBy.putAll(doneBy)
        }
        setProgress(workDataOf(KEY_DONE to 0, KEY_TOTAL to total))

        var foreground = false
        val started = System.currentTimeMillis()
        val report = engine.run(config) { stream, doneInStream ->
            doneBy[stream] = doneInStream
            val done = doneBy.values.sum()
            // A big backup takes long. Show a notification so that Android lets it run.
            if (!foreground && done >= FOREGROUND_AFTER_ITEMS) foreground = tryForeground(done, total)
            if (done % 10 == 0) {
                saveTotals()
                setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                if (foreground) setForegroundAsync(foregroundInfo(done, total))
            }
        }
        saveTotals()
        val seconds = (System.currentTimeMillis() - started) / 1000.0
        Log.i(TAG, "Backed up ${report.total} items in %.1f s (%.1f/s)".format(seconds, report.total / seconds.coerceAtLeast(0.001)))
        store.saveReport(report, System.currentTimeMillis())
        report.errors.forEach { Log.w(TAG, "Backup error", it) }

        if (report.errors.any { it is AuthRequiredException }) {
            Notifications.signInNeeded(ctx)
        }
        return if (report.errors.any { it is TransientException } && runAttemptCount < MAX_RETRIES) Result.retry()
        else Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0)

    private suspend fun tryForeground(done: Int, total: Int): Boolean = try {
        setForeground(foregroundInfo(done, total))
        true
    } catch (e: Exception) {
        // Android does not always allow a foreground service from the background. Continue without it.
        Log.i(TAG, "No foreground: ${e.message}")
        false
    }

    private fun foregroundInfo(done: Int, total: Int): ForegroundInfo {
        val notification = Notifications.progress(applicationContext, done, total)
        return ForegroundInfo(Notifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_TOTAL = "total"
        const val KEY_DONE = "done"
        private const val TAG = "SyncWorker"
        private const val FOREGROUND_AFTER_ITEMS = 50
        private const val MAX_RETRIES = 8
    }
}
