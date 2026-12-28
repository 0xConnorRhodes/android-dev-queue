package com.connor.devqueuemanager.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * Debug-only e2e seam: a real UnifiedPush delivery cannot be
 * simulated from adb (the distributor binds to the app process),
 * so this receiver takes the event fields as broadcast extras,
 * assembles the exact JSON payload the queue daemon sends, and
 * runs it through the same handler QueuePushService uses. Debug
 * builds only; the release APK does not contain it.
 */
class PushTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val payload = JSONObject()
            .put("kind", intent.getStringExtra("kind") ?: "")
            .put("session_id", intent.getStringExtra("session_id") ?: "")
            .put("title", intent.getStringExtra("title") ?: "")
            .put(
                "question",
                intent.getStringExtra("question") ?: JSONObject.NULL,
            )
            .toString()
        handleSessionPush(context, payload)
    }
}
