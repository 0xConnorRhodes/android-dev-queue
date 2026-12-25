package com.connor.devqueuemanager

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.connor.devqueuemanager.data.AppSettings
import com.connor.devqueuemanager.data.ModelOption
import com.connor.devqueuemanager.data.QuotaUiState
import com.connor.devqueuemanager.data.QueueUiState
import com.connor.devqueuemanager.ui.QueueActions
import com.connor.devqueuemanager.ui.QueueScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsUiTest {
    @get:Rule
    val rule = createComposeRule()

    private var saved: AppSettings? = null
    private val calls = mutableListOf<String>()

    private inner class FakeActions : QueueActions {
        override fun refreshAll() { calls.add("refreshAll") }
        override fun refresh() { calls.add("refresh") }
        override fun setTarget(target: Int) {}
        override fun setNativeTarget(target: Int) {}
        override fun setEnabled(enabled: Boolean) {}
        override fun park(id: String) {}
        override fun resume(id: String) {}
        override fun cancel(id: String) {}
        override fun review(id: String) {}
        override fun unreview(id: String) {}
        override fun move(id: String, direction: String) {}
        override fun reorder(order: List<String>) {}
        override fun setModel(id: String, model: String) {}
        override fun setDefaultModel(model: String) {}
        override fun startNow(id: String) {}
        override fun answer(id: String, answer: String) {}
        override fun clearFailed(ids: List<String>) {}
        override fun clearFinished(ids: List<String>) {}
        override fun clearReviewed(ids: List<String>) {}
    }

    private fun setContent(
        settings: AppSettings,
        ui: QueueUiState = QueueUiState.Loading,
        onTestConnection: suspend (AppSettings) -> List<String> = { emptyList() },
    ) {
        calls.clear()
        saved = null
        rule.setContent {
            QueueScreen(
                ui = ui, quota = QuotaUiState(), errors = MutableSharedFlow(),
                actions = FakeActions(),
                models = listOf(ModelOption("glm-5.4", "GLM-5.4", "pi")),
                settings = settings,
                onSaveSettings = {
                    saved = it
                    calls.add("refreshAll")
                },
                onTestConnection = onTestConnection,
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun unconfiguredShowsSetupCardInsteadOfSpinner() {
        setContent(AppSettings(), QueueUiState.Loading)
        rule.onNodeWithText("No queue server configured").assertExists()
        rule.onNodeWithText("Open Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Queue server URL").assertExists()
    }

    @Test
    fun settingsScreenSavesValuesAndRefetches() {
        setContent(
            AppSettings(
                queueBaseUrl = "https://queue.example.com",
                queueApiKey = "key",
            )
        )
        // Open the settings form from the pinned bar's gear.
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        // The form carries the current values; edit both required fields.
        rule.onNodeWithTag("settings-queue-url")
            .performTextReplacement("https://q2.example.com")
        rule.onNodeWithTag("settings-queue-key").performTextReplacement("key-2")
        rule.onNodeWithTag("settings-zai-url").assertExists()
        rule.onNodeWithTag("settings-save").assertExists()
        rule.onNodeWithTag("settings-save").performClick()
        rule.waitForIdle()
        assertEquals(
            AppSettings(
                queueBaseUrl = "https://q2.example.com",
                queueApiKey = "key-2",
                zaiApiKey = "",
                zaiQuotaUrl = "https://api.z.ai/api/monitor/usage/quota/limit",
            ),
            saved,
        )
        // Saving closes the form and refetches with the new values.
        assertEquals(listOf("refreshAll"), calls)
    }

    @Test
    fun saveDisabledWithoutRequiredValues() {
        setContent(AppSettings(queueBaseUrl = "", queueApiKey = ""))
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings-save").assertIsNotEnabled()
    }

    @Test
    fun testConnectionDisabledWithoutRequiredValues() {
        setContent(AppSettings(queueBaseUrl = "", queueApiKey = ""))
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings-test").assertIsNotEnabled()
    }

    @Test
    fun testConnectionShowsRawResultLines() {
        var probed: AppSettings? = null
        setContent(
            AppSettings(queueBaseUrl = "https://queue.example.com", queueApiKey = "key"),
            onTestConnection = { s ->
                probed = s
                listOf("Queue: HTTP 401 nope", "Quota: OK (35% used)")
            },
        )
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings-test").performClick()
        rule.waitForIdle()
        // The probe carries the form's CURRENT values, not the saved ones.
        assertEquals("https://queue.example.com", probed?.queueBaseUrl)
        assertEquals("key", probed?.queueApiKey)
        // Raw result lines render verbatim.
        rule.onNodeWithText("Queue: HTTP 401 nope").assertExists()
        rule.onNodeWithText("Quota: OK (35% used)").assertExists()
    }

    @Test
    fun testConnectionProbeCarriesQuotaFields() {
        var probed: AppSettings? = null
        setContent(
            AppSettings(
                queueBaseUrl = "https://queue.example.com",
                queueApiKey = "key",
                zaiApiKey = "zk",
                zaiQuotaUrl = "https://quota.example.com/x",
            ),
            onTestConnection = { s ->
                probed = s
                listOf("Queue: OK (0 sessions)")
            },
        )
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings-test").performClick()
        rule.waitForIdle()
        assertEquals("zk", probed?.zaiApiKey)
        assertEquals("https://quota.example.com/x", probed?.zaiQuotaUrl)
        rule.onNodeWithText("Queue: OK (0 sessions)").assertExists()
    }
}
