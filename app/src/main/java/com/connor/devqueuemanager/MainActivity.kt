package com.connor.devqueuemanager

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.content.ContextWrapper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.connor.devqueuemanager.notify.SessionNotifier
import com.connor.devqueuemanager.notify.PushRegistrar
import com.connor.devqueuemanager.ui.QueueScreen
import com.connor.devqueuemanager.ui.QueueViewModel
import com.connor.devqueuemanager.ui.theme.DevQueueTheme

class MainActivity : ComponentActivity() {

    /** A settings bundle (application/json) opened from outside (the
     * synced settings folder): the app opens the settings form with
     * the file preloaded for the one approval tap. */
    private var pendingImportUri by androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge with transparent system bars; the ICON appearance is
        // switched with the theme below (SideEffect), so it follows the
        // system theme and re-applies on every recreation (fold/unfold) and
        // every theme flip. Never SystemBarStyle.auto() alone: the app's
        // scheme and the icon color must be switched by the SAME signal
        // (a white-on-white bug came from auto() over a pinned light theme).
        enableEdgeToEdge()
        // The permission prompt follows the toggle: notifications are
        // off by default, so a fresh install asks only after the
        // toggle goes on (here, or right in the Settings form).
        if (QueueApp.get(application).settingsStore.notifyEnabled.value) {
            requestNotificationPermission()
        }
        // Session-event notifications arrive by UnifiedPush (the
        // ntfy distributor holds the connection): no foreground
        // service, no persistent notification. Both self-gate on
        // the toggle, so neither runs while notifications are off.
        PushRegistrar.register(this)
        PushRegistrar.shipSavedEndpoint(this)
        handleSessionIntent(intent)
        captureImportIntent(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            DevQueueTheme(darkTheme = dark) {
                val view = LocalView.current
                if (!view.isInEditMode) {
                    SideEffect {
                        val window = view.findActivity()?.window ?: return@SideEffect
                        val controller = WindowCompat.getInsetsController(window, view)
                        controller.isAppearanceLightStatusBars = !dark
                        controller.isAppearanceLightNavigationBars = !dark
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val vm: QueueViewModel = viewModel()
                    val app = QueueApp.get(application)
                    val settings = app.settingsStore.settings.collectAsStateWithLifecycle().value
                    val notifyEnabled = app.settingsStore.notifyEnabled
                        .collectAsStateWithLifecycle().value
                    QueueScreen(
                        ui = vm.ui.collectAsStateWithLifecycle().value,
                        quota = vm.quota.collectAsStateWithLifecycle().value,
                        errors = vm.errors,
                        messages = vm.messages,
                        models = vm.models.collectAsStateWithLifecycle().value,
                        actions = vm,
                        openSessionId = vm.pendingDetail.collectAsStateWithLifecycle().value,
                        onOpenSessionConsumed = vm::clearPendingDetail,
                        settings = settings,
                        onSaveSettings = { app.repo.saveSettings(it) },
                        onTestConnection = { app.repo.testConnection(it) },
                        pendingImportUri = pendingImportUri,
                        settingsStore = app.settingsStore,
                        notifyEnabled = notifyEnabled,
                        onSetNotifyEnabled = { enabled ->
                            if (enabled) requestNotificationPermission()
                            PushRegistrar.setNotificationsEnabled(this@MainActivity, enabled)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSessionIntent(intent)
        captureImportIntent(intent)
    }

    /** A settings bundle opened from the synced settings folder (a
     *  VIEW intent for a JSON file): park it for the settings form,
     *  which offers the one approval tap. */
    private fun captureImportIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW && intent.type == "application/json") {
            intent.data?.let { pendingImportUri = it.toString() }
        }
    }



    /** A session-event notification tap carries the session id;
     *  hand it to the repository so the screen opens that session's
     *  detail. Runs on cold start (onCreate) and on every warm tap
     *  (onNewIntent, singleTask). */
    private fun handleSessionIntent(intent: Intent?) {
        val id = intent?.getStringExtra(SessionNotifier.EXTRA_SESSION_ID)
            ?.takeIf { it.isNotEmpty() } ?: return
        QueueApp.get(application).repo.openSession(id)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }

    private fun android.view.View.findActivity(): Activity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}
