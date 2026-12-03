package com.connor.devqueuemanager.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.connor.devqueuemanager.MainActivity
import com.connor.devqueuemanager.data.SessionEvent
import com.connor.devqueuemanager.data.SessionEventKind

/** Posts the session-event notifications. Tapping one opens
 *  MainActivity with the session id as an intent extra; the activity
 *  (cold start or onNewIntent) hands it to the repository, and the
 *  screen opens that session's detail. */
object SessionNotifier {
    const val CHANNEL_ID = "session-events"
    const val WATCH_CHANNEL_ID = "queue-watch"
    const val WATCH_NOTIFICATION_ID = 41_001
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
        nm.createNotificationChannel(
            NotificationChannel(
                WATCH_CHANNEL_ID, "Queue watch",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "The queue watcher service is running" }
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

    fun post(context: Context, event: SessionEvent) {
        ensureChannels(context)
        val s = event.session
        val (title, body) = when (event.kind) {
            SessionEventKind.FINISHED ->
                "Session finished" to "${s.title} is ready for your review"
            SessionEventKind.NEEDS_INPUT ->
                // Plain copy per the brief: the session title and
                // the first line of the question; no record ids.
                s.title to
                    (s.needsInputQuestion
                        ?.lineSequence()?.firstOrNull { it.isNotBlank() }
                        ?: "Needs your input")
            SessionEventKind.ESCALATED ->
                "Session escalated" to
                    "${s.title} hit the review round limit"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(sessionIntent(context, s.id))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context)
                .notify((s.id + event.kind.name).hashCode(), notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted: the event is visible
            // in-app on the next open; posting is best-effort.
        }
    }
}
