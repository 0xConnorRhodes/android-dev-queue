package com.connor.devqueuemanager

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.connor.devqueuemanager.data.QueueRepository
import com.connor.devqueuemanager.data.SettingsStore

class QueueApp : Application() {
    val settingsStore: SettingsStore by lazy { SettingsStore(this) }
    val repo: QueueRepository by lazy { QueueRepository(this, settingsStore) }

    companion object {
        /** True while any activity is started. The queue watcher
         *  skips posting notifications then: the change is already
         *  on screen. */
        @Volatile var inForeground: Boolean = false

        fun get(context: Context): QueueApp = context.applicationContext as QueueApp
    }

    override fun onCreate() {
        super.onCreate()
        // Debug builds only: flag main-thread disk IO in logcat
        // (StrictMode) - the cold-start e2e scenario asserts on these.
        // See the shared cold-start-main-thread-io.md.
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
            )
            android.os.StrictMode.setVmPolicy(
                android.os.StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build()
            )
        }
        // One refresh path for "show fresh data whenever the app is in
        // front": ProcessLifecycleOwner.onStart fires on cold start AND on
        // every warm foregrounding (launcher icon, Recents, back from
        // another app). The screen meanwhile renders the cached state
        // immediately (repository initial state), so the queue is visible
        // before the fetch answers. No polling timer, foreground and
        // manual refreshes are the only fetch triggers; the GLM quota is
        // fetched on exactly the same triggers, once each (sparse by
        // design: the endpoint is undocumented).
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                inForeground = true
                // Queue state + GLM quota, one fetch each per trigger.
                repo.refreshAll()
            }

            override fun onStop(owner: LifecycleOwner) {
                inForeground = false
            }
        })
    }

}
