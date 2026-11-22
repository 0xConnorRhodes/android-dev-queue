package com.connor.devqueuemanager.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connor.devqueuemanager.data.QueueState
import com.connor.devqueuemanager.data.QueueUiState
import com.connor.devqueuemanager.data.Session
import com.connor.devqueuemanager.data.parseTarget
import com.connor.devqueuemanager.ui.theme.OnSurfaceMuted
import com.connor.devqueuemanager.ui.theme.WarnBg
import com.connor.devqueuemanager.ui.theme.WarnBorder
import com.connor.devqueuemanager.ui.theme.WarnText
import kotlinx.coroutines.flow.SharedFlow

/** Everything the screen can ask the backend to do. Kept as an interface so
 *  UI tests can drive the screen without the repository. */
interface QueueActions {
    fun refresh()
    fun setTarget(target: Int)
    fun setEnabled(enabled: Boolean)
    fun pause(id: String)
    fun resume(id: String)
    fun cancel(id: String)
    fun review(id: String)
    fun unreview(id: String)
    fun move(id: String, direction: String)
    fun reorder(order: List<String>)
}

@Composable
fun QueueScreen(ui: QueueUiState, errors: SharedFlow<String>, actions: QueueActions) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        // Raw error text straight from the API / network stack, the same
        // content the web page alert()s. No friendly rewriting.
        errors.collect { snackbar.showSnackbar(it) }
    }
    // Scaffold's default systemBars insets pad the viewport (status bar
    // top, navigation bar bottom) OUTSIDE the scroll container, so scrolled
    // content never slides under either bar in any posture. Recomputed
    // from the live insets on every layout, never hardcoded.
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { inner ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            when (val s = ui) {
                is QueueUiState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is QueueUiState.Failed -> Column(
                    Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Failed to load queue", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        s.message,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = actions::refresh) {
                        Text("Retry")
                    }
                }
                is QueueUiState.Ready -> QueueList(s.state, actions, inner)
            }
        }
    }
}

@Composable
fun QueueList(state: QueueState, actions: QueueActions, inner: PaddingValues) {
    // The queued order lives locally while a drag is in flight; a fresh
    // server state replaces it wholesale.
    var queued by remember(state.queued) { mutableStateOf(state.queued) }
    var reviewedOpen by rememberSaveable { mutableStateOf(false) }

    // Drag-to-reorder state, shared across queued items (hoisted: state must
    // not be created inside the LazyListScope builder).
    val itemHeights = remember { mutableMapOf<String, Int>() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragStartOrder by remember { mutableStateOf<List<String>?>(null) }

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier
            .fillMaxSize()
            .padding(inner)
            .testTag("queue-list"),   // UI tests scroll it (Robolectric viewport is small)
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "header") {
            Text("Dev session queue", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        state.tokenReset?.let { reset ->
            item(key = "token-reset") {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = WarnBg,
                    border = BorderStroke(1.dp, WarnBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        reset,
                        color = WarnText,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
        item(key = "note") {
            Text(
                "Running includes sessions waiting for the token reset: their " +
                    "work is not done and they resume at the reset, so they keep " +
                    "their queue slot. Finished means the work is complete. " +
                    "Reviewed means it has been checked over. Settled sessions " +
                    "are not shown.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = OnSurfaceMuted,
            )
        }
        item(key = "controls") { ControlsCard(state, actions) }

        sectionHeader("Queued")
        if (queued.isEmpty()) {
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
                    actions = {
                        if (s.paused) {
                            TextButton(onClick = { actions.resume(s.id) }) { Text("Resume") }
                        } else {
                            TextButton(onClick = { actions.pause(s.id) }) { Text("Pause") }
                        }
                        IconButton(onClick = { actions.move(s.id, "up") }) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up")
                        }
                        IconButton(onClick = { actions.move(s.id, "down") }) {
                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down")
                        }
                        TextButton(onClick = { actions.cancel(s.id) }) {
                            Text("Cancel", color = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
        }

        sectionHeader("Running")
        if (state.running.isEmpty()) {
            item(key = "running-empty") { EmptyText("Nothing running.") }
        } else {
            items(state.running, key = { "run-${it.id}" }) { s ->
                SessionCard(s, dimmed = false)
            }
        }

        sectionHeader("Finished")
        if (state.finished.isEmpty()) {
            item(key = "finished-empty") { EmptyText("Nothing finished.") }
        } else {
            items(state.finished, key = { "fin-${it.id}" }) { s ->
                SessionCard(
                    s,
                    dimmed = false,
                    actions = {
                        TextButton(onClick = { actions.review(s.id) }) { Text("Mark reviewed") }
                    },
                )
            }
        }

        if (state.reviewed.isNotEmpty()) {
            item(key = "reviewed-header") {
                TextButton(onClick = { reviewedOpen = !reviewedOpen }) {
                    Text("Reviewed (${state.reviewed.size})", color = OnSurfaceMuted)
                    Icon(
                        if (reviewedOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (reviewedOpen) "Collapse reviewed"
                        else "Expand reviewed",
                        tint = OnSurfaceMuted,
                    )
                }
            }
            if (reviewedOpen) {
                items(state.reviewed, key = { "rev-${it.id}" }) { s ->
                    SessionCard(
                        s,
                        dimmed = true,
                        actions = {
                            TextButton(onClick = { actions.unreview(s.id) }) { Text("Unreview") }
                        },
                    )
                }
            }
        }
    }
}

private fun LazyListScope.sectionHeader(title: String) {
    item(key = "section-$title") {
        Column(Modifier.animateItem()) {
            Spacer(Modifier.height(10.dp))
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun EmptyText(text: String) {
    Text(text, fontStyle = FontStyle.Italic, color = OnSurfaceMuted)
}

/** One queued entry: drag-to-reorder (long-press), pause/resume, move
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
    actions: @Composable RowScope.() -> Unit,
) {
    val dragging = dragId == s.id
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
                    onDragStart = { onDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        onDrag(amount.y)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                )
            },
    ) {
        SessionCard(s, dimmed = s.paused, dragHandle = true, actions = actions)
    }
}

/** The shared entry rendering: title + badges, meta line, "completed" line
 *  for finished work, and the per-section action row. */
@Composable
fun SessionCard(
    s: Session,
    dimmed: Boolean,
    dragHandle: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val badges = buildList {
        if (s.external) add("external")
        if (s.paused) add("paused")
        if (s.displayLabel.isNotBlank()) add(s.displayLabel)
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.55f else 1f),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dragHandle) {
                    Icon(
                        Icons.Filled.DragIndicator,
                        contentDescription = "Drag to reorder",
                        tint = OnSurfaceMuted,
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
            val meta = listOf(s.env, s.branch, s.scopes.joinToString(", "))
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(meta, fontSize = 12.sp, color = OnSurfaceMuted)
            }
            if (s.displaySection == "finished" && s.finishedAt != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "completed ${s.finishedAt}",
                    fontSize = 12.sp,
                    color = OnSurfaceMuted,
                )
            }
            if (actions != null) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    actions()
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

/** Target + Set, daemon enabled + toggle, Refresh, the web page's control
 *  bar. The target field resets its text whenever the server value changes
 *  (same as the web page writing .value on every render). */
@Composable
private fun ControlsCard(state: QueueState, actions: QueueActions) {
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
            Button(onClick = actions::refresh) {
                Text("Refresh")
            }
        }
    }
}
