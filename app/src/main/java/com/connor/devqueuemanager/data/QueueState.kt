package com.connor.devqueuemanager.data

import org.json.JSONArray
import org.json.JSONObject

/** One entry of a native session's review_log: one manager review
 *  round, as the daemon's apply_review_round writes it. */
data class ReviewLogEntry(
    val round: Int,
    val at: String? = null,
    val result: String = "",
    val defects: List<String> = emptyList(),
    val note: String? = null,
)

/** One entry of a native session's run_log: one command the host
 *  ran in the session worktree (ws-run), with its exit code and the
 *  tail of its combined output. */
data class RunLogEntry(
    val at: String? = null,
    val command: String = "",
    val rc: Int? = null,
    val outputTail: String = "",
)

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
    val exclusive: Boolean = false,
    val displaySection: String, // queued | running | failed | finished | hidden
    val displayLabel: String,
    val failReason: String? = null,
    val threadId: String? = null,
    val finishedAt: String?,
    val reviewedAt: String?,
    val model: String = GLM_MODEL,
    val modelLabel: String = GLM_LABEL,
    val startRequested: Boolean = false,
    // Native Muse sessions (engine "muse-native"); records written
    // before the engine field existed are Pi sessions, and every
    // native-only field below simply stays empty for them.
    val engine: String = ENGINE_PI,
    val brief: String = "",
    val workerStatusSummary: String? = null,
    val workerStatusAt: String? = null,
    val reviewRounds: Int = 0,
    val reviewLog: List<ReviewLogEntry> = emptyList(),
    val runLog: List<RunLogEntry> = emptyList(),
    val needsInputQuestion: String? = null,
    val needsInputAt: String? = null,
    val escalatedAt: String? = null,
) {
    val engineLabel: String get() = engineLabelFor(engine)
    val isNative: Boolean get() = engine == ENGINE_NATIVE
}

const val ENGINE_PI = "pi"
const val ENGINE_NATIVE = "muse-native"

/** Badge text for a record's engine; a missing engine means Pi. */
fun engineLabelFor(engine: String?): String =
    if (engine == ENGINE_NATIVE) "Native" else "Pi"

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
    fun allSessions(): List<Session> =
        queued + running + failed + finished + reviewed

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

        private fun optText(o: JSONObject, key: String): String? =
            o.optString(key, "").takeIf { it.isNotEmpty() && it != "null" }

        private fun parseSessions(arr: JSONArray?): List<Session> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                val workerStatus = s.optJSONObject("worker_status")
                val needsInput = s.optJSONObject("needs_input")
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
                    exclusive = s.optBoolean("exclusive", false),
                    displaySection = s.optString("display_section", ""),
                    displayLabel = s.optString("display_label", ""),
                    failReason = optText(s, "fail_reason"),
                    threadId = optText(s, "thread_id"),
                    finishedAt = optText(s, "finished_at"),
                    reviewedAt = optText(s, "reviewed_at"),
                    model = optText(s, "model") ?: GLM_MODEL,
                    modelLabel = optText(s, "model_label")
                        ?: modelLabelFor(s.optString("model", "")),
                    startRequested = s.optBoolean("start_requested", false),
                    engine = optText(s, "engine") ?: ENGINE_PI,
                    brief = s.optString("brief", ""),
                    workerStatusSummary = workerStatus?.let { optText(it, "summary") },
                    workerStatusAt = workerStatus?.let { optText(it, "updated_at") },
                    reviewRounds = s.optInt("review_rounds", 0),
                    reviewLog = parseReviewLog(s.optJSONArray("review_log")),
                    runLog = parseRunLog(s.optJSONArray("run_log")),
                    needsInputQuestion = needsInput?.let { optText(it, "question") },
                    needsInputAt = needsInput?.let { optText(it, "at") },
                    escalatedAt = optText(s, "escalated_at"),
                )
            }
        }

        private fun parseReviewLog(arr: JSONArray?): List<ReviewLogEntry> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val e = arr.optJSONObject(i) ?: return@mapNotNull null
                ReviewLogEntry(
                    round = e.optInt("round", 0),
                    at = optText(e, "at"),
                    result = e.optString("result", ""),
                    defects = jsonArrayToStrings(e.optJSONArray("defects")),
                    note = optText(e, "note"),
                )
            }
        }

        private fun parseRunLog(arr: JSONArray?): List<RunLogEntry> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val e = arr.optJSONObject(i) ?: return@mapNotNull null
                RunLogEntry(
                    at = optText(e, "at"),
                    command = e.optString("command", ""),
                    rc = if (e.has("rc") && !e.isNull("rc")) e.optInt("rc") else null,
                    outputTail = e.optString("output_tail", ""),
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
