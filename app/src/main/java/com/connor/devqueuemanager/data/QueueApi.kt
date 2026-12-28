package com.connor.devqueuemanager.data

import android.net.Uri
import android.util.Log
import com.connor.devqueuemanager.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The server's own error text surfaced raw, {"error": ...} when the body
 *  carries it, the raw body when it does not, the status alone when the
 *  body is empty. No friendly rewording anywhere (the user's apps show raw
 *  system errors). */
class ApiException(val code: Int, val body: String) : Exception(rawText(code, body)) {
    companion object {
        fun rawText(code: Int, body: String): String {
            val serverError = try { JSONObject(body).optString("error", "") } catch (_: Exception) { "" }
            return when {
                serverError.isNotEmpty() -> "HTTP $code: $serverError"
                body.isNotBlank() -> "HTTP $code: ${body.take(300)}"
                else -> "HTTP $code"
            }
        }
    }
}

/** Client of the dev session queue Flask API (the exact routes the web
 *  page calls). Never talks to the database directly and never launches or
 *  stops sessions, the daemon is the only actor that does. The base URL
 *  and viewer key come from the user-entered settings (SettingsStore);
 *  the URL must end with '/'. */
class QueueApi(
    private val key: String,
    private val baseUrl: String,
    private val callTimeoutSeconds: Long = 15,
    /** PEM bytes of extra trusted roots (the bundled Let's Encrypt
     *  roots old Android stores lack); empty = system store alone. */
    private val extraCaPems: List<ByteArray> = emptyList(),
) {
    // callTimeout bounds the WHOLE call, including DNS resolution and
    // the TLS handshake. The per-phase timeouts alone do not bound a
    // stalled handshake, so a bad network could hold a call (and the
    // refresh mutex behind it) for minutes.
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
        .let { AppTrust.install(it, extraCaPems) }
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun getState(): QueueState = QueueState.parse(call("api/state"))

    fun setConfig(target: Int? = null, nativeTarget: Int? = null,
                  enabled: Boolean? = null, defaultModel: String? = null) {
        val body = JSONObject()
        if (target != null) body.put("target", target)
        if (nativeTarget != null) body.put("native_target", nativeTarget)
        if (enabled != null) body.put("enabled", enabled)
        if (defaultModel != null) body.put("default_model", defaultModel)
        call("api/config", body)
    }

    fun sessionAction(id: String, action: String) {
        // park | resume | cancel | review | unreview | close
        call("api/sessions/${Uri.encode(id)}/$action", JSONObject())
    }

    /** POST api/sessions/clear {section}: one call closes every record
     *  the display rules show in the section ("failed" | "finished" |
     *  "reviewed"). The server selects the records itself from the same
     *  display rules /api/state uses — the client sends no id list —
     *  and returns the counts raw: records the close guard refuses are
     *  skipped and counted with reasons. Throws [ApiException] on any
     *  non-2xx with the server's own text. */
    fun clearSection(section: String): ClearResult {
        val body = JSONObject().put("section", section)
        return ClearResult.parse(call("api/sessions/clear", body))
    }

    /** POST api/sessions/<id>/answer {answer}: records the user's
     *  answer to the session's pending needs-input question. The
     *  server moves the pair into the record's input_history and
     *  clears the pending question. */
    fun answer(id: String, answer: String) {
        val body = JSONObject().put("answer", answer)
        call("api/sessions/${Uri.encode(id)}/answer", body)
    }

    /**
     * Register this device's UnifiedPush endpoint for session-event
     * pushes. The server upserts by device id, so re-shipping the
     * same endpoint on every app open is a no-op there.
     */
    fun registerPush(deviceId: String, endpoint: String) {
        val body = JSONObject()
            .put("device_id", deviceId)
            .put("endpoint", endpoint)
        call("api/push/register", body)
    }

    /** Drop this device's push endpoint (UnifiedPush unregistered). */
    fun unregisterPush(deviceId: String) {
        val body = JSONObject().put("device_id", deviceId)
        call("api/push/unregister", body)
    }

    fun setModel(id: String, model: String) {
        // Model only: the server derives the provider from it and
        // rejects any payload that carries a provider field.
        val body = JSONObject().put("model", model)
        call("api/sessions/${Uri.encode(id)}/model", body)
    }

    /** GET api/models: the single registry. Throws on failure; the
     *  caller shows the raw error and there is no bundled fallback. */
    fun getModels(): List<ModelOption> = ModelOption.parseList(call("api/models"))

    fun move(id: String, direction: String) {
        val body = JSONObject().put("direction", direction)
        call("api/sessions/${Uri.encode(id)}/move", body)
    }

    fun reorder(order: List<String>) {
        val body = JSONObject().put("order", JSONArrayWrapper(order))
        call("api/reorder", body)
    }

    private fun JSONArrayWrapper(values: List<String>) =
        org.json.JSONArray().apply { values.forEach { put(it) } }

    /** One request. Returns the response body; throws [ApiException] on any
     *  non-2xx with the raw text, or the underlying exception message on
     *  network failure. */
    private fun call(path: String, body: JSONObject? = null): String {
        val url = baseUrl + path
        val req = Request.Builder()
            .url(url)
            .header("x-api-key", key)
            .apply {
                if (body != null) post(body.toString().toRequestBody(jsonType)) else get()
            }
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
            // Network-layer failure: the exception message is the raw system
            // error (e.g. "Failed to connect to queue.example.com ...").
            Log.w("QueueApi", "call $path failed", e)
            throw e
        }
    }
}
