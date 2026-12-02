package com.connor.devqueuemanager.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the queue watcher after a reboot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            SessionWatchService.start(context)
        }
    }
}
