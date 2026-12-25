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

/** One answered needs-input exchange: the worker's question and
 *  the user's answer, kept in the session detail history (newest
 *  last, the order the API returns them). */
data class InputExchange(
    val question: String = "",
    val at: String? = null,
    val answer: String = "",
    val answeredAt: String? = null,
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

/** One entry of a native session's status_log: one worker-status
 *  post, oldest first. The detail screen renders the feed newest
 *  first, with the last entry as the Latest activity card. */
data class StatusLogEntry(
    val summary: String = "",
    val at: String? = null,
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
    val statusLog: List<StatusLogEntry> = emptyList(),
    val reviewRounds: Int = 0,
    val reviewLog: List<ReviewLogEntry> = emptyList(),
    val runLog: List<RunLogEntry> = emptyList(),
    val needsInputQuestion: String? = null,
    val needsInputAt: String? = null,
    val inputHistory: List<InputExchange> = emptyList(),
    val escalatedAt: String? = null,
    // Backend (the backend field): "t3"
    // (default; absent means t3) or "paseo"; native records have
    // none. The agent/workspace ids and the paseo host-daemon
    // endpoint exist only on paseo records. All four stay null on
    // payloads written before the fields existed.
    val backend: String? = null,
    val agentId: String? = null,
    val workspaceId: String? = null,
    val paseoUrl: String? = null,
) {
    val engineLabel: String get() = engineLabelFor(engine)
    val isNative: Boolean get() = engine == ENGINE_NATIVE
    val backendLabel: String get() = backendLabelFor(engine, backend)
    val isPaseo: Boolean get() = backend == BACKEND_PASEO
}

const val ENGINE_PI = "pi"
const val ENGINE_NATIVE = "muse-native"
const val BACKEND_T3 = "t3"
const val BACKEND_PASEO = "paseo"

/** Badge text for a record's engine; a missing engine means Pi.
 *  A Muse (native) record gets no engine badge at all: the Muse
 *  model chip is the whole story (the user's rule, 2026-12-02), so
 *  this returns "" and badge rows skip it. */
fun engineLabelFor(engine: String?): String =
    if (engine == ENGINE_NATIVE) "" else "Pi"

/** Badge text for a record's backend, rendered next to the engine
 *  badge: "Paseo" or "T3" (an absent backend on a pi record is a
 *  pre-Phase-2 payload and counts as t3). A native (Muse) record
 *  has no backend, so this returns "" and badge rows skip it. */
fun backendLabelFor(engine: String?, backend: String?): String = when {
    engine == ENGINE_NATIVE -> ""
    backend == BACKEND_PASEO -> "Paseo"
    else -> "T3"
}

/** The id line for a failed record's details: paseo records
 *  identify by agent id (labeled agent, not thread); T3 and
 *  native records keep the thread id line as before. */
fun sessionIdLine(s: Session): String =
    if (s.isPaseo) "agent ${s.agentId ?: ""}" else "thread ${s.threadId ?: ""}"

// A record with no model field displays as the historical default.
// This is a display default only, not a model list: the picker
// options come from GET api/models (see ModelOption below).
const val GLM_MODEL = "zai/glm-5.3-flash"
const val GLM_LABEL = "GLM-5.3-Flash"
const val MUSE_MODEL = "muse/muse-coding"
const val MUSE_LABEL = "Muse"

/** Display label for a model id; missing is GLM, unknown shows itself. */
fun modelLabelFor(model: String?): String = when (model) {
    null, "", GLM_MODEL -> GLM_LABEL
    MUSE_MODEL -> MUSE_LABEL
    else -> model
}

/** The badge row for a session card, in render order. A native
 *  (Muse) record's badges carry no engine chip: the model chip is
 *  the whole story. Pi records keep their Pi badge ahead of the
 *  model chip. */
fun badgesFor(s: Session): List<String> = buildList {
    if (s.external) add("external")
    if (s.engineLabel.isNotEmpty()) add(s.engineLabel)
    if (s.backendLabel.isNotEmpty()) add(s.backendLabel)
    if (s.parked) add("Parked")
    if (s.displayLabel.isNotBlank() &&
        !(s.parked && s.displayLabel == "Parked")) add(s.displayLabel)
    // The model powering the session, on every card in every section.
    add(s.modelLabel)
    if (s.startRequested) add("start requested")
    if (s.exclusive) add("Exclusive")
    if (s.needsInputQuestion != null) add("Needs input")
}

/** "12 min ago" for an ISO-8601 timestamp, against [now]. Blank
 *  or unparseable input renders as "". */
fun relativeTime(iso: String?,
                 now: java.time.Instant = java.time.Instant.now()): String {
    if (iso.isNullOrBlank()) return ""
    val then = runCatching { java.time.Instant.parse(iso) }
        .getOrNull() ?: return ""
    val secs = java.time.Duration.between(then, now).seconds
        .coerceAtLeast(0)
    return when {
        secs < 60 -> "just now"
        secs < 3600 -> "${secs / 60} min ago"
        secs < 86400 -> "${secs / 3600} h ago"
        else -> "${secs / 86400} d ago"
    }
}

/** Local clock time ("8:12 PM") for an ISO-8601 timestamp. */
fun clockTime(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val then = runCatching { java.time.Instant.parse(iso) }
        .getOrNull() ?: return ""
    val fmt = java.time.format.DateTimeFormatter.ofPattern("h:mm a")
        .withZone(java.time.ZoneId.systemDefault())
    return fmt.format(then)
}

/** One entry of GET api/models: the server registry row.
 *  Provider is a T3 harness name and is JSON null for the native
 *  Muse model, which parses as "" here; it is never displayed. */
data class ModelOption(val model: String, val label: String, val provider: String) {
    companion object {
        fun parseList(json: String): List<ModelOption> {
            val arr = JSONObject(json).getJSONArray("models")
            return (0 until arr.length()).map { i ->
                val m = arr.getJSONObject(i)
                ModelOption(m.getString("model"), m.getString("label"),
                            // optString alone hands back the string
                            // "null" for a JSON null on some org.json
                            // builds; guard with isNull first.
                            if (m.isNull("provider")) ""
                            else m.optString("provider", ""))
            }
        }
    }
}

/** GET api/state, everything the web page renders. */
data class QueueState(
    val target: Int,
    val nativeTarget: Int,
    val enabled: Boolean,
    val queued: List<Session>,
    val running: List<Session>,
    val failed: List<Session> = emptyList(),
    val finished: List<Session>,
    val reviewed: List<Session>,
    val tokenReset: String?, // "Tokens reset at ...", null when nothing waits
    /** The queue config's default model (GET api/state's
     *  default_model): the model a session enqueued with no model
     *  gets. "" when an old cached state has none. */
    val defaultModel: String = "",
) {
    fun allSessions(): List<Session> =
        queued + running + failed + finished + reviewed

    /** Running sessions on the native (Muse) engine, for the
     *  "Muse sessions: n / target" line beside the native limit. */
    val runningNativeCount: Int get() = running.count { it.isNative }

    companion object {
        fun parse(json: String): QueueState {
            val o = JSONObject(json)
            return QueueState(
                target = o.getInt("target"),
                nativeTarget = o.optInt("native_target", 10),
                enabled = o.getBoolean("enabled"),
                queued = parseSessions(o.getJSONArray("queued")),
                running = parseSessions(o.getJSONArray("running")),
                failed = parseSessions(o.optJSONArray("failed")),
                finished = parseSessions(o.getJSONArray("finished")),
                reviewed = parseSessions(o.getJSONArray("reviewed")),
                tokenReset = o.optString("token_reset", "").takeIf { it.isNotEmpty() && it != "null" },
                defaultModel = o.optString("default_model", ""),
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
                    statusLog = parseStatusLog(s.optJSONArray("status_log")),
                    reviewRounds = s.optInt("review_rounds", 0),
                    reviewLog = parseReviewLog(s.optJSONArray("review_log")),
                    runLog = parseRunLog(s.optJSONArray("run_log")),
                    needsInputQuestion = needsInput?.let { optText(it, "question") },
                    needsInputAt = needsInput?.let { optText(it, "at") },
                    inputHistory = parseInputHistory(s.optJSONArray("input_history")),
                    escalatedAt = optText(s, "escalated_at"),
                    backend = optText(s, "backend"),
                    agentId = optText(s, "agent_id"),
                    workspaceId = optText(s, "workspace_id"),
                    paseoUrl = optText(s, "paseo_url"),
                )
            }
        }

        private fun parseInputHistory(arr: JSONArray?): List<InputExchange> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val e = arr.optJSONObject(i) ?: return@mapNotNull null
                InputExchange(
                    question = e.optString("question", ""),
                    at = optText(e, "at"),
                    answer = e.optString("answer", ""),
                    answeredAt = optText(e, "answered_at"),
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

        private fun parseStatusLog(arr: JSONArray?): List<StatusLogEntry> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val e = arr.optJSONObject(i) ?: return@mapNotNull null
                StatusLogEntry(
                    summary = e.optString("summary", ""),
                    at = optText(e, "at"),
                )
            }
        }

        private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i -> arr.opt(i)?.toString() }
        }
    }
}

/** The bulk clear endpoint's response: POST api/sessions/clear.
 *  The server picks the records from the display rules and closes
 *  them; records its close guard refuses come back skipped, counted
 *  per reason, with the reason strings verbatim (they are server
 *  text and stay server text). */
data class ClearResult(
    val section: String,
    val closed: Int,
    val skipped: Int,
    val skipReasons: Map<String, Int>,
) {
    /** The one-line outcome the snackbar shows and the diagnostics
     *  log records: counts, and any skipped reasons verbatim. */
    fun outcome(): String {
        val base = "closed $closed"
        if (skipped == 0) return base
        val reasons = skipReasons.entries.joinToString(", ") { (reason, n) -> "$reason ×$n" }
        return "$base, skipped $skipped ($reasons)"
    }

    companion object {
        fun parse(raw: String): ClearResult {
            val o = JSONObject(raw)
            val reasons = LinkedHashMap<String, Int>()
            o.optJSONObject("skip_reasons")?.let { r ->
                for (key in r.keys()) reasons[key] = r.optInt(key)
            }
            return ClearResult(
                section = o.optString("section"),
                closed = o.optInt("closed"),
                skipped = o.optInt("skipped"),
                skipReasons = reasons,
            )
        }
    }
}

/** The target input lives in the UI as text; parse + range check together.
 *  Returns null when the text is not a number in 0..10 (server range). */
fun parseTarget(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it in 0..10 }

/** The native target input: a positive count in 1..50 (server range).
 *  Returns null when the text is not a number in that range. */
fun parseNativeTarget(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it in 1..50 }
