package com.connor.devqueuemanager.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** GLM/Z.ai coding-plan quota monitor. Undocumented endpoint, so use is
 *  sparse by design: exactly one call per refresh trigger (cold launch,
 *  foregrounding, manual Refresh), never a polling timer. Key and
 *  endpoint URL come from the user-entered settings (SettingsStore).
 *
 *  Auth is the RAW API key in the Authorization header, NOT "Bearer <key>"
 *  , that is the placement the endpoint expects. Redirects are
 *  disabled: an HTML login redirect must surface as an error, not be
 *  silently followed with the key attached. */
class QuotaApi(
    private val key: String,
    private val url: String,
    private val callTimeoutSeconds: Long = 15,
    /** PEM bytes of extra trusted roots (the bundled Let's Encrypt
     *  roots old Android stores lack); empty = system store alone. */
    private val extraCaPems: List<ByteArray> = emptyList(),
) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
        .let { AppTrust.install(it, extraCaPems) }
        .build()

    /** Returns the raw response body; throws [ApiException] with the raw
     *  text on non-2xx, or the underlying exception message on network
     *  failure. */
    fun getQuota(): String {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", key)
            .get()
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, text)
                return text
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw e
        }
    }
}
