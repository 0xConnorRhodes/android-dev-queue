package com.connor.devqueuemanager.data

/** The per-session facts the notification watcher compares between
 *  polls. A change in any of them is the event; the session's mere
 *  presence in a poll is not (a session first seen is a baseline,
 *  never an event, so a fresh install does not notify for everything
 *  that was already finished). */
data class SessionWatchState(
    val section: String,
    val needsInputQuestion: String?,
    val escalatedAt: String?,
    val reviewedAt: String?,
)

fun Session.watchState(): SessionWatchState = SessionWatchState(
    section = displaySection,
    needsInputQuestion = needsInputQuestion,
    escalatedAt = escalatedAt,
    reviewedAt = reviewedAt,
)

enum class SessionEventKind { FINISHED, NEEDS_INPUT, ESCALATED }

data class SessionEvent(val session: Session, val kind: SessionEventKind)

/** Events for sessions in [next] whose watched facts changed since
 *  the [prev] snapshot. At most one event per session per poll:
 *  escalation outranks a question, which outranks finishing. */
fun detectSessionEvents(
    prev: Map<String, SessionWatchState>,
    next: List<Session>,
): List<SessionEvent> {
    val out = mutableListOf<SessionEvent>()
    for (s in next) {
        val p = prev[s.id] ?: continue
        when {
            s.escalatedAt != null && s.escalatedAt != p.escalatedAt ->
                out += SessionEvent(s, SessionEventKind.ESCALATED)
            s.needsInputQuestion != null &&
                s.needsInputQuestion != p.needsInputQuestion ->
                out += SessionEvent(s, SessionEventKind.NEEDS_INPUT)
            s.displaySection == "finished" && s.reviewedAt == null &&
                p.section != "finished" ->
                out += SessionEvent(s, SessionEventKind.FINISHED)
        }
    }
    return out
}

/** Snapshot of a whole queue state, keyed by session id. */
fun watchSnapshot(sessions: List<Session>): Map<String, SessionWatchState> =
    sessions.associate { it.id to it.watchState() }
