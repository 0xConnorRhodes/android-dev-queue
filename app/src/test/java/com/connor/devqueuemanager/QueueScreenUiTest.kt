package com.connor.devqueuemanager

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Intent
import org.robolectric.Shadows
import com.connor.devqueuemanager.data.ModelOption
import com.connor.devqueuemanager.data.QuotaUiState
import com.connor.devqueuemanager.data.QueueState
import com.connor.devqueuemanager.data.QueueUiState
import com.connor.devqueuemanager.data.InputExchange
import com.connor.devqueuemanager.data.Session
import com.connor.devqueuemanager.ui.QueueActions
import com.connor.devqueuemanager.ui.QueueScreen
import com.connor.devqueuemanager.ui.SessionDetail
import com.connor.devqueuemanager.ui.theme.DevQueueTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun session(
    id: String,
    title: String,
    section: String = "queued",
    external: Boolean = false,
    label: String = "",
    finishedAt: String? = null,
    model: String = "zai/glm-5.3-flash",
    modelLabel: String = "GLM-5.3-Flash",
    parked: Boolean = false,
    resumeRequested: Boolean = false,
    failReason: String? = null,
    threadId: String? = null,
    needsInputQuestion: String? = null,
    inputHistory: List<InputExchange> = emptyList(),
    engine: String = "pi",
    backend: String? = null,
    agentId: String? = null,
    paseoUrl: String? = null,
) = Session(
    id = id, title = title, env = "host-c", state = "queued",
    parked = parked, resumeRequested = resumeRequested,
    branch = "t3/x", scopes = listOf("apps"), external = external,
    displaySection = section, displayLabel = label,
    failReason = failReason, threadId = threadId, finishedAt = finishedAt,
    reviewedAt = null, model = model, modelLabel = modelLabel,
    needsInputQuestion = needsInputQuestion,
    needsInputAt = if (needsInputQuestion != null) "2026-12-02T12:30:00Z" else null,
    inputHistory = inputHistory,
    engine = engine,
    backend = backend, agentId = agentId, paseoUrl = paseoUrl,
)

/** Rung 1: render the full screen under Robolectric and assert section
 *  rules, per-state buttons, badges, and empty states.
 *
 *  Existence assertions only (assertExists / exists()): under Robolectric
 *  assertIsDisplayed misreports nodes as not displayed, see
 *  the shared Robolectric graphics note
 *  and-libstdcxx.md. The LazyColumn only composes near-viewport items, so
 *  everything below the fold is reached with performScrollToNode first.
 *  Display and overlap checks belong to the AVD e2e dumps + screenshots. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QueueScreenUiTest {

    @get:Rule
    val rule = createComposeRule()

    private class RecordingActions : QueueActions {
        val calls = mutableListOf<String>()
        override fun refreshAll() { calls.add("refreshAll") }
        override fun refresh() { calls.add("refresh") }
        override fun setTarget(target: Int) { calls.add("target:$target") }
        override fun setNativeTarget(target: Int) { calls.add("nativeTarget:$target") }
        override fun setEnabled(enabled: Boolean) { calls.add("enabled:$enabled") }
        override fun park(id: String) { calls.add("park:$id") }
        override fun resume(id: String) { calls.add("resume:$id") }
        override fun cancel(id: String) { calls.add("cancel:$id") }
        override fun review(id: String) { calls.add("review:$id") }
        override fun unreview(id: String) { calls.add("unreview:$id") }
        override fun move(id: String, direction: String) { calls.add("move:$id:$direction") }
        override fun reorder(order: List<String>) { calls.add("reorder:$order") }
        override fun setModel(id: String, model: String) { calls.add("model:$id:$model") }
        override fun setDefaultModel(model: String) { calls.add("defaultModel:$model") }
        override fun startNow(id: String) { calls.add("start:$id") }
        override fun answer(id: String, answer: String) { calls.add("answer:$id:$answer") }
        override fun clearFailed(ids: List<String>) { calls.add("clearFailed:$ids") }
        override fun clearFinished(ids: List<String>) { calls.add("clearFinished:$ids") }
        override fun clearReviewed(ids: List<String>) { calls.add("clearReviewed:$ids") }
    }

    private fun state(
        queued: List<Session> = emptyList(),
        running: List<Session> = emptyList(),
        failed: List<Session> = emptyList(),
        finished: List<Session> = emptyList(),
        reviewed: List<Session> = emptyList(),
        tokenReset: String? = null,
        target: Int = 3,
        nativeTarget: Int = 10,
        enabled: Boolean = true,
    ) = QueueState(target, nativeTarget, enabled, queued, running, failed,
        finished, reviewed, tokenReset)

    private var recording: RecordingActions? = null

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Bring the node carrying [text] into the LazyColumn viewport. */
    private fun scrollTo(text: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("queue-list").performScrollToNode(hasText(text))
        rule.waitForIdle()
        return rule.onNodeWithText(text)
    }

    private fun setContent(
        s: QueueUiState,
        quota: QuotaUiState = QuotaUiState(),
    ): RecordingActions {
        val actions = RecordingActions()
        recording = actions
        rule.setContent {
            QueueScreen(ui = s, quota = quota, errors = MutableSharedFlow(), actions = actions,
                models = listOf(
                    ModelOption("muse/muse-coding", "Muse", ""),
                    ModelOption("zai/glm-5.3-flash", "GLM-5.3-Flash", "pi"),
                    ModelOption("zai/glm-5.3", "GLM-5.3", "pi"),
                    ModelOption("zai/glm-5.4", "GLM-5.4", "pi"),
                    ModelOption("claude-opus-5-5", "Claude Opus 5.5", "claudeAgent"),
                ))
        }
        rule.waitForIdle()
        return actions
    }

    @Test
    fun allSectionsRender() {
        setContent(QueueUiState.Ready(state(
            queued = listOf(session("q1", "Alpha task")),
            running = listOf(session("r1", "Beta work", section = "running")),
            failed = listOf(session("x1", "Epsilon broke", section = "failed",
                label = "failed", finishedAt = "2026-11-24T09:00:00Z",
                failReason = "session run failed: boom", threadId = "t-x1")),
            finished = listOf(session("f1", "Gamma done", section = "finished",
                finishedAt = "2026-11-24T10:00:00Z")),
            reviewed = listOf(session("v1", "Delta checked", section = "finished")),
        )))
        // GLM + banner + controls now lead the list; sections sit below
        // the Robolectric viewport fold.
        scrollTo("Alpha task")
        assertTrue(exists("Queued"))
        assertTrue(exists("Alpha task"))
        scrollTo("Running")
        assertTrue(exists("Running"))
        assertTrue(exists("Beta work"))
        // Failed starts collapsed, above Finished: heading + count
        // visible, card not composed until the heading is tapped.
        scrollTo("Failed")
        assertTrue(exists("Failed"))
        assertTrue(!exists("Epsilon broke"))
        rule.onNodeWithTag("section-header-Failed").performClick()
        rule.waitForIdle()
        scrollTo("Epsilon broke")
        assertTrue(exists("failed 2026-11-24T09:00:00Z"))
        assertTrue(exists("session run failed: boom"))
        scrollTo("Gamma done")
        assertTrue(exists("Finished"))
        assertTrue(exists("completed 2026-11-24T10:00:00Z"))
        scrollTo("Reviewed")
        assertTrue(exists("Reviewed"))
        assertTrue(exists("(1)"))
        // Queued/Running/Finished start expanded on a cold start (asserted
        // above). Failed (asserted above) and Reviewed start collapsed:
        // their cards are not composed.
        assertTrue(!exists("Delta checked"))
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        scrollTo("Delta checked")
        assertTrue(exists("Delta checked"))
    }

    @Test
    fun sectionsFoldAndUnfoldFromHeading() {
        setContent(QueueUiState.Ready(state(
            queued = listOf(session("q1", "Alpha task")),
            running = listOf(session("r1", "Beta work", section = "running")),
            failed = listOf(session("x1", "Epsilon broke", section = "failed",
                label = "failed", finishedAt = "2026-11-24T09:00:00Z",
                failReason = "session run failed: boom", threadId = "t-x1")),
        )))
        // Fold Queued by tapping its heading: sessions hide, the heading
        // and its count stay.
        scrollTo("Queued")
        rule.onNodeWithTag("section-header-Queued").performClick()
        rule.waitForIdle()
        assertTrue(exists("Queued"))
        assertTrue(exists("(1)"))
        assertTrue(!exists("Alpha task"))
        // Tap again: sessions return.
        rule.onNodeWithTag("section-header-Queued").performClick()
        rule.waitForIdle()
        scrollTo("Alpha task")
        assertTrue(exists("Alpha task"))
        // Same for Running.
        scrollTo("Running")
        rule.onNodeWithTag("section-header-Running").performClick()
        rule.waitForIdle()
        assertTrue(exists("Running"))
        assertTrue(!exists("Beta work"))
        rule.onNodeWithTag("section-header-Running").performClick()
        rule.waitForIdle()
        scrollTo("Beta work")
        assertTrue(exists("Beta work"))
        // Failed starts collapsed: heading + count stay, card hidden,
        // tap shows it, tap again hides it.
        scrollTo("Failed")
        assertTrue(exists("Failed"))
        assertTrue(!exists("Epsilon broke"))
        rule.onNodeWithTag("section-header-Failed").performClick()
        rule.waitForIdle()
        scrollTo("Epsilon broke")
        assertTrue(exists("Epsilon broke"))
        scrollTo("Failed")
        rule.onNodeWithTag("section-header-Failed").performClick()
        rule.waitForIdle()
        assertTrue(exists("Failed"))
        assertTrue(!exists("Epsilon broke"))
    }

    @Test
    fun longPressCopiesSessionTitleInEverySection() {
        setContent(QueueUiState.Ready(state(
            queued = listOf(session("q1", "Alpha task")),
            running = listOf(session("r1", "Beta work", section = "running")),
            finished = listOf(session("f1", "Gamma done", section = "finished")),
            reviewed = listOf(session("v1", "Delta checked", section = "finished")),
        )))
        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        // Reviewed starts collapsed: expand it so its row is composed.
        scrollTo("Reviewed")
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        for (title in listOf("Alpha task", "Beta work", "Gamma done", "Delta checked")) {
            scrollTo(title)
            rule.onNodeWithText(title).performTouchInput { longClick() }
            rule.waitForIdle()
            assertEquals(title, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        // A normal tap does not copy.
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("x", "sentinel"))
        scrollTo("Beta work")
        rule.onNodeWithText("Beta work").performClick()
        rule.waitForIdle()
        assertEquals("sentinel", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun emptyStates() {
        setContent(QueueUiState.Ready(state()))
        scrollTo("Queue is empty.")
        assertTrue(exists("Queue is empty."))
        scrollTo("Nothing running.")
        assertTrue(exists("Nothing running."))
        // No Failed section at all when failed is empty: no heading
        // (checked by tag, since the header note mentions the word)
        // and no empty placeholder.
        assertTrue(rule.onAllNodesWithTag("section-header-Failed")
            .fetchSemanticsNodes().isEmpty())
        assertTrue(!exists("Nothing failed."))
        scrollTo("Nothing finished.")
        assertTrue(exists("Nothing finished."))
        // No reviewed section at all when empty.
        assertTrue(!exists("Reviewed"))
    }

    @Test
    fun failedDetailShowsFullReasonAndThread() {
        val reason = "session run failed: pi exited 1 while compiling the queue manager module"
        setContent(QueueUiState.Ready(state(
            failed = listOf(session("x1", "Epsilon broke", section = "failed",
                label = "failed", finishedAt = "2026-11-24T09:00:00Z",
                failReason = reason, threadId = "t-x1")),
        )))
        // Failed starts collapsed: expand it first.
        scrollTo("Failed")
        rule.onNodeWithTag("section-header-Failed").performClick()
        rule.waitForIdle()
        scrollTo("Epsilon broke")
        assertTrue(exists("failed 2026-11-24T09:00:00Z"))
        // Thread id is only in the detail view, not the row.
        assertTrue(!exists("thread t-x1"))
        scrollTo("Details")
        rule.onNodeWithText("Details").performClick()
        rule.waitForIdle()
        assertTrue(exists(reason))
        assertTrue(exists("thread t-x1"))
    }

    @Test
    fun paseoFailedShowsAgentLineInsteadOfThread() {
        val reason = "session run failed: paseo agent crashed during setup"
        setContent(QueueUiState.Ready(state(
            failed = listOf(session("px1", "Paseo broke", section = "failed",
                label = "failed", finishedAt = "2026-12-11T09:00:00Z",
                failReason = reason, threadId = null,
                backend = "paseo", agentId = "ag-77",
                paseoUrl = "http://localhost:6767")),
        )))
        scrollTo("Failed")
        rule.onNodeWithTag("section-header-Failed").performClick()
        rule.waitForIdle()
        scrollTo("Details")
        rule.onNodeWithText("Details").performClick()
        rule.waitForIdle()
        // The paseo record identifies by agent id, labeled agent.
        assertTrue(exists("agent ag-77"))
        assertTrue(!exists("thread "))
    }

    @Test
    fun backendBadgeAndOpenInPaseoAction() {
        // Own setContent block (like systemBackFromDetailReturnsToList)
        // so the test can capture the host activity and read the
        // intent the Open in Paseo action starts.
        val actions = RecordingActions()
        recording = actions
        var host: Activity? = null
        rule.setContent {
            host = LocalContext.current as Activity
            QueueScreen(
                ui = QueueUiState.Ready(state(
                    running = listOf(
                        session("ps1", "Paseo work", section = "running",
                            backend = "paseo", agentId = "ag-1",
                            paseoUrl = "http://localhost:6767"),
                        session("t31", "T3 work", section = "running",
                            backend = "t3", threadId = "t-1"),
                    ))),
                quota = QuotaUiState(), errors = MutableSharedFlow(),
                actions = actions,
                models = listOf(
                    ModelOption("zai/glm-5.3-flash", "GLM-5.3-Flash", "pi")),
            )
        }
        rule.waitForIdle()
        scrollTo("Paseo work")
        assertTrue(exists("Paseo"))
        assertTrue(exists("Open in Paseo"))
        scrollTo("T3 work")
        assertTrue(exists("T3"))
        // A t3 record gets no open action: one button total.
        assertEquals(1, rule.onAllNodesWithText("Open in Paseo")
            .fetchSemanticsNodes().size)
        // Tapping it fires ACTION_VIEW on the record's paseo_url.
        // No queue action is recorded: the action is read-only.
        rule.onNodeWithText("Open in Paseo").performClick()
        rule.waitForIdle()
        val intent = Shadows.shadowOf(host).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent!!.action)
        assertEquals("http://localhost:6767", intent.data.toString())
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun t3BadgeShowsForAbsentBackendOnPiRecord() {
        // A pi record with no backend field (old cached payload)
        // still reads T3, per the server's absent-means-t3 default.
        setContent(QueueUiState.Ready(state(
            running = listOf(session("o1", "Old work", section = "running",
                threadId = "t-o1")),
        )))
        scrollTo("Old work")
        assertTrue(exists("T3"))
        assertTrue(!exists("Open in Paseo"))
    }

    @Test
    fun longPressFailedHeaderClearDialogCancelAndConfirm() {
        val actions = setContent(QueueUiState.Ready(state(
            running = listOf(session("r1", "Beta work", section = "running")),
            failed = listOf(
                session("x1", "Epsilon broke", section = "failed", label = "failed"),
                session("x2", "Zeta broke", section = "failed", label = "failed"),
            ),
        )))
        // Long-press on another header does nothing.
        scrollTo("Running")
        rule.onNodeWithTag("section-header-Running").performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(!exists("Clear failed sessions?"))
        assertTrue(actions.calls.isEmpty())
        // Long-press Failed: dialog says how many and what clearing does.
        scrollTo("Failed")
        rule.onNodeWithTag("section-header-Failed").performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(exists("Clear failed sessions?"))
        assertTrue(exists("Clear 2 failed sessions? Clearing settles their dev sessions and removes the records from the list."))
        // Cancel: nothing changes.
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(!exists("Clear failed sessions?"))
        assertTrue(actions.calls.isEmpty())
        // Confirm: every failed id is cleared, in list order.
        rule.onNodeWithTag("section-header-Failed").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Clear").performClick()
        rule.waitForIdle()
        assertEquals(listOf("clearFailed:[x1, x2]"), actions.calls)
    }

    @Test
    fun longPressFinishedHeaderClearDialogCancelAndConfirm() {
        val actions = setContent(QueueUiState.Ready(state(
            finished = listOf(
                session("f1", "Gamma done", section = "finished",
                    finishedAt = "2026-11-24T10:00:00Z"),
                session("f2", "Eta done", section = "finished",
                    finishedAt = "2026-11-24T10:05:00Z"),
            ),
        )))
        // A plain tap keeps the fold behavior: no dialog, section folds.
        scrollTo("Gamma done")
        rule.onNodeWithTag("section-header-Finished").performClick()
        rule.waitForIdle()
        assertTrue(!exists("Clear finished sessions?"))
        assertTrue(!exists("Gamma done"))
        assertTrue(actions.calls.isEmpty())
        // Long-press Finished: dialog says how many and what clearing does.
        rule.onNodeWithTag("section-header-Finished").performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(exists("Clear finished sessions?"))
        assertTrue(exists("Clear 2 finished sessions? Clearing settles their dev sessions and removes the records from the list."))
        // Cancel: nothing changes.
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(!exists("Clear finished sessions?"))
        assertTrue(actions.calls.isEmpty())
        // Confirm: every finished id is cleared, in list order.
        rule.onNodeWithTag("section-header-Finished").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Clear").performClick()
        rule.waitForIdle()
        assertEquals(listOf("clearFinished:[f1, f2]"), actions.calls)
    }

    @Test
    fun longPressReviewedHeaderClearDialogCancelAndConfirm() {
        val actions = setContent(QueueUiState.Ready(state(
            reviewed = listOf(
                session("v1", "Delta checked", section = "finished"),
                session("v2", "Theta checked", section = "finished"),
            ),
        )))
        // Reviewed starts collapsed: a plain tap expands it, no dialog.
        scrollTo("Reviewed")
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        assertTrue(!exists("Clear reviewed sessions?"))
        scrollTo("Delta checked")
        assertTrue(exists("Delta checked"))
        assertTrue(actions.calls.isEmpty())
        // Long-press Reviewed: dialog says how many and what clearing does.
        rule.onNodeWithTag("section-header-Reviewed").performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(exists("Clear reviewed sessions?"))
        assertTrue(exists("Clear 2 reviewed sessions? Clearing settles their dev sessions and removes the records from the list."))
        // Cancel: nothing changes.
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(!exists("Clear reviewed sessions?"))
        assertTrue(actions.calls.isEmpty())
        // Confirm: every reviewed id is cleared, in list order.
        rule.onNodeWithTag("section-header-Reviewed").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Clear").performClick()
        rule.waitForIdle()
        assertEquals(listOf("clearReviewed:[v1, v2]"), actions.calls)
    }

    @Test
    fun tokenBannerShownWhenPresent() {
        setContent(QueueUiState.Ready(
            state(tokenReset = "Tokens reset at Tue Nov 24, 9:00 AM CST")))
        // Pinned header: always composed, never needs scrolling.
        assertTrue(exists("Tokens reset at Tue Nov 24, 9:00 AM CST"))
        assertTrue(exists("GLM tokens: -"))
    }

    @Test
    fun tokenBannerHiddenWhenNull() {
        setContent(QueueUiState.Ready(state(tokenReset = null)))
        assertTrue(!exists("Tokens reset at"))
    }

    @Test
    fun quotaFigureRenders() {
        setContent(
            QueueUiState.Ready(state()),
            QuotaUiState(used = 35),
        )
        assertTrue(exists("GLM tokens: 35% used"))
    }

    @Test
    fun quotaResetRendersAtFullyUsed() {
        setContent(
            QueueUiState.Ready(state()),
            QuotaUiState(used = 100, resetText = "Tokens reset at Sun Nov 22, 2:14 PM CST"),
        )
        assertTrue(exists("GLM tokens: 100% used"))
        assertTrue(exists("Tokens reset at Sun Nov 22, 2:14 PM CST"))
    }

    @Test
    fun queuedButtonsPerParkedState() {
        val actions = setContent(QueueUiState.Ready(state(queued = listOf(
            session("a", "Plain one"),
            session("b", "Parked one", parked = true, external = true,
                label = "Parked"),
        ))))
        scrollTo("Parked one")
        assertTrue(exists("Resume"))
        assertTrue(exists("Start now"))
        assertTrue(exists("external"))
        assertTrue(exists("Parked"))
        assertTrue(!exists("Pause"))
        assertTrue(!exists("Paused"))

        scrollTo("Plain one")
        rule.onNodeWithText("Park").performClick()
        rule.waitForIdle()
        assertEquals(listOf("park:a"), actions.calls)
    }

    @Test
    fun moveAndCancelButtonsFire() {
        val actions = setContent(QueueUiState.Ready(state(queued = listOf(
            session("a", "One"),
            session("b", "Two"),
        ))))
        scrollTo("Two")
        val ups = rule.onAllNodesWithContentDescription("Move up")
        assertEquals(2, ups.fetchSemanticsNodes().size)
        ups[1].performClick() // card "Two"
        rule.waitForIdle()
        assertEquals(listOf("move:b:up"), actions.calls)

        val downs = rule.onAllNodesWithContentDescription("Move down")
        downs[0].performClick() // card "One"
        rule.waitForIdle()
        assertEquals(listOf("move:b:up", "move:a:down"), actions.calls)

        rule.onAllNodesWithText("Cancel")[0].performClick()
        rule.waitForIdle()
        assertEquals("cancel:a", actions.calls.last())
    }

    @Test
    fun modelDropdownAndStartFire() {
        val actions = setContent(QueueUiState.Ready(state(
            queued = listOf(session("a", "Dropdown one")),
            running = listOf(session("r", "Running muse", section = "running",
                model = "muse/muse-coding", modelLabel = "Muse")),
        )))
        scrollTo("Dropdown one")
        // Queued GLM card: badge + dropdown showing current model + Start now.
        assertTrue(exists("GLM-5.3-Flash"))
        rule.onNodeWithText("Model: GLM-5.3-Flash").performClick()
        rule.waitForIdle()
        // Dropdown lists exactly the models passed in (fetched
        // from api/models in production; no bundled list).
        assertTrue(exists("Muse"))
        assertTrue(exists("GLM-5.3"))
        assertTrue(exists("GLM-5.4"))
        assertTrue(exists("Claude Opus 5.5"))
        rule.onNodeWithText("GLM-5.4").performClick()
        rule.waitForIdle()
        assertEquals(listOf("model:a:zai/glm-5.4"), actions.calls)
        rule.onNodeWithText("Start now").performClick()
        rule.waitForIdle()
        assertEquals("start:a", actions.calls.last())
        // Running card shows its model as a label.
        scrollTo("Running muse")
        assertTrue(exists("Muse"))
    }

    @Test
    fun parkedCardShowsParkedResumeAndStartNow() {
        val actions = setContent(QueueUiState.Ready(state(queued = listOf(
            session("p", "Parked one", parked = true,
                label = "Parked"),
        ))))
        scrollTo("Parked one")
        assertTrue(exists("Parked"))
        assertTrue(exists("Start now"))
        rule.onNodeWithText("Resume").performClick()
        rule.waitForIdle()
        assertEquals(listOf("resume:p"), actions.calls)
    }

    @Test
    fun runningCardHasParkButton() {
        val actions = setContent(QueueUiState.Ready(state(running = listOf(
            session("r", "Running one", section = "running"),
        ))))
        scrollTo("Running one")
        rule.onNodeWithText("Park").performClick()
        rule.waitForIdle()
        assertEquals(listOf("park:r"), actions.calls)
    }

    @Test
    fun resumingParkedCardShowsNoResumeButton() {
        setContent(QueueUiState.Ready(state(queued = listOf(
            session("p", "Resuming one", resumeRequested = true,
                label = "Resuming"),
        ))))
        scrollTo("Resuming one")
        assertTrue(exists("Resuming"))
        assertTrue(!exists("Resume"))
    }

    @Test
    fun finishedCardHasNoParkButton() {
        // A finished session's work is done;
        // there is nothing to park. Mark reviewed stays.
        setContent(QueueUiState.Ready(state(finished = listOf(
            session("f", "Done one", section = "finished",
                finishedAt = "2026-11-24T10:00:00Z"),
        ))))
        scrollTo("Done one")
        assertTrue(exists("Mark reviewed"))
        assertTrue(!exists("Park"))
    }

    @Test
    fun finishedReviews() {
        val actions = setContent(QueueUiState.Ready(state(
            finished = listOf(session("f1", "Done thing", section = "finished")),
        )))
        scrollTo("Done thing")
        rule.onNodeWithText("Mark reviewed").performClick()
        rule.waitForIdle()
        assertEquals(listOf("review:f1"), actions.calls)
    }

    @Test
    fun reviewedFoldsUnfoldsAndUnreviews() {
        val actions = setContent(QueueUiState.Ready(state(
            reviewed = listOf(session("v1", "Checked thing", section = "finished")),
        )))
        // Starts collapsed: heading present, card not composed.
        scrollTo("Reviewed")
        assertTrue(exists("Reviewed"))
        assertTrue(!exists("Checked thing"))
        // Unfold from the heading: the card appears.
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        scrollTo("Checked thing")
        assertTrue(exists("Checked thing"))
        // Fold from the heading: card hides, heading + count stay.
        scrollTo("Reviewed")
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        assertTrue(exists("Reviewed"))
        assertTrue(!exists("Checked thing"))
        // Unfold again, then unreview.
        rule.onNodeWithTag("section-header-Reviewed").performClick()
        rule.waitForIdle()
        scrollTo("Unreview")
        assertTrue(exists("Checked thing"))
        rule.onNodeWithText("Unreview").performClick()
        rule.waitForIdle()
        assertEquals(listOf("unreview:v1"), actions.calls)
    }

    @Test
    fun daemonToggleAndRefresh() {
        val actions = setContent(QueueUiState.Ready(state(target = 3, enabled = true)))
        scrollTo("Disable")
        assertTrue(exists("enabled"))
        rule.onNodeWithText("Disable").performClick()
        rule.waitForIdle()
        assertEquals(listOf("enabled:false"), actions.calls)
        rule.onNodeWithText("Refresh").performClick()
        rule.waitForIdle()
        assertEquals(listOf("enabled:false", "refreshAll"), actions.calls)
    }

    @Test
    fun nativeTargetControlShowsCountAndSets() {
        val actions = setContent(QueueUiState.Ready(state(
            running = listOf(
                session("n1", "Native task", section = "running",
                    engine = "muse-native"),
                session("p1", "Pi task", section = "running"),
            ),
            nativeTarget = 10,
        )))
        scrollTo("Muse sessions: 1 / 10")
        assertTrue(exists("Muse sessions: 1 / 10"))
        assertTrue(exists(
            "Native target changes take effect on the daemon's next cycle."))
        rule.onNodeWithContentDescription("Native target input")
            .performTextReplacement("7")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Set native target").performClick()
        rule.waitForIdle()
        assertEquals(listOf("nativeTarget:7"), actions.calls)
    }

    @Test
    fun quotaErrorShowsRawWithoutBlankingQueue() {
        setContent(
            QueueUiState.Ready(state(queued = listOf(session("q1", "Alpha task")))),
            QuotaUiState(used = 12, error = "HTTP 502: bad gateway"),
        )
        // Cached figure stays on screen, raw error shown in the token area,
        // and the queue sections still render below.
        assertTrue(exists("GLM tokens: 12% used"))
        assertTrue(exists("HTTP 502: bad gateway"))
        scrollTo("Alpha task")
        assertTrue(exists("Queued"))
        assertTrue(exists("Alpha task"))
    }

    @Test
    fun quotaErrorOnlyStillShowsQueue() {
        setContent(
            QueueUiState.Ready(state()),
            QuotaUiState(error = "Failed to connect to api.z.ai"),
        )
        assertTrue(exists("GLM tokens: -"))
        assertTrue(exists("Failed to connect to api.z.ai"))
        scrollTo("Queue is empty.")
        assertTrue(exists("Queue is empty."))
    }

    @Test
    fun loadingStateRendersSpinnerOnly() {
        setContent(QueueUiState.Loading)
        assertTrue(!exists("Dev session queue"))
    }

    @Test
    fun failedStateShowsRawMessage() {
        setContent(QueueUiState.Failed("HTTP 401: Invalid API Key"))
        assertTrue(exists("HTTP 401: Invalid API Key"))
        assertTrue(exists("Retry"))
        rule.onNodeWithText("Retry").performClick()
        rule.waitForIdle()
        assertEquals(listOf("refreshAll"), recording!!.calls)
    }

    @Test
    fun nativeDetailShowsWorkerReviewAndRunLog() {
        val native = Session(
            id = "n1", title = "Native task", env = "host-a",
            state = "running", branch = "native/x",
            scopes = listOf("the queue daemon"), external = false,
            displaySection = "running", displayLabel = "working",
            finishedAt = null, reviewedAt = null,
            model = "muse/muse-coding", modelLabel = "Muse",
            engine = "muse-native", brief = "Build the thing",
            workerStatusSummary = "half done",
            workerStatusAt = "2026-12-02T10:00:00Z",
            statusLog = listOf(
                com.connor.devqueuemanager.data.StatusLogEntry(
                    summary = "started work",
                    at = "2026-12-02T09:00:00Z"),
                com.connor.devqueuemanager.data.StatusLogEntry(
                    summary = "half done",
                    at = "2026-12-02T10:00:00Z")),
            reviewRounds = 1,
            reviewLog = listOf(
                com.connor.devqueuemanager.data.ReviewLogEntry(
                    round = 1, at = "2026-12-02T11:00:00Z",
                    result = "defects", defects = listOf("bug A"),
                    note = "fix it")),
            runLog = listOf(
                com.connor.devqueuemanager.data.RunLogEntry(
                    at = "2026-12-02T10:30:00Z", command = "pytest -q",
                    rc = 0, outputTail = "78 passed")),
            needsInputQuestion = "Which host?",
            needsInputAt = "2026-12-02T12:30:00Z",
        )
        setContent(QueueUiState.Ready(state(running = listOf(native))))
        // No engine badge on a Muse card: the Muse model chip is
        // the only engine/model badge (exact-text check; the title
        // itself contains the word Native).
        scrollTo("Native task")
        assertTrue(exists("Muse"))
        assertTrue(rule.onAllNodesWithText("Native")
            .fetchSemanticsNodes().isEmpty())
        // No Full detail button anymore: tapping the description
        // block (here the meta line) opens the detail.
        assertTrue(!exists("Full detail"))
        scrollTo("host-a · native/x · the queue daemon")
            .performTouchInput { click(center) }
        rule.waitForIdle()
        rule.onNodeWithTag("session-detail").assertExists()
        // Detail order: the pending question leads (Needs input),
        // then the Latest Activity card, then the feed newest
        // first, then Brief, Review, and the run log. The brief is
        // collapsed until its toggle fires. Order is read off the
        // semantics tree, not bounds: below the fold a node reports
        // empty bounds under Robolectric, and the answer field
        // pushed the feed below the fold.
        assertTrue(exists("LATEST ACTIVITY"))
        assertTrue(exists("half done"))
        assertTrue(exists("started work"))
        val texts = mutableListOf<String>()
        fun collect(node: SemanticsNode) {
            if (SemanticsProperties.Text in node.config) {
                node.config[SemanticsProperties.Text]
                    .forEach { texts.add(it.text) }
            }
            node.children.forEach { collect(it) }
        }
        collect(rule.onNodeWithTag("session-detail")
            .fetchSemanticsNode())
        assertTrue(texts.indexOf("Which host?") <
            texts.indexOf("LATEST ACTIVITY"))
        assertTrue(texts.indexOf("half done") <
            texts.indexOf("started work"))
        assertTrue(texts.lastIndexOf("half done") <
            texts.indexOf("started work"))
        assertTrue(texts.indexOf("started work") <
            texts.indexOf("Rounds: 1"))
        assertTrue(texts.indexOf("Rounds: 1") <
            texts.indexOf("$ pytest -q"))
        assertTrue(!exists("Build the thing"))
        rule.onNodeWithTag("brief-toggle").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action?.invoke()
        rule.waitForIdle()
        assertTrue(exists("Build the thing"))
        assertTrue(exists("Which host?"))
        assertTrue(exists("Rounds: 1"))
        assertTrue(exists("• bug A"))
        assertTrue(exists("$ pytest -q"))
        assertTrue(exists("78 passed"))
        // Back returns to the list.
        rule.onNodeWithText("Back").performClick()
        rule.waitForIdle()
        scrollTo("Native task").assertExists()
    }

    @Test
    fun systemBackFromDetailReturnsToList() {
        // Own setContent block (not the helper) so the test can
        // capture the host activity and dispatch a real system back
        // press through its OnBackPressedDispatcher.
        val actions = RecordingActions()
        recording = actions
        var host: Activity? = null
        rule.setContent {
            host = LocalContext.current as Activity
            QueueScreen(
                ui = QueueUiState.Ready(state(
                    running = listOf(session("r1", "Beta work",
                        section = "running")))),
                quota = QuotaUiState(), errors = MutableSharedFlow(),
                actions = actions,
                models = listOf(
                    ModelOption("muse/muse-coding", "Muse", "")),
            )
        }
        rule.waitForIdle()
        // Open the detail by tapping the card's description
        // block (the meta line); there is no Full detail
        // button anymore.
        scrollTo("host-c · t3/x · apps")
            .performTouchInput { click(center) }
        rule.waitForIdle()
        rule.onNodeWithTag("session-detail").assertExists()
        // The system back press is handled by the screen: it closes
        // the detail back to the list instead of finishing the
        // activity (the reported bug: back from a session's detail
        // left the app entirely, landing on the home screen).
        val activity = host as ComponentActivity
        activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("session-detail")
            .fetchSemanticsNodes().isEmpty())
        assertTrue(!activity.isFinishing)
        assertTrue(!activity.isDestroyed)
        scrollTo("Beta work").assertExists()
    }

    @Test
    fun finishedCardDescriptionTapOpensDetail() {
        setContent(QueueUiState.Ready(state(
            finished = listOf(session("f1", "Done task", section = "finished",
                finishedAt = "2026-12-03T16:39:55Z")),
        )))
        scrollTo("Done task")
        // The card keeps its Mark reviewed action and has no Full
        // detail button; the description block is the tap target.
        assertTrue(exists("Mark reviewed"))
        assertTrue(!exists("Full detail"))
        // Tap the completed line, part of the description block.
        scrollTo("completed 2026-12-03T16:39:55Z")
            .performTouchInput { click(center) }
        rule.waitForIdle()
        rule.onNodeWithTag("session-detail").assertExists()
        rule.onNodeWithText("Back").performClick()
        rule.waitForIdle()
        scrollTo("Done task").assertExists()
    }

    @Test
    fun detailOpensFromOpenSessionId() {
        val native = session("n9", "Deep linked").copy(
            engine = "muse-native", brief = "From a notification")
        val actions = RecordingActions()
        recording = actions
        rule.setContent {
            QueueScreen(
                ui = QueueUiState.Ready(state(running = listOf(native))),
                quota = QuotaUiState(), errors = MutableSharedFlow(),
                actions = actions,
                openSessionId = "n9",
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("session-detail").assertExists()
        assertTrue(!exists("From a notification"))
        rule.onNodeWithTag("brief-toggle").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action?.invoke()
        rule.waitForIdle()
        assertTrue(exists("From a notification"))
    }

    @Test
    fun needsInputBadgeOnCard() {
        setContent(QueueUiState.Ready(state(
            running = listOf(session("r1", "Beta work", section = "running",
                needsInputQuestion = "Which host?")),
        )))
        scrollTo("Beta work")
        assertTrue(exists("Needs input"))
    }

    @Test
    fun detailAnswerFlow() {
        val actions = RecordingActions()
        val s = session("n1", "Native task", section = "running",
            needsInputQuestion = "Which host?",
            inputHistory = listOf(InputExchange(
                question = "First question?", at = "2026-12-02T11:00:00Z",
                answer = "first answer", answeredAt = "2026-12-02T11:05:00Z")))
        rule.setContent {
            DevQueueTheme {
                SessionDetail(s = s, actions = actions, onBack = {})
            }
        }
        rule.waitForIdle()
        // The pending question, the reply field, and the answered
        // history all render in the detail.
        assertTrue(exists("Which host?"))
        assertTrue(exists("Q: First question?"))
        assertTrue(exists("A: first answer"))
        rule.onNodeWithTag("answer-input").performTextInput("the first host")
        rule.waitForIdle()
        rule.onNodeWithTag("answer-send").performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer:n1:the first host"), actions.calls)
    }
}
