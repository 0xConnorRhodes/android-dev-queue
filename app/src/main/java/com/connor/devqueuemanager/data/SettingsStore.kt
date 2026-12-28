package com.connor.devqueuemanager.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The user-entered server settings. Nothing is baked into the build:
 *  a fresh install asks for these on first launch, and they persist in
 *  app-private SharedPreferences across app updates.
 *
 *  The queue base URL and viewer key gate the whole queue UI (the app
 *  shows a setup card until both are set). The Z.ai quota key gates the
 *  GLM token gauge only; the quota endpoint has the public API's URL as
 *  its default and rarely needs changing. */
data class AppSettings(
    val queueBaseUrl: String = "",
    val queueApiKey: String = "",
    val zaiApiKey: String = "",
    val zaiQuotaUrl: String = "https://api.z.ai/api/monitor/usage/quota/limit",
) {
    /** The queue screen needs a server to talk to and the key to talk
     *  to it with. */
    val queueConfigured: Boolean
        get() = queueBaseUrl.isNotBlank() && queueApiKey.isNotBlank()

    /** The quota gauge is optional: no key, no gauge fetch. */
    val quotaConfigured: Boolean
        get() = zaiApiKey.isNotBlank()
}

/** Reads and writes [AppSettings] in a SharedPreferences file. Trailing
 *  slashes on the queue base URL are trimmed so path joins in
 *  [QueueApi] stay well-formed regardless of what was pasted. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(current())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /** Session-event notifications on/off. Lives OUTSIDE [AppSettings]
     *  on purpose: it is a behavior switch, not a server value, so a
     *  settings bundle import and the form's Save never touch it.
     *  Default OFF: no notification and no UnifiedPush registration
     *  until the toggle is switched on in Settings. */
    private val _notifyEnabled = MutableStateFlow(
        prefs.getBoolean(K_NOTIFY_ENABLED, false))
    val notifyEnabled: StateFlow<Boolean> = _notifyEnabled.asStateFlow()

    /** Persist the toggle. The registration legs that make it true
     *  (endpoint unregister/re-register) live in PushRegistrar, the
     *  one seam every push path already goes through. */
    fun setNotifyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(K_NOTIFY_ENABLED, enabled).apply()
        _notifyEnabled.value = enabled
    }

    fun current(): AppSettings = AppSettings(
        queueBaseUrl = prefs.getString(K_QUEUE_URL, "").orEmpty().trim().trimEnd('/'),
        queueApiKey = prefs.getString(K_QUEUE_KEY, "").orEmpty().trim(),
        zaiApiKey = prefs.getString(K_ZAI_KEY, "").orEmpty().trim(),
        zaiQuotaUrl = prefs.getString(K_ZAI_URL, "").orEmpty().trim()
            .ifEmpty { AppSettings().zaiQuotaUrl },
    )

    fun save(s: AppSettings) {
        prefs.edit()
            .putString(K_QUEUE_URL, s.queueBaseUrl.trim().trimEnd('/'))
            .putString(K_QUEUE_KEY, s.queueApiKey.trim())
            .putString(K_ZAI_KEY, s.zaiApiKey.trim())
            .putString(K_ZAI_URL, s.zaiQuotaUrl.trim())
            .apply()
        _settings.value = current()
    }

    private companion object {
        const val PREFS = "settings"
        const val K_QUEUE_URL = "queue_base_url"
        const val K_QUEUE_KEY = "queue_api_key"
        const val K_ZAI_KEY = "zai_api_key"
        const val K_ZAI_URL = "zai_quota_url"
        const val K_NOTIFY_ENABLED = "notify_enabled"
    }
}
