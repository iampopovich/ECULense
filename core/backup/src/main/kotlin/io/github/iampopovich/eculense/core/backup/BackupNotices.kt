package io.github.iampopovich.eculense.core.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * D3: «Backup not finished» reminder. Its own «Backups» channel (the existing «Data import» channel is about Car Scanner
 * imports); default importance — a missing backup is worth a sound, unlike progress. Tapping opens the app.
 */
internal object BackupNotices {
    private const val CHANNEL = "backup"
    private const val ID_UNFINISHED = 4304

    fun unfinishedExport(context: Context, show: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!show) {
            nm.cancel(ID_UNFINISHED)
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.backup_notif_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return // the prompt on the Backup screen still shows
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, ID_UNFINISHED, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val text = context.getString(R.string.backup_notif_unfinished_text)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.backup_notif_unfinished_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID_UNFINISHED, n) }
    }
}
