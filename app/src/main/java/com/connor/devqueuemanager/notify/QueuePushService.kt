package com.connor.devqueuemanager.notify

import android.app.Activity
import android.content.Context
import android.util.Log
import com.connor.devqueuemanager.QueueApp
import com.connor.devqueuemanager.data.QueueApi
import com.connor.devqueuemanager.data.parseSessionPush
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import java.util.UUID

/**
 * UnifiedPush endpoint for session-event notifications (the
 * common UnifiedPush setup): the ntfy distributor holds
 * the connection and wakes this service per message, so the app
 * runs no foreground service and shows no persistent notification.
 * Registration is the fragile leg (see
 * the shared unifiedpush-realtime-notifications.md):
 * the endpoint is persisted before it is shipped, and re-shipped
 * on every app open; the server upserts by device id.
 */
class QueuePushService : PushService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        if (!notificationsEnabled(this)) {
            Log.i(TAG, "endpoint event ignored: notifications off")
            return
        }
        Log.i(TAG, "UnifiedPush endpoint registered")
        saveEndpoint(this, endpoint.url)
        shipEndpoint(this)
    }

    override fun onMessage(message: PushMessage, instance: String) {
        val raw = runCatching { String(message.content) }.getOrDefault("")
        handleSessionPush(this, raw)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Log.w(TAG, "UnifiedPush registration failed: $reason")
    }

    override fun onUnregistered(instance: String) {
        Log.i(TAG, "UnifiedPush unregistered")
        saveEndpoint(this, null)
        val id = deviceId(this)
        val app = QueueApp.get(applicationContext)
        scope.launch {
            runCatching { app.repo.queueApi().unregisterPush(id) }
        }
    }

    companion object {
        private const val TAG = "QueuePushService"
        private const val PREFS = "queue_push"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_DEVICE_ID = "device_id"

        fun deviceId(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getString(KEY_DEVICE_ID, null)
                ?: UUID.randomUUID().toString().also {
                    prefs.edit().putString(KEY_DEVICE_ID, it).apply()
                }
        }

        fun savedEndpoint(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ENDPOINT, null)

        /** The notifications toggle, read at every push seam so an
         *  off state gates registration, shipping, and delivery
         *  even if a stale endpoint or a late message arrives. */
        fun notificationsEnabled(context: Context): Boolean =
            QueueApp.get(context).settingsStore.notifyEnabled.value

        /** Drop the saved endpoint (the toggle-off path). The
         *  distributor's own onUnregistered also lands here. */
        fun clearSavedEndpoint(context: Context) {
            saveEndpoint(context, null)
        }

        private fun saveEndpoint(context: Context, endpoint: String?) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .apply {
                    if (endpoint == null) {
                        remove(KEY_ENDPOINT)
                    } else {
                        putString(KEY_ENDPOINT, endpoint)
                    }
                }.apply()
        }

        fun shipEndpoint(context: Context) {
            if (!notificationsEnabled(context)) return
            val endpoint = savedEndpoint(context) ?: return
            val id = deviceId(context)
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { QueueApp.get(context).repo.queueApi().registerPush(id, endpoint) }
                    .onFailure {
                        Log.w(TAG, "push register ship failed: ${it.message}")
                    }
            }
        }
    }
}

/**
 * The one message path: parse the payload and post the session
 * notification, unless the app is in the foreground (the queue on
 * screen already shows the state) or notifications are toggled off
 * (nothing notification-only runs then: no parse, no post, so even
 * the debug PUSH_TEST broadcast is a no-op). The debug-only e2e
 * receiver drives this same function with a test payload.
 */
fun handleSessionPush(context: Context, raw: String) {
    if (!QueuePushService.notificationsEnabled(context)) return
    val push = parseSessionPush(raw)
    if (push == null) {
        Log.w("QueuePush", "dropping unparseable push payload")
        return
    }
    if (QueueApp.inForeground) return
    SessionNotifier.post(context, push)
}

/** App-open registration (the common UnifiedPush setup). */
object PushRegistrar {
    fun register(activity: Activity) {
        if (!QueuePushService.notificationsEnabled(activity)) return
        if (UnifiedPush.getDistributors(activity).isEmpty()) return
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { success ->
            if (success) {
                UnifiedPush.register(
                    activity,
                    messageForDistributor = "Dev Queue Manager",
                )
            }
        }
    }

    /** Re-ship the saved endpoint on every app open (idempotent). */
    fun shipSavedEndpoint(context: Context) =
        QueuePushService.shipEndpoint(context)

    /** The settings toggle: write the store, then run the
     *  registration legs for that direction. One function so the
     *  store value and the registration state can never drift
     *  apart.
     *
     *  ON: register with the distributor (its onNewEndpoint
     *  persists and ships the endpoint) and re-ship an already
     *  saved endpoint immediately; the server upsert is
     *  idempotent, so alerts resume either way.
     *
     *  OFF: drop the saved endpoint, tell the server to stop
     *  sending (api/push/unregister), and unregister from the
     *  distributor so it stops waking the app at all. Safe with
     *  no distributor installed; a duplicate unregister when the
     *  distributor's own ack lands is idempotent server-side. */
    fun setNotificationsEnabled(activity: Activity, enabled: Boolean) {
        QueueApp.get(activity).settingsStore.setNotifyEnabled(enabled)
        if (enabled) {
            register(activity)
            shipSavedEndpoint(activity)
        } else {
            unregister(activity)
        }
    }

    /** The toggle-off legs, in dependency order: the saved
     *  endpoint goes first so nothing re-ships it, then the
     *  server is told, then the distributor. No server is told
     *  anything until the settings carry one (no configured
     *  queue = no registration to drop). */
    fun unregister(context: Context) {
        QueuePushService.clearSavedEndpoint(context)
        if (QueueApp.get(context).settingsStore.current().queueConfigured) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    QueueApp.get(context).repo.queueApi()
                        .unregisterPush(QueuePushService.deviceId(context))
                }.onFailure {
                    Log.w("PushRegistrar", "push unregister failed: ${it.message}")
                }
            }
        }
        if (UnifiedPush.getDistributors(context).isNotEmpty()) {
            UnifiedPush.unregister(context)
        }
    }
}
