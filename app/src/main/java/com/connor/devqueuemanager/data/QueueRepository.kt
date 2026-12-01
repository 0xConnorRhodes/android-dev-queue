package com.connor.devqueuemanager.data

import android.content.Context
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
 *  timer, and its cache/failure handling is independent of the queue's. */
class QueueRepository(context: Context, private val api: QueueApi = QueueApi()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val quotaMutex = Mutex()
    private val cacheDir = File(context.filesDir, "cache")
    private val cacheFile = File(cacheDir, "state.json")
    private val quotaCacheFile = File(cacheDir, "quota.json")
    private val quotaApi = QuotaApi()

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

    /** Raw error messages (API codes + server text, network exceptions) -
     *  the snackbar text. Not sanitized anywhere. */
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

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
        scope.launch {
            try {
                _models.value = api.getModels()
            } catch (e: Exception) {
                _errors.tryEmit(e.message ?: e.toString())
            }
        }
    }

    /** GET api/state, persist + publish on success; on failure publish the
     *  raw error and keep whatever content was on screen. */
    fun refresh() {
        scope.launch {
            refreshMutex.withLock {
                try {
                    val state = api.getState()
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

    /** One GET of the quota endpoint per trigger. On failure: raw error in
     *  the token area, last cached figure kept, queue untouched. */
    fun fetchQuota() {
        scope.launch {
            quotaMutex.withLock {
                val cached = _quota.value
                try {
                    val raw = quotaApi.getQuota()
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
        append(",\"enabled\":").append(s.enabled)
        append(",\"token_reset\":").append(s.tokenReset?.let { JSONObject.quote(it) } ?: "null")
        append(",\"queued\":").append(sessionsToJson(s.queued))
        append(",\"running\":").append(sessionsToJson(s.running))
        append(",\"failed\":").append(sessionsToJson(s.failed))
        append(",\"finished\":").append(sessionsToJson(s.finished))
        append(",\"reviewed\":").append(sessionsToJson(s.reviewed))
        append("}")
    }

    private fun sessionsToJson(list: List<Session>): String = list.joinToString(",", "[", "]") { s ->
        buildString {
            append('{')
            append("\"id\":").append(JSONObject.quote(s.id)).append(',')
            append("\"title\":").append(JSONObject.quote(s.title)).append(',')
            append("\"env\":").append(JSONObject.quote(s.env)).append(',')
            append("\"state\":").append(JSONObject.quote(s.state)).append(',')
            append("\"parked\":").append(s.parked).append(',')
            append("\"resume_requested\":").append(s.resumeRequested).append(',')
            append("\"branch\":").append(JSONObject.quote(s.branch)).append(',')
            append("\"scopes\":").append(s.scopes.joinToString(",", "[", "]") { JSONObject.quote(it) }).append(',')
            append("\"external\":").append(s.external).append(',')
            append("\"display_section\":").append(JSONObject.quote(s.displaySection)).append(',')
            append("\"display_label\":").append(JSONObject.quote(s.displayLabel)).append(',')
            append("\"fail_reason\":").append(s.failReason?.let { JSONObject.quote(it) } ?: "null").append(',')
            append("\"thread_id\":").append(s.threadId?.let { JSONObject.quote(it) } ?: "null").append(',')
            append("\"finished_at\":").append(s.finishedAt?.let { JSONObject.quote(it) } ?: "null").append(',')
            append("\"reviewed_at\":").append(s.reviewedAt?.let { JSONObject.quote(it) } ?: "null").append(',')
            append("\"model\":").append(JSONObject.quote(s.model)).append(',')
            append("\"model_label\":").append(JSONObject.quote(s.modelLabel)).append(',')
            append("\"start_requested\":").append(s.startRequested)
            append('}')
        }
    }

    /** Every write action POSTs, then reloads state regardless of outcome
     *  (the web app calls load() after every action); failures surface raw
     *  through [errors]. */
    private fun act(then: () -> Unit) {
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

    fun setTarget(target: Int) = act { api.setConfig(target = target) }
    fun setEnabled(enabled: Boolean) = act { api.setConfig(enabled = enabled) }
    fun park(id: String) = act { api.sessionAction(id, "park") }
    fun resume(id: String) = act { api.sessionAction(id, "resume") }
    fun cancel(id: String) = act { api.sessionAction(id, "cancel") }
    /** Bulk clear of the Failed group: loop the per-record close
     *  (no bulk endpoint), continue past failures with each raw
     *  error emitted, then refresh once at the end. */
    fun clearFailed(ids: List<String>) {
        scope.launch {
            refreshMutex.withLock {
                clearFailedSessions(ids,
                    close = { api.sessionAction(it, "close") },
                    onError = { _errors.tryEmit(it) })
            }
            refresh()
        }
    }
    fun review(id: String) = act { api.sessionAction(id, "review") }
    fun unreview(id: String) = act { api.sessionAction(id, "unreview") }
    fun setModel(id: String, model: String) = act { api.setModel(id, model) }
    fun startNow(id: String) = act { api.sessionAction(id, "start") }
    fun move(id: String, direction: String) = act { api.move(id, direction) }
    fun reorder(order: List<String>) = act { api.reorder(order) }
}
