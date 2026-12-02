package com.connor.devqueuemanager

import com.connor.devqueuemanager.data.Session
import com.connor.devqueuemanager.data.SessionEventKind
import com.connor.devqueuemanager.data.detectSessionEvents
import com.connor.devqueuemanager.data.watchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transition detection for the queue watcher: an event is a change
 *  between polls, never a session's mere presence. */
class SessionEventsTest {

    private fun session(
        id: String,
        section: String = "running",
        needsInput: String? = null,
        escalatedAt: String? = null,
        reviewedAt: String? = null,
    ) = Session(
        id = id, title = "Task $id", env = "host-c", state = "running",
        branch = "native/x", scopes = emptyList(), external = false,
        displaySection = section, displayLabel = "",
        finishedAt = null, reviewedAt = reviewedAt,
        engine = "muse-native",
        needsInputQuestion = needsInput, escalatedAt = escalatedAt,
    )

    @Test
    fun firstSightingIsBaselineNotAnEvent() {
        val events = detectSessionEvents(
            emptyMap(),
            listOf(session("a", section = "finished")),
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun finishingFiresOnce() {
        val before = watchSnapshot(listOf(session("a", section = "running")))
        val events = detectSessionEvents(
            before, listOf(session("a", section = "finished")))
        assertEquals(
            listOf(SessionEventKind.FINISHED), events.map { it.kind })
        // Same state again: no second event.
        val after = watchSnapshot(listOf(session("a", section = "finished")))
        assertTrue(detectSessionEvents(
            after, listOf(session("a", section = "finished"))).isEmpty())
    }

    @Test
    fun reviewedFinishDoesNotFire() {
        val before = watchSnapshot(listOf(session("a", section = "running")))
        val events = detectSessionEvents(
            before,
            listOf(session("a", section = "finished",
                reviewedAt = "2026-12-02T15:00:00Z")))
        assertTrue(events.isEmpty())
    }

    @Test
    fun needsInputFiresOnNewQuestionOnly() {
        val before = watchSnapshot(listOf(session("a")))
        val events = detectSessionEvents(
            before, listOf(session("a", needsInput = "Which host?")))
        assertEquals(
            listOf(SessionEventKind.NEEDS_INPUT), events.map { it.kind })
        val after = watchSnapshot(listOf(session("a", needsInput = "Which host?")))
        assertTrue(detectSessionEvents(
            after, listOf(session("a", needsInput = "Which host?"))).isEmpty())
        // A different question is a new event.
        val again = detectSessionEvents(
            after, listOf(session("a", needsInput = "And the branch?")))
        assertEquals(
            listOf(SessionEventKind.NEEDS_INPUT), again.map { it.kind })
    }

    @Test
    fun escalationOutranksFinish() {
        val before = watchSnapshot(listOf(session("a", section = "running")))
        val events = detectSessionEvents(
            before,
            listOf(session("a", section = "finished",
                escalatedAt = "2026-12-02T13:00:00Z")))
        assertEquals(
            listOf(SessionEventKind.ESCALATED), events.map { it.kind })
    }
}
