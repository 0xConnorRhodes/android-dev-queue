package com.connor.devqueuemanager

import com.connor.devqueuemanager.data.SessionEventKind
import com.connor.devqueuemanager.data.SessionPush
import com.connor.devqueuemanager.data.parseSessionPush
import com.connor.devqueuemanager.data.sessionNotificationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The push payload parse and the message-to-notification mapping:
 * one test per event type, plus the malformed-payload drops. The
 * daemon-side detection that produces these payloads is pinned by
 * the server's push tests. Robolectric
 * provides the real org.json implementation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionPushTest {

    @Test
    fun parsesFinishedPayload() {
        val push = parseSessionPush(
            """{"kind":"finished","session_id":"s1","title":"Fix the thing"}""",
        )
        assertEquals(
            SessionPush(SessionEventKind.FINISHED, "s1", "Fix the thing"),
            push,
        )
    }

    @Test
    fun parsesNeedsInputPayloadWithQuestion() {
        val push = parseSessionPush(
            """{"kind":"needs_input","session_id":"s2","title":"Build it",""" +
                """"question":"Which host?\nDetails follow"}""",
        )
        assertEquals(SessionEventKind.NEEDS_INPUT, push?.kind)
        assertEquals("s2", push?.sessionId)
        assertEquals("Which host?\nDetails follow", push?.question)
    }

    @Test
    fun parsesEscalatedPayload() {
        val push = parseSessionPush(
            """{"kind":"escalated","session_id":"s3","title":"Stuck task"}""",
        )
        assertEquals(SessionEventKind.ESCALATED, push?.kind)
        assertEquals("s3", push?.sessionId)
        assertNull(push?.question)
    }

    @Test
    fun dropsUnknownKindAndGarbage() {
        assertNull(parseSessionPush("""{"kind":"other","session_id":"s1"}"""))
        assertNull(parseSessionPush("not json at all"))
        assertNull(parseSessionPush("""{"kind":"finished","title":"No id"}"""))
    }

    @Test
    fun finishedNotificationText() {
        val (title, body) = sessionNotificationText(
            SessionPush(SessionEventKind.FINISHED, "s1", "Fix the thing"),
        )
        assertEquals("Session finished", title)
        assertEquals("Fix the thing is ready for your review", body)
    }

    @Test
    fun needsInputNotificationTextUsesFirstQuestionLine() {
        val (title, body) = sessionNotificationText(
            SessionPush(
                SessionEventKind.NEEDS_INPUT, "s2", "Build it",
                question = "\nWhich host?\nMore detail",
            ),
        )
        assertEquals("Build it", title)
        assertEquals("Which host?", body)
    }

    @Test
    fun needsInputNotificationTextFallsBackWithoutQuestion() {
        val (title, body) = sessionNotificationText(
            SessionPush(SessionEventKind.NEEDS_INPUT, "s2", "Build it"),
        )
        assertEquals("Build it", title)
        assertEquals("Needs your input", body)
    }

    @Test
    fun escalatedNotificationText() {
        val (title, body) = sessionNotificationText(
            SessionPush(SessionEventKind.ESCALATED, "s3", "Stuck task"),
        )
        assertEquals("Session escalated", title)
        assertEquals("Stuck task hit the review round limit", body)
    }
}
