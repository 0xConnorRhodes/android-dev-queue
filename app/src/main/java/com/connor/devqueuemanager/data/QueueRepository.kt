package com.connor.devqueuemanager.data

import android.content.Context
import com.connor.devqueuemanager.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

sealed interface QueueUiState {
    /** Cold start with no cache yet, render a loading state, not a blank screen. */
    data object Loading : QueueUiState

    /** The last known state: cached on launch, fresh once a fetch lands.
     *  A failed refresh keeps the cached content (the error goes to the
     *  snackbar raw). */
    data class Ready(val state: QueueState) : QueueUiState

    /** Refresh failed and there is no cache to show. */
    data class Failed(val message: String) : QueueUiState
}

/** GLM token display state: cached/fresh figure, optional reset time when
 *  the window is fully used, and a raw error that is shown in the token
 *  area ONLY (a quota failure never blanks or blocks the queue UI). */
data class QuotaUiState(
    val used: Int? = null,         // percent USED; null = no figure yet
    val resetText: String? = null, // only when used >= 100
    val error: String? = null,     // raw error text
)

/** Owns the queue state: cache-first rendering, refresh on foreground /
 *  manual / after every action, and the write actions themselves.
 *
 *  The web page reloads state after every action (even a failed one);
 *  this does the same. The last successful GET api/state response is
 *  persisted to a private file so the next launch renders the full UI
 *  from cache before the network answers.
 *
 *  The GLM quota rides the same triggers as the queue state (cold launch
 *  + foregrounding + manual Refresh), one call per trigger, never a
 *  timer, and its cache/failure handling is independent of the queue's.
 *
 *  The server URL, viewer key, and quota key come from [SettingsStore]
 *  (user-entered, app-private); the API clients are built per fetch
 *  from the current settings, so a settings save takes effect on the
 *  next trigger with no restart. */
class QueueRepository(
    context: Context,
    private val settingsStore: SettingsStore,
    private val callTimeoutSeconds: Long = 15,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val quotaMutex = Mutex()
    private val cacheDir = File(context.filesDir, "cache")
    private val cacheFile = File(cacheDir, "state.json")
    private val quotaCacheFile = File(cacheDir, "quota.json")

    /** The bundled Let's Encrypt roots the API 24 (Android 7) trust
     *  store predates, read once (AppTrust adds them beside the
     *  system store; see data/AppTrust.kt). */
    private val bundledCaPems = listOf(R.raw.isrg_root_x2, R.raw.isrg_root_ye)
        .map { res -> appContext.resources.openRawResource(res).use { it.readBytes() } }

    /** The API client for the current settings. The queue URL is stored
     *  without its trailing slash; the API paths are relative, so the
     *  slash goes back on here. */
    fun queueApi(): QueueApi {
        val s = settingsStore.current()
        return QueueApi(key = s.queueApiKey, baseUrl = s.queueBaseUrl + "/",
                        callTimeoutSeconds = callTimeoutSeconds,
                        extraCaPems = bundledCaPems)
    }

    private fun quotaApi(): QuotaApi {
        val s = settingsStore.current()
        return QuotaApi(key = s.zaiApiKey, url = s.zaiQuotaUrl,
                        callTimeoutSeconds = callTimeoutSeconds,
                        extraCaPems = bundledCaPems)
    }

    private fun queueConfigured(): Boolean = settingsStore.current().queueConfigured

    private fun quotaConfigured(): Boolean = settingsStore.current().quotaConfigured

    /** Persist new settings and refetch everything the new values gate. */
    fun saveSettings(s: AppSettings) {
        settingsStore.save(s)
        refreshAll()
    }

    // Cache loads run on the IO scope, never synchronously in the
    // constructor (cold-start gardening): the UI starts
    // at Loading / no quota figure and the cached values land a moment
    // later, still ahead of any network answer. The guards keep a faster
    // refresh from being overwritten by the cache landing after it.
    private val _ui = MutableStateFlow<QueueUiState>(QueueUiState.Loading)
    val ui: StateFlow<QueueUiState> = _ui.asStateFlow()

    private val _quota = MutableStateFlow(QuotaUiState())
    val quota: StateFlow<QuotaUiState> = _quota.asStateFlow()

    /** Model picker options, fetched from GET api/models. Empty
     *  until a fetch lands; a failed fetch emits the raw error and
     *  leaves it empty (no bundled fallback list). */
    private val _models = MutableStateFlow<List<ModelOption>>(emptyList())
    val models: StateFlow<List<ModelOption>> = _models.asStateFlow()

    /** A session id whose detail the screen should open.
     *  The screen consumes and clears it. */
    private val _pendingDetail = MutableStateFlow<String?>(null)
    val pendingDetail: StateFlow<String?> = _pendingDetail.asStateFlow()

    fun openSession(id: String) { _pendingDetail.value = id }
    fun clearPendingDetail() { _pendingDetail.value = null }

    /** Raw error messages (API codes + server text, network exceptions) -
     *  the snackbar text. Not sanitized anywhere. */
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    /** Non-error outcomes (the bulk clear's closed/skipped counts) -
     *  the same snackbar, distinct from [errors] so the screen stays
     *  free to style them apart later. */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        scope.launch {
            val cached = initialState()
            if (_ui.value is QueueUiState.Loading) _ui.value = cached
            val cachedQuota = initialQuota()
            if (_quota.value == QuotaUiState()) _quota.value = cachedQuota
        }
    }

    private fun initialState(): QueueUiState = try {
        QueueUiState.Ready(QueueState.parse(cacheFile.readText()))
    } catch (_: Exception) {
        QueueUiState.Loading
    }

    /** Cached quota figure survives launches exactly like the queue cache. */
    private fun initialQuota(): QuotaUiState = try {
        cachedQuotaState()
    } catch (_: Exception) {
        QuotaUiState()
    }

    private fun cachedQuotaState(): QuotaUiState {
        val q = GlmQuotaParser.parse(quotaCacheFile.readText())
        return quotaUi(q)
    }

    private fun quotaUi(q: GlmQuota): QuotaUiState = QuotaUiState(
        used = q.usedPercent,
        resetText = q.nextResetEpochMs
            ?.takeIf { q.usedPercent >= 100 }
            ?.let(GlmQuotaParser::formatReset),
    )

    /** GET api/state + the GLM quota, the two fetches run independently
     *  so a quota failure can never block or blank the queue UI. */
    fun refreshAll() {
        refresh()
        fetchQuota()
        fetchModels()
    }

    fun fetchModels() {
        if (!queueConfigured()) return
        scope.launch {
            try {
                _models.value = queueApi().getModels()
            } catch (e: Exception) {
                _errors.tryEmit(e.message ?: e.toString())
            }
        }
    }

    /** GET api/state, persist + publish on success; on failure publish the
     *  raw error and keep whatever content was on screen. A no-op until
     *  the settings carry a server URL and key (the setup card shows
     *  instead, and no request is sent). */
    fun refresh() {
        if (!queueConfigured()) return
        scope.launch {
            refreshMutex.withLock {
                try {
                    val state = queueApi().getState()
                    persist(state)
                    _ui.value = QueueUiState.Ready(state)
                } catch (e: Exception) {
                    val raw = e.message ?: e.toString()
                    _errors.tryEmit(raw)
                    if (_ui.value !is QueueUiState.Ready) {
                        _ui.value = QueueUiState.Failed(raw)
                    }
                }
            }
        }
    }

    /** Probe the settings form's CURRENT values (Test connection
     *  button): one GET per configured service, raw result lines, no
     *  state changes (nothing persisted, no refresh triggered, the
     *  error flows never fire). Queue is probed whenever the form
     *  carries a URL and key; quota only when a quota key is entered.
     *  Failures surface the server's own text, never reworded. */
    suspend fun testConnection(s: AppSettings): List<String> {
        // The probes are blocking network calls. They run through
        // probeConnectionLines, which moves them to Dispatchers.IO
        // and bounds each one, so calling this from the main thread
        // (the settings screen does) can never freeze the UI.
        val lines = mutableListOf<String>()
        var queueProbe: (() -> String)? = null
        if (s.queueBaseUrl.isBlank() || s.queueApiKey.isBlank()) {
            lines.add("Queue: enter the server URL and viewer key first")
        } else {
            queueProbe = {
                val api = QueueApi(
                    key = s.queueApiKey,
                    baseUrl = s.queueBaseUrl.trim().trimEnd('/') + "/",
                    callTimeoutSeconds = callTimeoutSeconds,
                    extraCaPems = bundledCaPems,
                )
                val st = api.getState()
                val n = st.queued.size + st.running.size +
                    st.failed.size + st.finished.size
                val noun = if (n == 1) "1 session" else "$n sessions"
                "Queue: OK ($noun)"
            }
        }
        var quotaProbe: (() -> String)? = null
        if (s.zaiApiKey.isNotBlank()) {
            quotaProbe = {
                val raw = QuotaApi(key = s.zaiApiKey, url = s.zaiQuotaUrl,
                                   callTimeoutSeconds = callTimeoutSeconds,
                                   extraCaPems = bundledCaPems)
                    .getQuota()
                "Quota: OK (${GlmQuotaParser.parse(raw).usedPercent}% used)"
            }
        }
        lines.addAll(
            probeConnectionLines(
                timeoutMs = (callTimeoutSeconds + 5) * 1000,
                queueProbe = queueProbe,
                quotaProbe = quotaProbe,
            )
        )
        return lines
    }

    /** One GET of the quota endpoint per trigger. On failure: raw error in
     *  the token area, last cached figure kept, queue untouched. A no-op
     *  until a quota key is set (the gauge hides). */
    fun fetchQuota() {
        if (!quotaConfigured()) return
        scope.launch {
            quotaMutex.withLock {
                val cached = _quota.value
                try {
                    val raw = quotaApi().getQuota()
                    val q = GlmQuotaParser.parse(raw)
                    persistQuota(raw)
                    _quota.value = quotaUi(q)
                } catch (e: Exception) {
                    _quota.value = cached.copy(error = e.message ?: e.toString())
                }
            }
        }
    }

    private fun persistQuota(raw: String) {
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "quota.json.tmp")
        tmp.writeText(raw)
        if (!tmp.renameTo(quotaCacheFile)) {
            quotaCacheFile.writeText(raw)
            tmp.delete()
        }
    }

    private fun persist(state: QueueState) {
        // The cache holds the raw parsed-source JSON semantics via re-parse:
        // we persist the exact state fields so a cached render matches the
        // full UI (all sections + target + enabled + token_reset).
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "state.json.tmp")
        tmp.writeText(stateToJson(state))
        if (!tmp.renameTo(cacheFile)) {
            cacheFile.writeText(stateToJson(state))
            tmp.delete()
        }
    }

    private fun stateToJson(s: QueueState): String = buildString {
        append("{\"target\":").append(s.target)
        append(",\"native_target\":").append(s.nativeTarget)
        append(",\"enabled\":").append(s.enabled)
        append(",\"default_model\":").append(JSONObject.quote(s.defaultModel))
        append(",\"token_reset\":").append(s.tokenReset?.let { JSONObject.quote(it) } ?: "null")
        append(",\"queued\":").append(sessionsToJson(s.queued))
        append(",\"running\":").append(sessionsToJson(s.running))
        append(",\"failed\":").append(sessionsToJson(s.failed))
        append(",\"finished\":").append(sessionsToJson(s.finished))
        append(",\"reviewed\":").append(sessionsToJson(s.reviewed))
        append("}")
    }

    private fun sessionsToJson(list: List<Session>): String {
        val arr = org.json.JSONArray()
        for (s in list) {
            val o = JSONObject()
            o.put("id", s.id)
            o.put("title", s.title)
            o.put("env", s.env)
            o.put("state", s.state)
            o.put("parked", s.parked)
            o.put("resume_requested", s.resumeRequested)
            o.put("branch", s.branch)
            o.put("scopes", org.json.JSONArray(s.scopes))
            o.put("external", s.external)
            o.put("display_section", s.displaySection)
            o.put("display_label", s.displayLabel)
            o.put("fail_reason", s.failReason ?: JSONObject.NULL)
            o.put("thread_id", s.threadId ?: JSONObject.NULL)
            o.put("finished_at", s.finishedAt ?: JSONObject.NULL)
            o.put("reviewed_at", s.reviewedAt ?: JSONObject.NULL)
            o.put("model", s.model)
            o.put("model_label", s.modelLabel)
            o.put("start_requested", s.startRequested)
            o.put("engine", s.engine)
            o.put("brief", s.brief)
            if (s.workerStatusSummary != null || s.workerStatusAt != null) {
                o.put("worker_status", JSONObject()
                    .put("summary", s.workerStatusSummary ?: JSONObject.NULL)
                    .put("updated_at", s.workerStatusAt ?: JSONObject.NULL))
            }
            o.put("status_log", org.json.JSONArray().apply {
                for (e in s.statusLog) put(JSONObject()
                    .put("summary", e.summary)
                    .put("at", e.at ?: JSONObject.NULL))
            })
            o.put("review_rounds", s.reviewRounds)
            o.put("review_log", org.json.JSONArray().apply {
                for (e in s.reviewLog) put(JSONObject()
                    .put("round", e.round)
                    .put("at", e.at ?: JSONObject.NULL)
                    .put("result", e.result)
                    .put("defects", org.json.JSONArray(e.defects))
                    .put("note", e.note ?: JSONObject.NULL))
            })
            o.put("run_log", org.json.JSONArray().apply {
                for (e in s.runLog) put(JSONObject()
                    .put("at", e.at ?: JSONObject.NULL)
                    .put("command", e.command)
                    .put("rc", e.rc ?: JSONObject.NULL)
                    .put("output_tail", e.outputTail))
            })
            if (s.needsInputQuestion != null) {
                o.put("needs_input", JSONObject()
                    .put("question", s.needsInputQuestion)
                    .put("at", s.needsInputAt ?: JSONObject.NULL))
            }
            o.put("input_history", org.json.JSONArray().apply {
                for (e in s.inputHistory) put(JSONObject()
                    .put("question", e.question)
                    .put("at", e.at ?: JSONObject.NULL)
                    .put("answer", e.answer)
                    .put("answered_at", e.answeredAt ?: JSONObject.NULL))
            })
            o.put("escalated_at", s.escalatedAt ?: JSONObject.NULL)
            arr.put(o)
        }
        return arr.toString()
    }

    /** Every write action POSTs, then reloads state regardless of outcome
     *  (the web app calls load() after every action); failures surface raw
     *  through [errors]. */
    private fun act(then: () -> Unit) {
        if (!queueConfigured()) return
        scope.launch {
            refreshMutex.withLock { // keep the action off a concurrent refresh's heel
                try {
                    then()
                } catch (e: Exception) {
                    _errors.tryEmit(e.message ?: e.toString())
                }
            }
            refresh()
        }
    }

    fun setTarget(target: Int) = act { queueApi().setConfig(target = target) }
    fun setNativeTarget(nativeTarget: Int) =
        act { queueApi().setConfig(nativeTarget = nativeTarget) }
    fun setEnabled(enabled: Boolean) = act { queueApi().setConfig(enabled = enabled) }
    fun setDefaultModel(model: String) = act { queueApi().setConfig(defaultModel = model) }
    fun park(id: String) = act { queueApi().sessionAction(id, "park") }
    fun resume(id: String) = act { queueApi().sessionAction(id, "resume") }
    fun cancel(id: String) = act { queueApi().sessionAction(id, "cancel") }
    /** Bulk clear of a settled section (Failed/Finished/Reviewed): ONE
     *  POST api/sessions/clear for the whole section — the server picks
     *  the records from the same display rules /api/state uses, the
     *  client sends no id list — then one refresh. The outcome (closed
     *  count, skipped counts + reasons, or the raw error) lands in the
     *  snackbar and in the clear diagnostics log; the per-record close
     *  stays for single-record actions. */
    fun clearSection(section: String) {
        if (!queueConfigured()) return
        scope.launch {
            refreshMutex.withLock { // keep the clear off a concurrent refresh's heel
                try {
                    val result = queueApi().clearSection(section)
                    val line = "clear $section: ${result.outcome()}"
                    ClearDiagnostics.append(appContext, line)
                    _messages.tryEmit(line)
                } catch (e: Exception) {
                    val raw = e.message ?: e.toString()
                    ClearDiagnostics.append(appContext, "clear $section FAILED: $raw")
                    _errors.tryEmit(raw)
                }
            }
            refresh()
        }
    }
    fun review(id: String) = act { queueApi().sessionAction(id, "review") }
    fun unreview(id: String) = act { queueApi().sessionAction(id, "unreview") }
    fun setModel(id: String, model: String) = act { queueApi().setModel(id, model) }
    fun startNow(id: String) = act { queueApi().sessionAction(id, "start") }
    fun answer(id: String, answer: String) = act { queueApi().answer(id, answer) }
    fun move(id: String, direction: String) = act { queueApi().move(id, direction) }
    fun reorder(order: List<String>) = act { queueApi().reorder(order) }
}
