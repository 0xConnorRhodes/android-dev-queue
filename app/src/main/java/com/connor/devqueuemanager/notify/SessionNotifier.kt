package com.connor.devqueuemanager.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.connor.devqueuemanager.MainActivity
import com.connor.devqueuemanager.R
import com.connor.devqueuemanager.data.SessionPush
import com.connor.devqueuemanager.data.sessionNotificationText

/**
 * Renders the session-event notifications. Delivery arrives by
 * UnifiedPush (QueuePushService); this object only posts.
 */
object SessionNotifier {
    const val CHANNEL_ID = "session-events"
    const val EXTRA_SESSION_ID = "session_id"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Session events",
                NotificationManager.IMPORTANCE_HIGH,
            )
        )
    }

    private fun sessionIntent(context: Context, sessionId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getActivity(
            context, sessionId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun post(context: Context, push: SessionPush) {
        ensureChannels(context)
        val (title, body) = sessionNotificationText(push)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_queue)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(sessionIntent(context, push.sessionId))
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)
                .notify((push.sessionId + push.kind.name).hashCode(), notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted: nothing to do.
        }
    }
}
