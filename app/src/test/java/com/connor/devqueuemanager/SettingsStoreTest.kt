package com.connor.devqueuemanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.devqueuemanager.data.AppSettings
import com.connor.devqueuemanager.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun defaultsAreEmptyQueueAndPublicQuotaUrl() {
        val s = SettingsStore(context).current()
        assertEquals("", s.queueBaseUrl)
        assertEquals("", s.queueApiKey)
        assertEquals("", s.zaiApiKey)
        assertEquals("https://api.z.ai/api/monitor/usage/quota/limit", s.zaiQuotaUrl)
        assertFalse(s.queueConfigured)
        assertFalse(s.quotaConfigured)
    }

    @Test
    fun saveRoundTripAndConfiguredFlags() {
        val store = SettingsStore(context)
        store.save(
            AppSettings(
                queueBaseUrl = "https://queue.example.com/",
                queueApiKey = " viewer-key ",
                zaiApiKey = "quota-key",
            )
        )
        val s = store.current()
        // Trailing slash trimmed, whitespace trimmed, quota URL default kept.
        assertEquals("https://queue.example.com", s.queueBaseUrl)
        assertEquals("viewer-key", s.queueApiKey)
        assertEquals("quota-key", s.zaiApiKey)
        assertEquals("https://api.z.ai/api/monitor/usage/quota/limit", s.zaiQuotaUrl)
        assertTrue(s.queueConfigured)
        assertTrue(s.quotaConfigured)
        // The flow publishes the saved value too.
        assertEquals(s, store.settings.value)
    }

    @Test
    fun emptyQuotaKeyFallsBackToDefaultQuotaUrl() {
        val store = SettingsStore(context)
        store.save(AppSettings(queueBaseUrl = "https://q.example.com", queueApiKey = "k"))
        assertEquals("https://api.z.ai/api/monitor/usage/quota/limit", store.current().zaiQuotaUrl)
    }

    @Test
    fun notifyToggleDefaultsOffAndRoundTrips() {
        val store = SettingsStore(context)
        assertFalse(store.notifyEnabled.value)
        store.setNotifyEnabled(true)
        assertTrue(store.notifyEnabled.value)
        // A fresh store instance (next launch) reads the persisted value.
        assertTrue(SettingsStore(context).notifyEnabled.value)
        store.setNotifyEnabled(false)
        assertFalse(SettingsStore(context).notifyEnabled.value)
    }

    @Test
    fun notifyToggleDoesNotTouchServerSettings() {
        val store = SettingsStore(context)
        store.save(AppSettings(queueBaseUrl = "https://q.example.com", queueApiKey = "k"))
        store.setNotifyEnabled(false)
        val s = store.current()
        assertEquals("https://q.example.com", s.queueBaseUrl)
        assertEquals("k", s.queueApiKey)
    }

    @Test
    fun blankUrlOrKeyIsNotConfigured() {
        val store = SettingsStore(context)
        store.save(AppSettings(queueBaseUrl = "", queueApiKey = "k"))
        assertFalse(store.current().queueConfigured)
        store.save(AppSettings(queueBaseUrl = "https://q.example.com", queueApiKey = ""))
        assertFalse(store.current().queueConfigured)
    }

    @Test
    fun valuesPersistAcrossStoreInstances() {
        SettingsStore(context).save(
            AppSettings(queueBaseUrl = "https://q.example.com", queueApiKey = "k")
        )
        // A new instance (a process restart, an app update) reads the
        // same persisted values: this is the update-survival guarantee.
        val s = SettingsStore(context).current()
        assertEquals("https://q.example.com", s.queueBaseUrl)
        assertEquals("k", s.queueApiKey)
    }
}
