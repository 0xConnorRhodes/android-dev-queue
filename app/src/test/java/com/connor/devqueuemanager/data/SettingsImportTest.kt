package com.connor.devqueuemanager.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The settings bundle: parse (format, app-id rejection, scalar
 * coercion), apply through the same store save the settings form
 * uses, and the field-to-service map the summary and the probes are
 * driven from.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SettingsImportTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context)

    private fun bundle(fields: String, appId: String = SettingsImport.APP_ID) = """
        {"appId": "$appId", "formatVersion": 1, "fields": {$fields}}
    """.trimIndent()

    @Test
    fun parseValidBundle() {
        val parsed = SettingsImport.parse(
            bundle(
                "\"Queue server URL\": \"https://queue.example.com\"," +
                    "\"Viewer key (x-api-key)\": \"key-1\""
            )
        )
        assertEquals(SettingsImport.APP_ID, parsed.appId)
        assertEquals(1, parsed.formatVersion)
        assertEquals("https://queue.example.com", parsed.fields["Queue server URL"])
        assertEquals("key-1", parsed.fields["Viewer key (x-api-key)"])
    }

    @Test
    fun wrongAppIsRejectedByName() {
        try {
            SettingsImport.parse(
                bundle("\"Queue server URL\": \"x\"", appId = "com.connor.notes")
            )
            fail("expected WrongAppException")
        } catch (e: WrongAppException) {
            assertEquals("com.connor.notes", e.bundleAppId)
            assertTrue(e.message!!.contains("com.connor.notes"))
        }
    }

    @Test
    fun malformedAndUnversionedFilesAreRefused() {
        for (text in listOf(
            "not json at all",
            "{\"fields\": {}}",
            "{\"appId\": \"${SettingsImport.APP_ID}\"}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 2, \"fields\": {}}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1, " +
                "\"fields\": {\"Z.ai API key\": {\"nested\": true}}}",
        )) {
            try {
                SettingsImport.parse(text)
                fail("expected InvalidBundleException for: $text")
            } catch (expected: InvalidBundleException) {
                // one of the six malformed shapes above
            } catch (wrong: WrongAppException) {
                fail("wrong-app rejection must not fire for: $text")
            }
        }
    }

    @Test
    fun applyWritesTheSameStoreTheSettingsFormSaves() {
        val parsed = SettingsImport.parse(
            bundle(
                "\"Queue server URL\": \"https://queue.example.com\"," +
                    "\"Viewer key (x-api-key)\": \"key-1\"," +
                    "\"Z.ai API key\": \"zai-key\"," +
                    "\"Quota endpoint URL\": \"https://quota.example.com\"," +
                    "\"futureField\": \"ignored\""
            )
        )
        val applied = SettingsImport.apply(parsed, store())
        assertEquals(
            listOf(
                "Queue server URL", "Viewer key (x-api-key)",
                "Z.ai API key", "Quota endpoint URL",
            ),
            applied,
        )
        val s = store().current()
        assertEquals("https://queue.example.com", s.queueBaseUrl)
        assertEquals("key-1", s.queueApiKey)
        assertEquals("zai-key", s.zaiApiKey)
        assertEquals("https://quota.example.com", s.zaiQuotaUrl)
        assertTrue(s.queueConfigured)
        assertTrue(s.quotaConfigured)
    }

    @Test
    fun partialBundleKeepsStoredValuesForFieldsItLacks() {
        store().save(
            AppSettings(
                queueBaseUrl = "https://queue.example.com",
                queueApiKey = "stored-key",
                zaiApiKey = "stored-zai",
            )
        )
        val parsed = SettingsImport.parse(bundle("\"Queue server URL\": \"https://other.example.com\""))
        val applied = SettingsImport.apply(parsed, store())
        assertEquals(listOf("Queue server URL"), applied)
        val s = store().current()
        assertEquals("https://other.example.com", s.queueBaseUrl)
        assertEquals("stored-key", s.queueApiKey)
        assertEquals("stored-zai", s.zaiApiKey)
    }

    @Test
    fun fieldSectionsCoverEveryKnownField() {
        assertEquals(
            setOf(
                "Queue server URL", "Viewer key (x-api-key)",
                "Z.ai API key", "Quota endpoint URL",
            ),
            SettingsImport.FIELD_SECTIONS.keys,
        )
        assertEquals(
            setOf("Queue", "Quota (Z.ai)"),
            SettingsImport.FIELD_SECTIONS.values.toSet(),
        )
    }
}
