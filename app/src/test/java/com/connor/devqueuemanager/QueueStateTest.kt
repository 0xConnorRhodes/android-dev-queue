package com.connor.devqueuemanager

import com.connor.devqueuemanager.data.ModelOption
import com.connor.devqueuemanager.data.QueueState
import com.connor.devqueuemanager.data.badgesFor
import com.connor.devqueuemanager.data.backendLabelFor
import com.connor.devqueuemanager.data.modelLabelFor
import com.connor.devqueuemanager.data.sessionIdLine
import com.connor.devqueuemanager.data.ClearResult
import com.connor.devqueuemanager.data.parseNativeTarget
import com.connor.devqueuemanager.data.parseTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Parses the GET api/state shape (the web app's the server's clean() fields)
 *  and validates the target input rules. Robolectric provides the real
 *  org.json implementation (the JVM android.jar stubs throw). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueueStateTest {

    private val sample = """
    {
      "target": 3,
      "native_target": 6,
      "enabled": true,
      "default_model": "zai/glm-5.3-flash",
      "queued": [
        {"id": "s1", "title": "First task", "env": "host-c", "state": "queued",
         "parked": true, "position": 10, "branch": "t3/feat-a",
         "scopes": ["app"], "external": false,
         "display_section": "queued", "display_label": "",
         "model": "muse/muse-coding", "model_label": "Muse",
         "start_requested": true,
         "finished_at": null, "reviewed_at": null},
        {"id": "s2", "title": "External probe", "env": "", "state": "queued",
         "position": 20, "branch": "", "scopes": [],
         "external": true, "display_section": "queued",
         "display_label": "", "finished_at": null, "reviewed_at": null}
      ],
      "running": [
        {"id": "s3", "title": "Working", "env": "host-c", "state": "running",
         "position": 0, "branch": "t3/feat-b", "scopes": [],
         "external": false, "display_section": "running",
         "display_label": "waiting for token reset",
         "finished_at": null, "reviewed_at": null}
      ],
      "failed": [
        {"id": "s6", "title": "Broke", "env": "host-b", "state": "failed",
         "position": 0, "branch": "t3/feat-x", "scopes": [],
         "external": false, "display_section": "failed", "display_label": "failed",
         "fail_reason": "session run failed: boom", "thread_id": "t-s6",
         "finished_at": "2026-11-24T09:30:00Z", "reviewed_at": null}
      ],
      "finished": [
        {"id": "s4", "title": "Done", "env": "host-c", "state": "closed",
         "position": 0, "branch": "t3/feat-c", "scopes": [],
         "external": false, "display_section": "finished", "display_label": "",
         "finished_at": "2026-11-24T10:00:00Z", "reviewed_at": null}
      ],
      "reviewed": [
        {"id": "s5", "title": "Checked", "env": "host-c", "state": "closed",
         "position": 0, "branch": "", "scopes": [],
         "external": false, "display_section": "finished", "display_label": "",
         "finished_at": "2026-11-23T09:00:00Z",
         "reviewed_at": "2026-11-24T11:00:00Z"}
      ],
      "token_reset": "Tokens reset at Tue Nov 24, 9:00 AM CST"
    }
    """.trimIndent()

    @Test
    fun parseFullState() {
        val s = QueueState.parse(sample)
        assertEquals(3, s.target)
        assertEquals(6, s.nativeTarget)
        assertTrue(s.enabled)
        assertEquals("zai/glm-5.3-flash", s.defaultModel)
        assertEquals("Tokens reset at Tue Nov 24, 9:00 AM CST", s.tokenReset)
        assertEquals(2, s.queued.size)
        assertEquals(1, s.running.size)
        assertEquals(1, s.failed.size)
        assertEquals(1, s.finished.size)
        assertEquals(1, s.reviewed.size)
    }

    @Test
    fun sessionFieldsSurvive() {
        val s = QueueState.parse(sample)
        val first = s.queued[0]
        assertEquals("s1", first.id)
        assertEquals("First task", first.title)
        assertEquals("host-c", first.env)
        assertEquals("queued", first.state)
        assertTrue(first.parked)
        assertEquals("t3/feat-a", first.branch)
        assertEquals(listOf("app"), first.scopes)
        assertTrue(!first.external)
        assertEquals("queued", first.displaySection)
        assertEquals("", first.displayLabel)
        assertNull(first.finishedAt)
        assertNull(first.reviewedAt)
        assertEquals("muse/muse-coding", first.model)
        assertEquals("Muse", first.modelLabel)
        assertTrue(first.startRequested)
        // A record with no model fields defaults to GLM.
        val second = s.queued[1]
        assertEquals("zai/glm-5.3-flash", second.model)
        assertEquals("GLM-5.3-Flash", second.modelLabel)
        assertTrue(!second.startRequested)

        val running = s.running[0]
        assertEquals("waiting for token reset", running.displayLabel)
        assertEquals("running", running.displaySection)

        val failed = s.failed[0]
        assertEquals("failed", failed.displaySection)
        assertEquals("failed", failed.displayLabel)
        assertEquals("session run failed: boom", failed.failReason)
        assertEquals("t-s6", failed.threadId)
        assertEquals("2026-11-24T09:30:00Z", failed.finishedAt)

        val fin = s.finished[0]
        assertEquals("2026-11-24T10:00:00Z", fin.finishedAt)
        assertNull(fin.reviewedAt)

        val rev = s.reviewed[0]
        assertEquals("2026-11-24T11:00:00Z", rev.reviewedAt)
    }

    @Test
    fun parkedRecordParses() {
        val s = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [{"id": "p1", "title": "Parked task", "env": "host-c",
            "state": "queued", "parked": true,
            "position": 10, "branch": "t3/clock", "scopes": [],
            "external": false, "display_section": "queued",
            "display_label": "Parked", "finished_at": null,
            "reviewed_at": null}],
          "running": [], "finished": [], "reviewed": [],
          "token_reset": null}""")
        val p = s.queued.single()
        assertTrue(p.parked)
        assertTrue(!p.resumeRequested)
        assertEquals("queued", p.displaySection)
        assertEquals("Parked", p.displayLabel)
    }

    @Test
    fun exclusiveRecordParses() {
        val s = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [{"id": "x1", "title": "Infra change", "env": "host-c",
            "state": "queued", "exclusive": true,
            "position": 10, "branch": "t3/infra", "scopes": [],
            "external": false, "display_section": "queued",
            "display_label": "", "finished_at": null,
            "reviewed_at": null}],
          "running": [], "finished": [], "reviewed": [],
          "token_reset": null}""")
        assertTrue(s.queued.single().exclusive)
    }

    @Test
    fun nullTokenResetParses() {
        val s = QueueState.parse(sample.replace(
            "\"token_reset\": \"Tokens reset at Tue Nov 24, 9:00 AM CST\"",
            "\"token_reset\": null"))
        assertNull(s.tokenReset)
    }

    @Test
    fun missingOptionalFieldsTolerated() {
        val s = QueueState.parse("""{"target":0,"enabled":false,
            "queued":[],"running":[],"finished":[],"reviewed":[],
            "token_reset":null}""")
        assertEquals(0, s.target)
        assertTrue(!s.enabled)
        assertTrue(s.queued.isEmpty() && s.running.isEmpty() &&
            s.failed.isEmpty() &&
            s.finished.isEmpty() && s.reviewed.isEmpty())
    }

    @Test
    fun statusLogParses() {
        val json = """{"target": 1, "enabled": true, "queued": [],
          "running": [
            {"id": "n1", "title": "Native", "env": "host-a",
             "state": "running", "branch": "native/x", "scopes": [],
             "external": false, "display_section": "running",
             "display_label": "working", "engine": "muse-native",
             "finished_at": null, "reviewed_at": null,
             "status_log": [
               {"summary": "started", "at": "2026-12-02T10:00:00Z"},
               {"summary": "half done", "at": "2026-12-02T10:05:00Z"}]}],
          "finished": [], "reviewed": [], "token_reset": null}"""
        val log = QueueState.parse(json).running[0].statusLog
        assertEquals(2, log.size)
        assertEquals("started", log[0].summary)
        assertEquals("2026-12-02T10:00:00Z", log[0].at)
        assertEquals("half done", log[1].summary)
        // A record with no feed parses as an empty list.
        assertTrue(QueueState.parse(json).queued.isEmpty())
    }

    @Test
    fun relativeTimeFormats() {
        val now = java.time.Instant.parse("2026-12-02T12:00:00Z")
        assertEquals("just now",
            com.connor.devqueuemanager.data.relativeTime(
                "2026-12-02T11:59:30Z", now))
        assertEquals("12 min ago",
            com.connor.devqueuemanager.data.relativeTime(
                "2026-12-02T11:48:00Z", now))
        assertEquals("2 h ago",
            com.connor.devqueuemanager.data.relativeTime(
                "2026-12-02T10:00:00Z", now))
        assertEquals("1 d ago",
            com.connor.devqueuemanager.data.relativeTime(
                "2026-12-01T10:00:00Z", now))
        assertEquals("",
            com.connor.devqueuemanager.data.relativeTime(null, now))
        assertEquals("",
            com.connor.devqueuemanager.data.relativeTime("junk", now))
    }

    @Test
    fun modelOptionsParse() {
        val models = ModelOption.parseList("""{"models": [
          {"model": "muse/muse-coding", "label": "Muse", "provider": null},
          {"model": "claude-opus-5-5", "label": "Claude Opus 5.5", "provider": "claudeAgent"}]}""")
        assertEquals(2, models.size)
        // Muse is native: the server sends a null provider, which
        // parses as "" instead of failing the whole model list.
        assertEquals("", models[0].provider)
        assertEquals("claudeAgent", models[1].provider)
    }

    @Test
    fun clearResultParsesCountsAndSkipReasons() {
        val full = ClearResult.parse(
            """{"section": "finished", "closed": 290, "skipped": 2,
               "skip_reasons": {"guard refused: displays as running": 2}}""".trimIndent(),
        )
        assertEquals("finished", full.section)
        assertEquals(290, full.closed)
        assertEquals(2, full.skipped)
        assertEquals(
            "clear finished: closed 290, skipped 2 " +
                "(guard refused: displays as running ×2)",
            "clear ${full.section}: ${full.outcome()}",
        )
        val bare = ClearResult.parse(
            """{"section": "failed", "closed": 3, "skipped": 0,
               "skip_reasons": {}}""".trimIndent(),
        )
        assertEquals("clear failed: closed 3", "clear ${bare.section}: ${bare.outcome()}")
        // A bare 200 body without the count fields still parses.
        val empty = ClearResult.parse("{}")
        assertEquals(0, empty.closed)
        assertEquals(0, empty.skipped)
        assertEquals(emptyMap<String, Int>(), empty.skipReasons)
    }

    @Test
    fun targetRange() {
        assertEquals(0, parseTarget("0"))
        assertEquals(10, parseTarget("10"))
        assertEquals(7, parseTarget(" 7 "))
        assertNull(parseTarget("11"))
        assertNull(parseTarget("-1"))
        assertNull(parseTarget(""))
        assertNull(parseTarget("abc"))
        assertNull(parseTarget("3.5"))
    }

    @Test
    fun nativeTargetRange() {
        assertEquals(1, parseNativeTarget("1"))
        assertEquals(50, parseNativeTarget("50"))
        assertEquals(7, parseNativeTarget(" 7 "))
        assertNull(parseNativeTarget("0"))
        assertNull(parseNativeTarget("51"))
        assertNull(parseNativeTarget("-1"))
        assertNull(parseNativeTarget(""))
        assertNull(parseNativeTarget("abc"))
        assertNull(parseNativeTarget("3.5"))
    }

    @Test
    fun nativeTargetDefaultsAndRunningCount() {
        // No native_target key (an older payload or cache): the
        // daemon's default of 10 shows. The one running session
        // carries no engine field, so it counts as Pi.
        val s = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [], "finished": [], "reviewed": [], "token_reset": null,
          "running": [{"id": "p1", "title": "Pi task", "env": "host-c",
            "state": "running", "position": 0, "branch": "",
            "scopes": [], "external": false, "display_section": "running",
            "display_label": "", "finished_at": null, "reviewed_at": null}]}""")
        assertEquals(10, s.nativeTarget)
        assertEquals(0, s.runningNativeCount)
    }

    @Test
    fun nativeSessionFieldsParse() {
        val s = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [],
          "running": [{"id": "n1", "title": "Native task", "env": "host-a",
            "state": "running", "position": 0, "branch": "native/x",
            "scopes": ["the queue daemon"], "external": false,
            "display_section": "running", "display_label": "working",
            "engine": "muse-native", "brief": "Build the thing",
            "worker_status": {"summary": "half done", "updated_at": "2026-12-02T10:00:00Z"},
            "review_rounds": 2,
            "review_log": [{"round": 1, "at": "2026-12-02T11:00:00Z",
              "result": "defects", "defects": ["bug A"], "note": "fix it"},
              {"round": 2, "at": "2026-12-02T12:00:00Z",
              "result": "pass", "defects": [], "note": null}],
            "needs_input": {"question": "Which host?", "at": "2026-12-02T12:30:00Z"},
            "run_log": [{"at": "2026-12-02T10:30:00Z", "command": "pytest -q",
              "rc": 0, "output_tail": "78 passed"}],
            "escalated_at": "2026-12-02T13:00:00Z",
            "finished_at": null, "reviewed_at": null}],
          "finished": [], "reviewed": [], "token_reset": null}""")
        assertEquals(10, s.nativeTarget)
        assertEquals(1, s.runningNativeCount)
        val n = s.running.single()
        assertEquals("muse-native", n.engine)
        // A Muse record has no engine badge; the Muse chip is it.
        assertEquals("", n.engineLabel)
        assertTrue(n.isNative)
        assertEquals("Build the thing", n.brief)
        assertEquals("half done", n.workerStatusSummary)
        assertEquals("2026-12-02T10:00:00Z", n.workerStatusAt)
        assertEquals(2, n.reviewRounds)
        assertEquals(2, n.reviewLog.size)
        assertEquals("defects", n.reviewLog[0].result)
        assertEquals(listOf("bug A"), n.reviewLog[0].defects)
        assertEquals("fix it", n.reviewLog[0].note)
        assertEquals("pass", n.reviewLog[1].result)
        assertNull(n.reviewLog[1].note)
        assertEquals("Which host?", n.needsInputQuestion)
        assertEquals("2026-12-02T12:30:00Z", n.needsInputAt)
        assertEquals(1, n.runLog.size)
        assertEquals("pytest -q", n.runLog[0].command)
        assertEquals(0, n.runLog[0].rc)
        assertEquals("78 passed", n.runLog[0].outputTail)
        assertEquals("2026-12-02T13:00:00Z", n.escalatedAt)
        // A native record has no backend, so none of the Phase 2
        // backend fields parse.
        assertNull(n.backend)
        assertNull(n.agentId)
        assertNull(n.workspaceId)
        assertNull(n.paseoUrl)
        // A record with no engine field is a Pi session.
        val p = QueueState.parse(sample).queued[0]
        assertEquals("pi", p.engine)
        assertEquals("Pi", p.engineLabel)
        assertTrue(!p.isNative)
        assertNull(p.workerStatusSummary)
        assertTrue(p.reviewLog.isEmpty())
        assertTrue(p.runLog.isEmpty())
    }

    @Test
    fun inputHistoryParses() {
        val s = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [],
          "running": [{"id": "n1", "title": "Native task", "env": "host-a",
            "state": "running", "position": 0, "branch": "native/x",
            "scopes": [], "external": false,
            "display_section": "running", "display_label": "working",
            "engine": "muse-native",
            "needs_input": {"question": "Second question?",
              "at": "2026-12-02T14:00:00Z"},
            "input_history": [{"question": "Which host?",
              "at": "2026-12-02T12:30:00Z", "answer": "the first host",
              "answered_at": "2026-12-02T12:45:00Z",
              "answer_wake_sent": true}],
            "finished_at": null, "reviewed_at": null}],
          "finished": [], "reviewed": [], "token_reset": null}""")
        val n = s.running.single()
        assertEquals("Second question?", n.needsInputQuestion)
        assertEquals(1, n.inputHistory.size)
        val e = n.inputHistory[0]
        assertEquals("Which host?", e.question)
        assertEquals("2026-12-02T12:30:00Z", e.at)
        assertEquals("the first host", e.answer)
        assertEquals("2026-12-02T12:45:00Z", e.answeredAt)
        // A record with no input_history parses to an empty list.
        val p = QueueState.parse(sample).queued[0]
        assertTrue(p.inputHistory.isEmpty())
    }

    @Test
    fun backendFieldsParseAndBadge() {
        val state = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [],
          "running": [
            {"id": "ps1", "title": "Paseo task", "env": "host-c",
             "state": "running", "position": 0,
             "display_section": "running", "display_label": "working",
             "engine": "pi", "backend": "paseo",
             "agent_id": "ag-42", "workspace_id": "ws-7",
             "paseo_url": "http://localhost:6767",
             "branch": "paseo/backend-badge"},
            {"id": "t31", "title": "T3 task", "env": "host-c",
             "state": "running", "position": 0,
             "display_section": "running", "display_label": "working",
             "engine": "pi", "backend": "t3", "thread_id": "t-9",
             "branch": "t3/backend-badge"}],
          "finished": [], "reviewed": [], "token_reset": null}""")
        val paseo = state.running[0]
        assertEquals("paseo", paseo.backend)
        assertEquals("ag-42", paseo.agentId)
        assertEquals("ws-7", paseo.workspaceId)
        assertEquals("http://localhost:6767", paseo.paseoUrl)
        assertTrue(paseo.isPaseo)
        assertEquals("Paseo", paseo.backendLabel)
        assertTrue(paseo.branch.startsWith("paseo/"))
        // The id line labels the paseo agent id agent, not thread.
        assertEquals("agent ag-42", sessionIdLine(paseo))
        val t3 = state.running[1]
        assertEquals("t3", t3.backend)
        assertEquals("T3", t3.backendLabel)
        assertTrue(!t3.isPaseo)
        assertEquals("thread t-9", sessionIdLine(t3))
    }

    @Test
    fun backendAbsentOrOldPayloadsStayT3AndParse() {
        // The server treats an absent backend on a pi record as t3
        // (the pre-Phase-2 default), so the badge still reads T3 and
        // the thread line is unchanged. Every Phase 2 field is
        // optional: an old cached payload without any of them parses
        // clean and displays exactly as before.
        val state = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [],
          "running": [{"id": "old1", "title": "Old payload",
            "env": "host-c", "state": "running", "position": 0,
            "display_section": "running", "display_label": "working",
            "engine": "pi", "thread_id": "t-old"}],
          "finished": [], "reviewed": [], "token_reset": null}""")
        val old = state.running.single()
        assertNull(old.backend)
        assertNull(old.agentId)
        assertNull(old.workspaceId)
        assertNull(old.paseoUrl)
        assertEquals("T3", old.backendLabel)
        assertTrue(!old.isPaseo)
        assertEquals("thread t-old", sessionIdLine(old))
    }

    @Test
    fun badgeRowsPinEngineAndModelChips() {
        // A native (Muse) record's badges are exactly [Muse]:
        // no engine badge, just the model chip.
        val native = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [],
          "running": [{"id": "n1", "title": "Native task",
            "env": "host-a", "state": "running", "position": 0,
            "display_section": "running",
            "engine": "muse-native", "model": "muse/muse-coding",
            "model_label": "Muse"}],
          "finished": [], "reviewed": [], "token_reset": null}""")
            .running.single()
        assertEquals(listOf("Muse"), badgesFor(native))
        assertEquals("", backendLabelFor("muse-native", null))
        assertEquals("Muse", modelLabelFor("muse/muse-coding"))
        // A Pi record keeps its Pi badge ahead of the backend and
        // model chips; the backend badge sits next to the engine
        // badge ("t3" renders as T3).
        val pi = QueueState.parse("""{"target":3,"enabled":true,
          "queued": [{"id": "p1", "title": "Pi task",
            "env": "host-a", "state": "queued", "position": 0,
            "display_section": "queued",
            "engine": "pi", "model": "zai/glm-5.4",
            "model_label": "GLM-5.4"}],
          "running": [], "finished": [], "reviewed": [],
          "token_reset": null}""").queued.single()
        assertEquals(listOf("Pi", "T3", "GLM-5.4"), badgesFor(pi))
        assertEquals("T3", backendLabelFor("pi", null))
        assertEquals("T3", backendLabelFor("pi", "t3"))
        assertEquals("Paseo", backendLabelFor("pi", "paseo"))
    }
}
