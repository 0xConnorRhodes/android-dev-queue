package com.connor.devqueuemanager.data

import org.json.JSONObject

/** The session events worth a phone notification. */
enum class SessionEventKind(val wire: String) {
    FINISHED("finished"),
    NEEDS_INPUT("needs_input"),
    ESCALATED("escalated");

    companion object {
        fun fromWire(value: String?): SessionEventKind? =
            entries.firstOrNull { it.wire == value }
    }
}

/**
 * One session event delivered by UnifiedPush. The queue daemon
 * detects the event server-side (the same transitions the old
 * on-device watcher polled for) and POSTs this payload to the
 * device's UnifiedPush endpoint; the ntfy distributor holds the
 * connection, so the app itself runs no foreground service and
 * shows no persistent notification.
 */
data class SessionPush(
    val kind: SessionEventKind,
    val sessionId: String,
    val title: String,
    val question: String? = null,
)

/** Parse a push payload. Null for anything that is not a session event. */
fun parseSessionPush(raw: String): SessionPush? {
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val kind = SessionEventKind.fromWire(json.optString("kind")) ?: return null
    val sessionId = json.optString("session_id").takeIf { it.isNotBlank() }
        ?: return null
    val title = json.optString("title").takeIf { it.isNotBlank() }
        ?: "Dev session"
    val question = json.optString("question").takeIf { it.isNotBlank() }
    return SessionPush(kind, sessionId, title, question)
}

/**
 * The notification title/body for an event: the exact copy the old
 * polling watcher posted, kept pure so unit tests pin it per kind.
 */
fun sessionNotificationText(push: SessionPush): Pair<String, String> =
    when (push.kind) {
        SessionEventKind.FINISHED ->
            "Session finished" to "${push.title} is ready for your review"
        SessionEventKind.NEEDS_INPUT -> {
            val firstLine = push.question
                ?.lineSequence()?.firstOrNull { it.isNotBlank() }
            push.title to (firstLine ?: "Needs your input")
        }
        SessionEventKind.ESCALATED ->
            "Session escalated" to "${push.title} hit the review round limit"
    }
