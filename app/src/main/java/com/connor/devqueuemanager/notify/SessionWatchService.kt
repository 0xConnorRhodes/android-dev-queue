package com.connor.devqueuemanager.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.connor.devqueuemanager.QueueApp
import com.connor.devqueuemanager.data.QueueApi
import com.connor.devqueuemanager.data.SessionWatchState
import com.connor.devqueuemanager.data.detectSessionEvents
import com.connor.devqueuemanager.data.watchSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Polls the queue API and posts a notification when a session
 *  finishes, flags needs_input, or escalates. Events are state
 *  transitions observed between polls (see detectSessionEvents):
 *  the snapshot from the previous poll is persisted, the first poll
 *  after install is a silent baseline, and a session already in the
 *  shade never re-notifies for the same fact.
 *
 *  A specialUse foreground service (the established pattern):
 *  dataSync is capped at 6h/24h on Android 15 and banned from boot
 *  starts, and no platform category describes a queue watcher. */
class SessionWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api = QueueApi()
    @Volatile private var pollMs: Long = DEFAULT_POLL_MS
    @Volatile private var loopRunning = false

    override fun onCreate() {
        super.onCreate()
        SessionNotifier.ensureChannels(this)
        val notification = NotificationCompat.Builder(this, SessionNotifier.WATCH_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Dev session queue watch")
            .setContentText("Watching for finished, needs-input, and escalated sessions")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(SessionNotifier.WATCH_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(SessionNotifier.WATCH_NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        pollMs = intent?.getLongExtra(EXTRA_POLL_MS, DEFAULT_POLL_MS)
            ?.takeIf { it >= 1_000 } ?: DEFAULT_POLL_MS
        if (!loopRunning) {
            loopRunning = true
            scope.launch {
                while (true) {
                    pollOnce()
                    delay(pollMs)
                }
            }
        }
        return START_STICKY
    }

    private fun pollOnce() {
        val state = try {
            api.getState()
        } catch (e: Exception) {
            Log.w(TAG, "watch poll failed", e)
            return
        }
        val sessions = state.allSessions()
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prev = prefs.getString(KEY_SNAPSHOT, null)?.let { decodeSnapshot(it) }
        val next = watchSnapshot(sessions)
        if (prev == null) {
            // First poll ever: baseline only, no notifications.
            prefs.edit().putString(KEY_SNAPSHOT, encodeSnapshot(next)).apply()
            return
        }
        val events = detectSessionEvents(prev, sessions)
        // The app in front already shows the change live; a shade
        // notification for it would be noise.
        if (!QueueApp.inForeground) {
            for (event in events) SessionNotifier.post(this, event)
        }
        prefs.edit().putString(KEY_SNAPSHOT, encodeSnapshot(next)).apply()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "SessionWatch"
        private const val PREFS = "session_watch"
        private const val KEY_SNAPSHOT = "snapshot"
        const val EXTRA_POLL_MS = "poll_ms"
        const val DEFAULT_POLL_MS = 60_000L

        fun start(context: Context, pollMs: Long? = null) {
            val intent = Intent(context, SessionWatchService::class.java)
            if (pollMs != null) intent.putExtra(EXTRA_POLL_MS, pollMs)
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "watch service start failed", e)
            }
        }

        internal fun encodeSnapshot(map: Map<String, SessionWatchState>): String {
            val root = JSONObject()
            for ((id, w) in map) {
                root.put(id, JSONObject().apply {
                    put("section", w.section)
                    put("needs_input", w.needsInputQuestion ?: JSONObject.NULL)
                    put("escalated_at", w.escalatedAt ?: JSONObject.NULL)
                    put("reviewed_at", w.reviewedAt ?: JSONObject.NULL)
                })
            }
            return root.toString()
        }

        internal fun decodeSnapshot(json: String): Map<String, SessionWatchState> {
            val root = JSONObject(json)
            val out = mutableMapOf<String, SessionWatchState>()
            for (key in root.keys()) {
                val o = root.getJSONObject(key)
                fun text(name: String): String? =
                    if (o.isNull(name)) null else o.optString(name, "").takeIf { it.isNotEmpty() }
                out[key] = SessionWatchState(
                    section = o.optString("section", ""),
                    needsInputQuestion = text("needs_input"),
                    escalatedAt = text("escalated_at"),
                    reviewedAt = text("reviewed_at"),
                )
            }
            return out
        }
    }
}
