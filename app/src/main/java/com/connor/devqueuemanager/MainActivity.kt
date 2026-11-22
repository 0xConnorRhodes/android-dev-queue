package com.connor.devqueuemanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.connor.devqueuemanager.ui.QueueScreen
import com.connor.devqueuemanager.ui.QueueViewModel
import com.connor.devqueuemanager.ui.theme.DevQueueTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light-only app: pair the theme's light background with DARK status
        // bar icons explicitly. SystemBarStyle.auto() would follow system
        // dark mode and flip the icons to white over the app's still-light
        // background (see the shared status-bar-icon-contrast-
        // edge-to-edge.md). enableEdgeToEdge re-applies on every onCreate,
        // so fold/unfold recreation cannot drop it.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        setContent {
            DevQueueTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val vm: QueueViewModel = viewModel()
                    QueueScreen(
                        ui = vm.ui.collectAsStateWithLifecycle().value,
                        errors = vm.errors,
                        actions = vm,
                    )
                }
            }
        }
    }
}
