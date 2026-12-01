package com.connor.devqueuemanager.data

import org.json.JSONArray
import org.json.JSONObject

/** One session as the web app's the server's clean() shapes it. Only the
 *  fields the UI renders are kept; the cache stores the raw response
 *  so nothing is lost across a re-parse. */
data class Session(
    val id: String,
    val title: String,
    val env: String,
    val state: String,
    val parked: Boolean = false,
    val resumeRequested: Boolean = false,
    val branch: String,
    val scopes: List<String>,
    val external: Boolean,
    val displaySection: String, // queued | running | failed | finished | hidden
    val displayLabel: String,
    val failReason: String? = null,
    val threadId: String? = null,
    val finishedAt: String?,
    val reviewedAt: String?,
    val model: String = GLM_MODEL,
    val modelLabel: String = GLM_LABEL,
    val startRequested: Boolean = false,
)

// A record with no model field displays as the historical default.
// This is a display default only, not a model list: the picker
// options come from GET api/models (see ModelOption below).
const val GLM_MODEL = "zai/glm-5.3-flash"
const val GLM_LABEL = "GLM-5.3-Flash"

/** Display label for a model id; missing is GLM, unknown shows itself. */
fun modelLabelFor(model: String?): String = when (model) {
    null, "", GLM_MODEL -> GLM_LABEL
    else -> model
}

/** One entry of GET api/models: the server registry row. */
data class ModelOption(val model: String, val label: String, val provider: String) {
    companion object {
        fun parseList(json: String): List<ModelOption> {
            val arr = JSONObject(json).getJSONArray("models")
            return (0 until arr.length()).map { i ->
                val m = arr.getJSONObject(i)
                ModelOption(m.getString("model"), m.getString("label"),
                            m.getString("provider"))
            }
        }
    }
}

/** GET api/state, everything the web page renders. */
data class QueueState(
    val target: Int,
    val enabled: Boolean,
    val queued: List<Session>,
    val running: List<Session>,
    val failed: List<Session> = emptyList(),
    val finished: List<Session>,
    val reviewed: List<Session>,
    val tokenReset: String?, // "Tokens reset at ...", null when nothing waits
) {
    companion object {
        fun parse(json: String): QueueState {
            val o = JSONObject(json)
            return QueueState(
                target = o.getInt("target"),
                enabled = o.getBoolean("enabled"),
                queued = parseSessions(o.getJSONArray("queued")),
                running = parseSessions(o.getJSONArray("running")),
                failed = parseSessions(o.optJSONArray("failed")),
                finished = parseSessions(o.getJSONArray("finished")),
                reviewed = parseSessions(o.getJSONArray("reviewed")),
                tokenReset = o.optString("token_reset", "").takeIf { it.isNotEmpty() && it != "null" },
            )
        }

        private fun parseSessions(arr: JSONArray?): List<Session> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                Session(
                    id = s.optString("id", ""),
                    title = s.optString("title", ""),
                    env = s.optString("env", ""),
                    state = s.optString("state", ""),
                    parked = s.optBoolean("parked", false),
                    resumeRequested = s.optBoolean("resume_requested", false),
                    branch = s.optString("branch", ""),
                    scopes = jsonArrayToStrings(s.optJSONArray("scopes")),
                    external = s.optBoolean("external", false),
                    displaySection = s.optString("display_section", ""),
                    displayLabel = s.optString("display_label", ""),
                    failReason = s.optString("fail_reason", "").takeIf { it.isNotEmpty() && it != "null" },
                    threadId = s.optString("thread_id", "").takeIf { it.isNotEmpty() && it != "null" },
                    finishedAt = s.optString("finished_at", "").takeIf { it.isNotEmpty() && it != "null" },
                    reviewedAt = s.optString("reviewed_at", "").takeIf { it.isNotEmpty() && it != "null" },
                    model = s.optString("model", "").takeIf { it.isNotEmpty() && it != "null" } ?: GLM_MODEL,
                    modelLabel = s.optString("model_label", "").takeIf { it.isNotEmpty() && it != "null" }
                        ?: modelLabelFor(s.optString("model", "")),
                    startRequested = s.optBoolean("start_requested", false),
                )
            }
        }

        private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i -> arr.opt(i)?.toString() }
        }
    }
}

/** Bulk-clear the Failed group: close every id in order, continue
 *  past individual failures, and report each failure's raw text
 *  through [onError]. Returns the ids that closed successfully. */
fun clearFailedSessions(
    ids: List<String>,
    close: (String) -> Unit,
    onError: (String) -> Unit,
): List<String> {
    val closed = mutableListOf<String>()
    for (id in ids) {
        try {
            close(id)
            closed.add(id)
        } catch (e: Exception) {
            onError(e.message ?: e.toString())
        }
    }
    return closed
}

/** The target input lives in the UI as text; parse + range check together.
 *  Returns null when the text is not a number in 0..10 (server range). */
fun parseTarget(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it in 0..10 }
