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
 * screen already shows the state). The debug-only e2e receiver
 * drives this same function with a test payload.
 */
fun handleSessionPush(context: Context, raw: String) {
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
}
