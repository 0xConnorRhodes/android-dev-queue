package com.connor.devqueuemanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connor.devqueuemanager.data.AppSettings

/** The server settings form: queue base URL, viewer key, and the
 *  optional Z.ai quota key + endpoint. Values persist app-private and
 *  survive app updates. The quota key is optional; everything else is
 *  required before the queue can load. */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var queueUrl by remember { mutableStateOf(settings.queueBaseUrl) }
    var queueKey by remember { mutableStateOf(settings.queueApiKey) }
    var zaiKey by remember { mutableStateOf(settings.zaiApiKey) }
    var zaiUrl by remember { mutableStateOf(settings.zaiQuotaUrl) }

    val valid = queueUrl.isNotBlank() && queueKey.isNotBlank()

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
    }
}
