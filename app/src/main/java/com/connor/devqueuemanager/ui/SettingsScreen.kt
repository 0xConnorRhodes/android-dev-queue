package com.connor.devqueuemanager.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connor.devqueuemanager.data.AppSettings
import com.connor.devqueuemanager.data.ClearDiagnostics
import com.connor.devqueuemanager.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The server settings form: queue base URL, viewer key, and the
 *  optional Z.ai quota key + endpoint. Values persist app-private and
 *  survive app updates. The quota key is optional; everything else is
 *  required before the queue can load. A Test connection button
 *  probes the form's CURRENT values (before saving) and shows one raw
 *  result line per configured service. */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onBack: () -> Unit,
    onTestConnection: suspend (AppSettings) -> List<String> = { emptyList() },
    pendingImportUri: String? = null,
    settingsStore: SettingsStore? = null,
    notifyEnabled: Boolean = true,
    onSetNotifyEnabled: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var queueUrl by remember { mutableStateOf(settings.queueBaseUrl) }
    var queueKey by remember { mutableStateOf(settings.queueApiKey) }
    var zaiKey by remember { mutableStateOf(settings.zaiApiKey) }
    var zaiUrl by remember { mutableStateOf(settings.zaiQuotaUrl) }
    var testLines by remember { mutableStateOf<List<String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val valid = queueUrl.isNotBlank() && queueKey.isNotBlank()

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        settingsStore?.let { store ->
            ImportSection(
                settingsStore = store,
                pendingUri = pendingImportUri,
                probe = { probeTarget -> onTestConnection(probeTarget) },
            )
        }
        Text("Settings", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "The queue server URL and viewer key come from the server " +
                "operator. Values are stored app-private and survive " +
                "app updates.",
            fontSize = 13.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = queueUrl,
            onValueChange = { queueUrl = it },
            label = { Text("Queue server URL") },
            supportingText = { Text("e.g. https://queue.example.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("settings-queue-url"),
        )
        OutlinedTextField(
            value = queueKey,
            onValueChange = { queueKey = it },
            label = { Text("Viewer key (x-api-key)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("settings-queue-key"),
        )
        Button(
            onClick = {
                onSave(
                    AppSettings(
                        queueBaseUrl = queueUrl,
                        queueApiKey = queueKey,
                        zaiApiKey = zaiKey,
                        zaiQuotaUrl = zaiUrl,
                    )
                )
            },
            enabled = valid,
            modifier = Modifier.fillMaxWidth().testTag("settings-save"),
        ) { Text("Save") }
        Button(
            onClick = {
                val probe = AppSettings(
                    queueBaseUrl = queueUrl,
                    queueApiKey = queueKey,
                    zaiApiKey = zaiKey,
                    zaiQuotaUrl = zaiUrl,
                )
                testing = true
                scope.launch {
                    testLines = onTestConnection(probe)
                    testing = false
                }
            },
            enabled = valid && !testing,
            modifier = Modifier.fillMaxWidth().testTag("settings-test"),
        ) { Text(if (testing) "Testing..." else "Test connection") }
        testLines?.forEach { line ->
            Text(
                line,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                modifier = Modifier.testTag("settings-test-result"),
            )
        }
        Text(
            "Saving refetches the queue and the quota with the new " +
                "values immediately.",
            fontSize = 12.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Optional: the GLM coding-plan quota gauge. Without a key " +
                "the gauge stays hidden and the queue is unaffected.",
            fontSize = 13.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = zaiKey,
            onValueChange = { zaiKey = it },
            label = { Text("Z.ai API key (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("settings-zai-key"),
        )
        OutlinedTextField(
            value = zaiUrl,
            onValueChange = { zaiUrl = it },
            label = { Text("Quota endpoint URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("settings-zai-url"),
        )
        ShareDiagnosticsRow()
        // Session notifications toggle: applies on tap, no Save.
        // The whole row is clickable (the e2e drives it by the
        // label text; the switch itself is a small target).
        Text("Notifications", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSetNotifyEnabled(!notifyEnabled) },
        ) {
            Column(Modifier.weight(1f)) {
                Text("Session events")
                Text(
                    "Finished, needs-input, and escalated pushes. " +
                        "Off by default: nothing is registered and the " +
                        "server sends nothing until this goes on. Off " +
                        "unregisters the push endpoint: the server stops " +
                        "sending and nothing wakes the app. On registers " +
                        "the endpoint again.",
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = notifyEnabled,
                onCheckedChange = onSetNotifyEnabled,
                modifier = Modifier.testTag("settings-notify-switch"),
            )
        }
    }
}

/** Share diagnostics: sends the clear-event log's text (one line per
 *  bulk clear, raw server errors included) through the system share
 *  sheet, so a failed clear on the phone can be passed back verbatim.
 *  The file read runs off the UI thread. */
@Composable
private fun ShareDiagnosticsRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    Button(
        onClick = {
            sharing = true
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    ClearDiagnostics.readAll(context)
                }
                sharing = false
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "dev queue clear diagnostics")
                    .putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, "Share diagnostics"))
            }
        },
        enabled = !sharing,
        modifier = Modifier.fillMaxWidth().testTag("settings-share-diagnostics"),
    ) { Text("Share diagnostics") }
}
