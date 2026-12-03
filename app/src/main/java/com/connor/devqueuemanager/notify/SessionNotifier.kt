package com.connor.devqueuemanager.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import android.app.Notification
import com.connor.devqueuemanager.MainActivity
import com.connor.devqueuemanager.R
import com.connor.devqueuemanager.data.SessionPush
import com.connor.devqueuemanager.data.sessionNotificationText

/** Posts the session-event notifications. Delivery arrives by
 *  UnifiedPush (QueuePushService); this object only renders.
 *  Tapping one opens MainActivity with the session id as an intent
 *  extra; the activity (cold start or onNewIntent) hands it to the
 *  repository, and the screen opens that session's detail. */
object SessionNotifier {
    const val CHANNEL_ID = "session-events"
    const val EXTRA_SESSION_ID = "session_id"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Session events",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = "A dev session finished, needs input, or escalated" }
        )
    }

    fun sessionIntent(context: Context, sessionId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_SESSION_ID, sessionId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context, sessionId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** The notification for one event. Its small icon is the
     *  app's own glyph (ic_stat_queue: the stacked queue bars as
     *  a monochrome alpha drawable), so the status bar and the
     *  shade header show this app's mark, not a stock icon. */
    fun buildNotification(context: Context, push: SessionPush): Notification {
        val (title, body) = sessionNotificationText(push)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_queue)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(sessionIntent(context, push.sessionId))
            .setAutoCancel(true)
            .build()
    }

    fun post(context: Context, push: SessionPush) {
        ensureChannels(context)
        val notification = buildNotification(context, push)
        try {
            NotificationManagerCompat.from(context)
                .notify((push.sessionId + push.kind.name).hashCode(), notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted: the event is visible
            // in-app on the next open; posting is best-effort.
        }
    }
}
