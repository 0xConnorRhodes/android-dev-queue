package com.connor.devqueuemanager

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.connor.devqueuemanager.data.QueueRepository

class QueueApp : Application() {
    val repo: QueueRepository by lazy { QueueRepository(this) }

    override fun onCreate() {
        super.onCreate()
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
                // Queue state + GLM quota, one fetch each per trigger.
                repo.refreshAll()
            }
        })
    }

    companion object {
        fun get(app: Application): QueueApp = app as QueueApp
    }
}
