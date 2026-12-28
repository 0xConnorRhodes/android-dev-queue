package com.connor.devqueuemanager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connor.devqueuemanager.data.ModelOption
import com.connor.devqueuemanager.data.QueueState
import com.connor.devqueuemanager.data.QueueUiState
import com.connor.devqueuemanager.data.QuotaUiState
import com.connor.devqueuemanager.data.Session
import com.connor.devqueuemanager.data.StatusLogEntry
import com.connor.devqueuemanager.data.badgesFor
import com.connor.devqueuemanager.data.sessionIdLine
import com.connor.devqueuemanager.data.clockTime
import com.connor.devqueuemanager.data.parseNativeTarget
import com.connor.devqueuemanager.data.parseTarget
import com.connor.devqueuemanager.data.relativeTime
import com.connor.devqueuemanager.data.AppSettings
import com.connor.devqueuemanager.data.SettingsStore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.tooling.preview.Preview
import com.connor.devqueuemanager.ui.theme.DevQueueTheme
import com.connor.devqueuemanager.ui.theme.warnBg
import com.connor.devqueuemanager.ui.theme.warnBorder
import com.connor.devqueuemanager.ui.theme.warnText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Everything the screen can ask the backend to do. Kept as an interface so
 *  UI tests can drive the screen without the repository. */
interface QueueActions {
    fun refreshAll()
    fun refresh()
    fun setTarget(target: Int)
    fun setNativeTarget(target: Int)
    fun setEnabled(enabled: Boolean)
    fun park(id: String)
    fun resume(id: String)
    fun cancel(id: String)
    fun review(id: String)
    fun unreview(id: String)
    fun move(id: String, direction: String)
    fun reorder(order: List<String>)
    fun setModel(id: String, model: String)
    fun setDefaultModel(model: String)
    fun startNow(id: String)
    fun answer(id: String, answer: String)
    /** One bulk call for the whole section ("failed" | "finished" |
     *  "reviewed"); the server picks the records. */
    fun clearSection(section: String)
}

@Composable
fun QueueScreen(
    ui: QueueUiState,
    quota: QuotaUiState,
    errors: SharedFlow<String>,
    actions: QueueActions,
    models: List<ModelOption> = emptyList(),
    messages: SharedFlow<String> = MutableSharedFlow(),
    openSessionId: String? = null,
    onOpenSessionConsumed: () -> Unit = {},
    settings: AppSettings = AppSettings(queueBaseUrl = "https://queue.example.com", queueApiKey = "key"),
    onSaveSettings: (AppSettings) -> Unit = {},
    onTestConnection: suspend (AppSettings) -> List<String> = { emptyList() },
    pendingImportUri: String? = null,
    settingsStore: SettingsStore? = null,
    notifyEnabled: Boolean = true,
    onSetNotifyEnabled: (Boolean) -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    // The session whose detail is open (card tap or a notification
    // tap delivered through openSessionId). Saveable so a fold or
    // theme recreation keeps the detail open.
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    // The settings form is a content swap like the detail view.
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // Hoisted out of QueueList: QueueList leaves composition while
    // a detail is open, so a list state remembered there would
    // reset the scroll position on the way back. Remembered here
    // it survives the round trip. (The section fold state is
    // rememberSaveable inside QueueList and already survives.)
    val listState = rememberLazyListState()
    LaunchedEffect(openSessionId) {
        if (openSessionId != null) {
            detailId = openSessionId
            onOpenSessionConsumed()
        }
    }
    LaunchedEffect(Unit) {
        // Raw error text straight from the API / network stack, the same
        // content the web page alert()s. No friendly rewriting.
        errors.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        // Non-error outcomes (bulk clear closed/skipped counts).
        messages.collect { snackbar.showSnackbar(it) }
    }
    // Scaffold's default systemBars insets pad the viewport (status bar
    // top, navigation bar bottom) OUTSIDE the scroll container, so scrolled
    // content never slides under either bar in any posture. Recomputed
    // from the live insets on every layout, never hardcoded.
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
        // Slim pinned bar: the GLM token readout is the one always-visible
        // element (above the spinner/failure message too), with the
        // settings entry beside it. Everything else in the header, reset
        // banner and controls, lives inside the scrolling list and scrolls
        // away with the content.
        GlmTokenBar(quota, onOpenSettings = { showSettings = true })
        if (showSettings) {
            BackHandler(enabled = true) { showSettings = false }
            SettingsScreen(
                settings = settings,
                pendingImportUri = pendingImportUri,
                settingsStore = settingsStore,
                notifyEnabled = notifyEnabled,
                onSetNotifyEnabled = onSetNotifyEnabled,
                onSave = {
                    showSettings = false
                    onSaveSettings(it)
                },
                onBack = { showSettings = false },
                onTestConnection = onTestConnection,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (!settings.queueConfigured) {
            // No server configured: the setup card replaces the whole
            // list until the settings carry a URL and a viewer key.
            SetupCard(
                onOpenSettings = { showSettings = true },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else when (val s = ui) {
            is QueueUiState.Loading ->
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            is QueueUiState.Failed -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Failed to load queue", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        s.message,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = actions::refreshAll) {
                        Text("Retry")
                    }
                }
            }
            is QueueUiState.Ready -> {
                val detail = detailId?.let { id ->
                    s.state.allSessions().firstOrNull { it.id == id }
                }
                // The detail is a content swap inside this activity,
                // not a separate destination: with no handler the
                // system back press falls through to the activity
                // and finishes it, leaving the app entirely. Back
                // closes the detail back to the list; from the list
                // itself the handler is disabled and back keeps its
                // platform behavior.
                BackHandler(enabled = detail != null) { detailId = null }
                if (detail != null) {
                    SessionDetail(
                        detail, actions,
                        onBack = { detailId = null },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else {
                    QueueList(
                        s.state, quota, actions,
                        Modifier.weight(1f).fillMaxWidth(), models,
                        onOpenDetail = { detailId = it },
                        listState = listState,
                    )
                }
            }
        }
        }
    }
}

/** Slim pinned bar with the GLM coding-plan token readout: "GLM tokens:
 *  N% used" (the API's percentage_used, as-is), plus the reset time
 *  (America/Chicago, the web app's format) when the window is fully used.
 *  Quota failures show raw here only and never touch the queue sections;
 *  the last cached figure stays on screen. Deliberately thin, it stays
 *  pinned above the scrolling list in every state. */
@Composable
private fun GlmTokenBar(quota: QuotaUiState, onOpenSettings: () -> Unit = {}) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (quota.used != null) {
                    Text(
                        "GLM tokens: ${quota.used}% used",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        "GLM tokens: -",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (quota.used != null && quota.used >= 100 && quota.resetText != null) {
                    Text(quota.resetText, fontSize = 12.sp, lineHeight = 15.sp)
                }
                quota.error?.let { err ->
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = "Settings",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** The whole-screen card shown before any server is configured: no
 *  queue fetch runs, the settings form is the only way forward. */
@Composable
private fun SetupCard(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No queue server configured", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Enter the queue server URL and viewer key in Settings " +
                    "to load the queue. The values are stored app-private " +
                    "and survive app updates.",
                textAlign = TextAlign.Center,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onOpenSettings) {
                Text("Open Settings")
            }
        }
    }
}

@Composable
private fun TokenResetBanner(reset: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = warnBg(),
        border = BorderStroke(1.dp, warnBorder()),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            reset,
            color = warnText(),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
fun QueueList(
    state: QueueState,
    quota: QuotaUiState,
    actions: QueueActions,
    modifier: Modifier = Modifier,
    models: List<ModelOption> = emptyList(),
    onOpenDetail: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    // The queued order lives locally while a drag is in flight; a fresh
    // server state replaces it wholesale.
    var queued by remember(state.queued) { mutableStateOf(state.queued) }
    // Fold state: expanded by default except Failed and Reviewed, which
    // start collapsed. In rememberSaveable so it survives activity recreation
    // (fold/unfold, theme flip) and leaving/returning to the screen in
    // the same process. It is never written to disk storage, and a cold
    // start (force-stop / fresh launch with no saved instance state)
    // starts Queued/Running/Finished expanded and Failed/Reviewed collapsed.
    var queuedOpen by rememberSaveable { mutableStateOf(true) }
    var runningOpen by rememberSaveable { mutableStateOf(true) }
    var failedOpen by rememberSaveable { mutableStateOf(false) }
    var finishedOpen by rememberSaveable { mutableStateOf(true) }
    var reviewedOpen by rememberSaveable { mutableStateOf(false) }
    // Long-press "clear all" state: the lowercase section name while its
    // confirmation dialog is open, null otherwise. One dialog serves the
    // three settled sections (Failed/Finished/Reviewed).
    var clearSection by remember { mutableStateOf<String?>(null) }

    clearSection?.let { section ->
        val sessions = when (section) {
            "finished" -> state.finished
            "reviewed" -> state.reviewed
            else -> state.failed
        }
        ClearSectionDialog(
            section = section,
            count = sessions.size,
            onDismiss = { clearSection = null },
            onConfirm = {
                clearSection = null
                actions.clearSection(section)
            },
        )
    }

    // Drag-to-reorder state, shared across queued items (hoisted: state must
    // not be created inside the LazyListScope builder).
    val itemHeights = remember { mutableMapOf<String, Int>() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragStartOrder by remember { mutableStateOf<List<String>?>(null) }

    LazyColumn(
        state = listState,
        modifier = modifier
            .testTag("queue-list"),   // UI tests scroll it (Robolectric viewport is small)
        contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The header block (reset banner + controls) is INSIDE the list:
        // it scrolls away with the content and comes back at the top. Only
        // the slim GLM token bar above the list stays pinned.
        state.tokenReset?.let { reset ->
            item(key = "token-reset") { TokenResetBanner(reset) }
        }
        item(key = "controls") { ControlsCard(state, actions, models) }
        item(key = "header") {
            Column {
                Text("Dev session queue", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
            }
        }
        item(key = "note") {
            Text(
                "Running includes sessions waiting for the token reset: their " +
                    "work is not done and they resume at the reset, so they keep " +
                    "their queue slot. Failed means the session failed; it stays " +
                    "here until it is closed or retried. Finished means the work " +
                    "is complete; the reviewing agent's recorded review closes " +
                    "it. Reviewed is an optional operator mark. " +
                    "Settled sessions are not shown.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        sectionHeader("Queued", queued.size, queuedOpen) { queuedOpen = !queuedOpen }
        if (!queuedOpen) {
            // Folded: heading row above stays visible with its count.
        } else if (queued.isEmpty()) {
            item(key = "queued-empty") { EmptyText("Queue is empty.") }
        } else {
            items(queued, key = { "q-${it.id}" }) { s ->
                QueuedCard(
                    s,
                    dragId = dragId,
                    dragOffset = dragOffset,
                    onSize = { id, h -> itemHeights[id] = h },
                    onDragStart = {
                        dragId = s.id
                        dragOffset = 0f
                        dragStartOrder = queued.map { it.id }
                    },
                    onDrag = { dy ->
                        if (dragId == s.id) {
                            dragOffset += dy
                            val idx = queued.indexOfFirst { it.id == s.id }
                            if (idx >= 0) {
                                // One swap per event, only in the drag
                                // direction, so the two branches can never
                                // act on a stale index.
                                if (dragOffset > 0 && idx < queued.size - 1) {
                                    val below = queued[idx + 1]
                                    val threshold = (itemHeights[below.id] ?: 0) / 2f
                                    if (threshold > 0 && dragOffset > threshold) {
                                        dragOffset -= itemHeights[below.id] ?: 0
                                        queued = queued.toMutableList()
                                            .apply { add(idx + 1, removeAt(idx)) }
                                    }
                                } else if (dragOffset < 0 && idx > 0) {
                                    val threshold = (itemHeights[s.id] ?: 0) / 2f
                                    if (threshold > 0 && dragOffset < -threshold) {
                                        dragOffset += itemHeights[queued[idx - 1].id] ?: 0
                                        queued = queued.toMutableList()
                                            .apply { add(idx - 1, removeAt(idx)) }
                                    }
                                }
                            }
                        }
                    },
                    onDragEnd = {
                        dragId = null
                        dragOffset = 0f
                        val start = dragStartOrder
                        dragStartOrder = null
                        if (start != null && queued.map { it.id } != start) {
                            actions.reorder(queued.map { it.id })
                        }
                    },
                    onOpenDetail = onOpenDetail,
                    actions = {
                        if (s.parked) {
                            TextButton(onClick = { actions.resume(s.id) }) { Text("Resume") }
                            TextButton(onClick = { actions.startNow(s.id) }) { Text("Start now") }
                        } else if (s.resumeRequested) {
                            // Resuming: no hold actions until daemon runs.
                        } else {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { actions.park(s.id) }) { Text("Park") }
                                IconButton(onClick = { actions.move(s.id, "up") }) {
                                    Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up")
                                }
                                IconButton(onClick = { actions.move(s.id, "down") }) {
                                    Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down")
                                }
                                TextButton(onClick = { actions.cancel(s.id) }) {
                                    Text("Cancel", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ModelDropdown(s, actions, models)
                                TextButton(onClick = { actions.startNow(s.id) }) { Text("Start now") }
                            }
                        }
                        }
                    },
                )
            }
        }

        sectionHeader("Running", state.running.size, runningOpen) { runningOpen = !runningOpen }
        if (!runningOpen) {
        } else if (state.running.isEmpty()) {
            item(key = "running-empty") { EmptyText("Nothing running.") }
        } else {
            items(state.running, key = { "run-${it.id}" }) { s ->
                SessionCard(
                    s,
                    dimmed = false,
                    onOpenDetail = onOpenDetail,
                    actions = {
                        TextButton(onClick = { actions.park(s.id) }) { Text("Park") }
                    },
                )
            }
        }

        // Failed is hidden entirely when empty (like Reviewed): no
        // heading, no empty placeholder. state.failed comes straight
        // from the server display_status via api/state.
        if (state.failed.isNotEmpty()) {
            sectionHeader("Failed", state.failed.size, failedOpen,
                onToggle = { failedOpen = !failedOpen },
                onLongPress = { clearSection = "failed" })
            if (failedOpen) {
                items(state.failed, key = { "fail-${it.id}" }) { s ->
                    SessionCard(
                        s,
                        dimmed = false,
                        onOpenDetail = onOpenDetail,
                        actions = {
                            TextButton(onClick = { actions.park(s.id) }) { Text("Park") }
                        },
                    )
                }
            }
        }

        sectionHeader("Finished", state.finished.size, finishedOpen,
            onToggle = { finishedOpen = !finishedOpen },
            // The header also renders when empty ("Nothing finished.");
            // a long-press with nothing to clear opens no dialog.
            onLongPress = if (state.finished.isEmpty()) null
                else ({ clearSection = "finished" }))
        if (!finishedOpen) {
        } else if (state.finished.isEmpty()) {
            item(key = "finished-empty") { EmptyText("Nothing finished.") }
        } else {
            items(state.finished, key = { "fin-${it.id}" }) { s ->
                SessionCard(
                    s,
                    dimmed = false,
                    onOpenDetail = onOpenDetail,
                    actions = {
                        TextButton(onClick = { actions.review(s.id) }) { Text("Mark reviewed") }
                    },
                )
            }
        }

        if (state.reviewed.isNotEmpty()) {
            sectionHeader("Reviewed", state.reviewed.size, reviewedOpen,
                onToggle = { reviewedOpen = !reviewedOpen },
                onLongPress = { clearSection = "reviewed" })
            if (reviewedOpen) {
                items(state.reviewed, key = { "rev-${it.id}" }) { s ->
                    SessionCard(
                        s,
                        dimmed = true,
                        onOpenDetail = onOpenDetail,
                        actions = {
                            TextButton(onClick = { actions.unreview(s.id) }) { Text("Unreview") }
                        },
                    )
                }
            }
        }
    }
}

/** Shared confirmation dialog for the settled sections' long-press
 *  "clear all" (Failed/Finished/Reviewed): one wording, the section
 *  name swapped in. Confirm settles every session in the section and
 *  removes the records, through the same close path for all three. */
@Composable
private fun ClearSectionDialog(
    section: String,
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear $section sessions?") },
        text = {
            Text(
                "Clear $count $section " +
                    (if (count == 1) "session" else "sessions") +
                    "? Clearing settles their dev sessions and " +
                    "removes the records from the list.",
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Clear") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.sectionHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    onLongPress: (() -> Unit)? = null,
    onToggle: () -> Unit,
) {
    item(key = "section-$title") {
        Column(Modifier.animateItem()) {
            Spacer(Modifier.height(10.dp))
            // The whole heading row is the tap target: one tap folds or
            // unfolds the section. Chevron points down when open,
            // sideways when folded. Count stays visible while folded.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onLongPress != null) Modifier.combinedClickable(
                            onClick = onToggle, onLongClick = onLongPress)
                        else Modifier.clickable(onClick = onToggle)
                    )
                    .testTag("section-header-$title")
                    .padding(vertical = 4.dp),
            ) {
                Icon(
                    if (expanded) Icons.Filled.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                )
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "($count)",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun EmptyText(text: String) {
    Text(text, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** One queued entry: drag-to-reorder (long-press), park/resume, move
 *  up/down, cancel. Local swaps animate the neighbours via [animateItem];
 *  the full new order POSTs once, on drop. */
@Composable
private fun LazyItemScope.QueuedCard(
    s: Session,
    dragId: String?,
    dragOffset: Float,
    onSize: (String, Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onOpenDetail: (String) -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val dragging = dragId == s.id
    val context = LocalContext.current
    Column(
        Modifier
            .animateItem()
            .onSizeChanged { onSize(s.id, it.height) }
            .graphicsLayer {
                translationY = if (dragging) dragOffset else 0f
                shadowElevation = if (dragging) 16f else 0f
                val scale = if (dragging) 1.02f else 1f
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(s.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        copySessionTitle(context, s.title)
                        onDragStart()
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        onDrag(amount.y)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                )
            },
    ) {
        // Long-press copy is handled by the drag detector above (its
        // onDragStart is the long-press), so the card's own long-press
        // copy is disabled here to avoid copying twice.
        SessionCard(s, dimmed = s.parked, dragHandle = true, actions = actions,
            copyOnLongPress = false, onOpenDetail = onOpenDetail)
    }
}

/** Copy a session's title, exactly as displayed, to the clipboard and
 *  toast briefly. */
fun copySessionTitle(context: Context, title: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("session name", title))
    Toast.makeText(context, "Session name copied", Toast.LENGTH_SHORT).show()
}

/** Open a paseo record's host-daemon endpoint (ACTION_VIEW). Paseo
 *  serves no per-agent web page, so the endpoint plus the visible
 *  agent id is the deepest link that exists. A missing handler
 *  (no browser on the device) surfaces raw, like every error. */
fun openPaseo(context: Context, s: Session) {
    val url = s.paseoUrl ?: return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(context, e.message ?: e.toString(), Toast.LENGTH_LONG).show()
    }
}

/** The shared entry rendering: title + badges, the description block
 *  (meta line, plus the "completed" line for finished work), and the
 *  per-section action row. When [onOpenDetail] is set, tapping the
 *  description block opens the full detail view. */
@Composable
fun SessionCard(
    s: Session,
    dimmed: Boolean,
    dragHandle: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
    copyOnLongPress: Boolean = true,
    onOpenDetail: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val badges = badgesFor(s)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.55f else 1f)
            .then(
                if (copyOnLongPress) Modifier.pointerInput(s.id, s.title) {
                    detectTapGestures(onLongPress = { copySessionTitle(context, s.title) })
                } else Modifier
            ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dragHandle) {
                    Icon(
                        Icons.Filled.DragIndicator,
                        contentDescription = "Drag to reorder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(18.dp),
                    )
                }
                Text(
                    s.title,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (badges.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badges.forEach { Badge(it) }
                }
            }
            // The description block (meta line, plus the finished or
            // failed timestamp) is the tap target for the full detail
            // view; there is no separate Full detail button.
            Column(
                Modifier.then(
                    if (onOpenDetail != null) Modifier.clickable { onOpenDetail(s.id) }
                    else Modifier
                )
            ) {
                val meta = listOf(s.env, s.branch, s.scopes.joinToString(", "))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        meta,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (s.displaySection == "finished" && s.finishedAt != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "completed ${s.finishedAt}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (s.displaySection == "failed" && s.finishedAt != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "failed ${s.finishedAt}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (s.displaySection == "failed") {
                if (!s.failReason.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        s.failReason,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                var detailOpen by remember(s.id) { mutableStateOf(false) }
                TextButton(onClick = { detailOpen = !detailOpen }) {
                    Text(if (detailOpen) "Hide details" else "Details")
                }
                if (detailOpen) {
                    if (!s.failReason.isNullOrBlank()) {
                        Text(s.failReason, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        sessionIdLine(s),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (actions != null || (s.isPaseo && s.paseoUrl != null)) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.isPaseo && s.paseoUrl != null) {
                        TextButton(
                            onClick = { openPaseo(context, s) },
                            modifier = Modifier.testTag("open-paseo-${s.id}"),
                        ) { Text("Open in Paseo") }
                    }
                    actions?.invoke(this)
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    Surface(
        shape = RoundedCornerShape(50), // percent -> pill
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** Model dropdown for a queued session. Selected value is the
 *  record's current model; picking another option POSTs the model
 *  only (the server derives the provider). Options come from GET
 *  api/models, fetched by the repository; there is no bundled list. */
@Composable
private fun ModelDropdown(s: Session, actions: QueueActions, models: List<ModelOption>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("model-dropdown-${s.id}")) {
            Text("Model: ${s.modelLabel}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            models.forEach { (model, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        if (model != s.model) actions.setModel(s.id, model)
                    },
                )
            }
        }
    }
}

/** Default-model dropdown for the queue controls: the config
 *  doc's default_model, shown from GET api/state and changed
 *  through POST api/config, after which act() reloads state so the
 *  shown value is the server's read-back. Options come from GET
 *  api/models, the single registry; there is no bundled list. */
@Composable
private fun DefaultModelDropdown(state: QueueState, actions: QueueActions,
                                 models: List<ModelOption>) {
    var expanded by remember { mutableStateOf(false) }
    val current = models.firstOrNull { it.model == state.defaultModel }
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag("default-model-dropdown"),
        ) {
            Text("Default model: ${current?.label ?: state.defaultModel}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            models.forEach { (model, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        if (model != state.defaultModel) {
                            actions.setDefaultModel(model)
                        }
                    },
                )
            }
        }
    }
}

/** Target + Set, the native (Muse) target with its running count,
 *  daemon enabled + toggle, Refresh, the web page's control bar. The
 *  target fields reset their text whenever the server value changes
 *  (same as the web page writing .value on every render). */
@Composable
private fun ControlsCard(state: QueueState, actions: QueueActions,
                         models: List<ModelOption> = emptyList()) {
    var targetText by remember(state.target) { mutableStateOf(state.target.toString()) }
    val parsedTarget = parseTarget(targetText)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Target active sessions:", modifier = Modifier.weight(1f))
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { v ->
                        if (v.length <= 2 && v.all { it.isDigit() }) targetText = v
                    },
                    label = { Text("Target") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                    ),
                    modifier = Modifier.width(110.dp),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { parsedTarget?.let(actions::setTarget) },
                    enabled = parsedTarget != null,
                ) {
                    Text("Set")
                }
            }
            var nativeTargetText by remember(state.nativeTarget) {
                mutableStateOf(state.nativeTarget.toString())
            }
            val parsedNativeTarget = parseNativeTarget(nativeTargetText)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Muse sessions: ${state.runningNativeCount} / ${state.nativeTarget}",
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = nativeTargetText,
                    onValueChange = { v ->
                        if (v.length <= 2 && v.all { it.isDigit() }) nativeTargetText = v
                    },
                    label = { Text("Native target") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                    ),
                    modifier = Modifier.width(110.dp).semantics {
                        contentDescription = "Native target input"
                    },
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { parsedNativeTarget?.let(actions::setNativeTarget) },
                    enabled = parsedNativeTarget != null,
                    modifier = Modifier.semantics {
                        contentDescription = "Set native target"
                    },
                ) {
                    Text("Set")
                }
            }
            Text(
                "Native target changes take effect on the daemon's next cycle.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DefaultModelDropdown(state, actions, models)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Daemon: ", modifier = Modifier.weight(1f))
                Text(
                    if (state.enabled) "enabled" else "disabled",
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { actions.setEnabled(!state.enabled) }) {
                    Text(if (state.enabled) "Disable" else "Enable")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Button(onClick = actions::refreshAll) {
                Text("Refresh")
            }
        }
    }
}

/** The full detail for one session: everything the record carries
 *  that the card does not show. For native sessions the worker's
 *  activity leads: a Latest activity card (the newest status,
 *  with a relative timestamp), the status feed newest first, and
 *  the brief collapsed below it; then the needs-input question,
 *  the escalation flag, the manager's review rounds and log, and
 *  the host run log. Opened by tapping a card's description block
 *  or by a notification tap (deep link). Mark reviewed / Unreview POST the same actions as the cards;
 *  the mark is an optional operator override, never the close
 *  trigger: the daemon closes a finished record on the reviewing
 *  agent's recorded review (agent_review on the record). */
@Composable
fun SessionDetail(
    s: Session,
    actions: QueueActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .testTag("session-detail"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        var briefOpen by remember { mutableStateOf(false) }
        TextButton(onClick = onBack) { Text("Back") }
        Text(s.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.engineLabel.isNotEmpty()) Badge(s.engineLabel)
            if (s.backendLabel.isNotEmpty()) Badge(s.backendLabel)
            Badge(s.modelLabel)
            if (s.displayLabel.isNotBlank()) Badge(s.displayLabel)
            if (s.external) Badge("external")
            if (s.parked) Badge("Parked")
            if (s.exclusive) Badge("Exclusive")
        }
        val meta = listOf(s.env, s.branch, s.scopes.joinToString(", "))
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("State: ${s.state}", fontSize = 13.sp)
        s.finishedAt?.let { Text("Finished: $it", fontSize = 12.sp) }
        s.reviewedAt?.let { Text("Reviewed: $it", fontSize = 12.sp) }

        if (s.escalatedAt != null) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = warnBg(),
                border = BorderStroke(1.dp, warnBorder()),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Escalated at ${s.escalatedAt}: the session hit " +
                        "the review round limit and is paused for review.",
                    color = warnText(),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        if (s.needsInputQuestion != null) {
            DetailSection("Needs input")
            Text(s.needsInputQuestion, fontWeight = FontWeight.SemiBold)
            s.needsInputAt?.let {
                Text("Asked: $it", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            var draft by remember(s.id) { mutableStateOf("") }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Your answer") },
                modifier = Modifier.fillMaxWidth().testTag("answer-input"),
            )
            Button(
                onClick = {
                    actions.answer(s.id, draft.trim())
                    draft = ""
                },
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("answer-send"),
            ) { Text("Send") }
        }

        if (s.inputHistory.isNotEmpty()) {
            DetailSection("Input history")
            s.inputHistory.forEach { e ->
                Text("Q: ${e.question}", fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold)
                Text("A: ${e.answer}", fontSize = 13.sp)
                e.answeredAt?.let {
                    Text("Answered: $it", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Latest activity first: the worker's newest status as a
        // card with a relative timestamp, then the whole feed
        // newest first. Records written before status_log existed
        // fall back to the single worker_status entry.
        val feed = s.statusLog.ifEmpty {
            listOfNotNull(s.workerStatusSummary?.let {
                StatusLogEntry(it, s.workerStatusAt) })
        }
        if (feed.isNotEmpty()) {
            val latest = feed.last()
            Card(
                colors = CardDefaults.cardColors(
                    containerColor =
                        MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth()
                    .testTag("latest-activity"),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LATEST ACTIVITY", fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        Text(relativeTime(latest.at), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(latest.summary, fontSize = 13.sp)
                }
            }
            DetailSection("Activity")
            feed.asReversed().forEach { e ->
                Row {
                    Text(clockTime(e.at), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        modifier = Modifier.width(64.dp))
                    Text(e.summary, fontSize = 13.sp,
                        modifier = Modifier.weight(1f))
                }
            }
        }

        if (s.brief.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Brief", fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { briefOpen = !briefOpen },
                    modifier = Modifier.testTag("brief-toggle")) {
                    Text(if (briefOpen) "Hide" else "Show")
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline)
            if (briefOpen) {
                Text(s.brief, fontSize = 13.sp)
            }
        }

        if (!s.failReason.isNullOrBlank()) {
            DetailSection("Failure")
            Text(s.failReason, fontSize = 13.sp,
                color = MaterialTheme.colorScheme.error)
            Text(sessionIdLine(s), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (s.reviewRounds > 0 || s.reviewLog.isNotEmpty()) {
            DetailSection("Review")
            Text("Rounds: ${s.reviewRounds}", fontSize = 13.sp)
            s.reviewLog.forEach { e ->
                val when_ = e.at?.let { " · $it" } ?: ""
                Text(
                    "Round ${e.round}: ${e.result}$when_",
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
                e.defects.forEach { d ->
                    Text("• $d", fontSize = 12.sp)
                }
                e.note?.let {
                    Text(it, fontSize = 12.sp, fontStyle = FontStyle.Italic)
                }
            }
        }

        if (s.runLog.isNotEmpty()) {
            DetailSection("Run log")
            s.runLog.forEach { e ->
                val rc = e.rc?.let { "rc $it" } ?: "rc ?"
                val when_ = e.at?.let { " · $it" } ?: ""
                Text(
                    "$ ${e.command}",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("$rc$when_", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (e.outputTail.isNotBlank()) {
                    Text(
                        e.outputTail,
                        fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                s.reviewedAt != null ->
                    TextButton(onClick = { actions.unreview(s.id) }) { Text("Unreview") }
                s.displaySection == "finished" ->
                    TextButton(onClick = { actions.review(s.id) }) { Text("Mark reviewed") }
            }
            if (s.displaySection == "running") {
                TextButton(onClick = { actions.park(s.id) }) { Text("Park") }
            }
            if (s.isPaseo && s.paseoUrl != null) {
                TextButton(
                    onClick = { openPaseo(context, s) },
                    modifier = Modifier.testTag("open-paseo-${s.id}"),
                ) { Text("Open in Paseo") }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DetailSection(title: String) {
    Spacer(Modifier.height(6.dp))
    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}

/** Host-side preview renders (the android-preview rung): the three
 *  clear-all dialogs, the two new ones beside the Failed original,
 *  plus the singular form. Sample counts only, no state. The Surface
 *  wrapper mirrors the reminders preview theme: layoutlib needs a
 *  sized host view for the dialog sub-window to render. */
@Preview(name = "clear finished dialog", device = "spec:width=393dp,height=851dp", showBackground = true)
@Composable
fun ClearFinishedDialogPreview() {
    DevQueueTheme {
        Surface(Modifier.fillMaxSize()) {
            ClearSectionDialog(
                section = "finished", count = 2,
                onDismiss = {}, onConfirm = {},
            )
        }
    }
}

@Preview(name = "clear reviewed dialog", device = "spec:width=393dp,height=851dp", showBackground = true)
@Composable
fun ClearReviewedDialogPreview() {
    DevQueueTheme {
        Surface(Modifier.fillMaxSize()) {
            ClearSectionDialog(
                section = "reviewed", count = 3,
                onDismiss = {}, onConfirm = {},
            )
        }
    }
}

@Preview(name = "clear failed dialog singular", device = "spec:width=393dp,height=851dp", showBackground = true)
@Composable
fun ClearFailedDialogSingularPreview() {
    DevQueueTheme {
        Surface(Modifier.fillMaxSize()) {
            ClearSectionDialog(
                section = "failed", count = 1,
                onDismiss = {}, onConfirm = {},
            )
        }
    }
}
