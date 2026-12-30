package com.localdoc.ai.core.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.localdoc.ai.MainActivity
import com.localdoc.ai.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IndexingNotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val manager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun createChannels() {
        val indexingChannel = NotificationChannel(
            CHANNEL_INDEXING,
            context.getString(R.string.indexing_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.indexing_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(indexingChannel)
    }

    fun buildForegroundInfo(
        workId: UUID,
        notificationId: Int,
        title: String,
        stage: String,
        progressPercent: Int,
        indeterminate: Boolean = false
    ): ForegroundInfo {
        val notification = buildNotification(workId, title, stage, progressPercent, indeterminate)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    fun buildNotification(
        workId: UUID,
        title: String,
        stage: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelPending = WorkManager.getInstance(context).createCancelPendingIntent(workId)

        return NotificationCompat.Builder(context, CHANNEL_INDEXING)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Indexing: $title")
            .setContentText(stage)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.cancel_indexing),
                cancelPending
            )
            .build()
    }

    companion object {
        const val CHANNEL_INDEXING = "localdoc_indexing_channel"
    }
}
