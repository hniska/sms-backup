package se.niska.smsbackup

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import se.niska.smsbackup.ui.MainActivity

object Notifications {
    const val PROGRESS_ID = 1
    private const val SIGN_IN_ID = 2
    private const val CH_PROGRESS = "progress"
    private const val CH_ALERTS = "alerts"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Backup progress", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Backup problems", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun progress(context: Context, done: Int, total: Int): Notification {
        createChannels(context)
        return NotificationCompat.Builder(context, CH_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Backing up")
            .setContentText(if (total > 0) "%,d of %,d".format(done, total) else "Starting…")
            .setProgress(total, done.coerceAtMost(total), total == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .build()
    }

    fun signInNeeded(context: Context) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        createChannels(context)
        val n = NotificationCompat.Builder(context, CH_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("SMS Backup: sign in again")
            .setContentText("The backup to Gmail stopped. Open the app and connect the Google account.")
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        NotificationManagerCompat.from(context).notify(SIGN_IN_ID, n)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )
}
