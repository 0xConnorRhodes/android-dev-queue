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
        // before the fetch answers. No polling timer, foreground, manual,
        // and post-action reloads are the only refresh triggers.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repo.refresh()
            }
        })
    }

    companion object {
        fun get(app: Application): QueueApp = app as QueueApp
    }
}
