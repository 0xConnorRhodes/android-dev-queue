package com.connor.devqueuemanager

import android.app.NotificationManager
import com.connor.devqueuemanager.notify.PushRegistrar
import com.connor.devqueuemanager.notify.QueuePushService
import com.connor.devqueuemanager.notify.handleSessionPush
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The notifications toggle gate. Off: the one message path runs
 * nothing notification-only (a delivered payload, including the
 * debug PUSH_TEST route, parses nothing and posts nothing), and
 * the off legs drop the saved endpoint while keeping the device id
 * (a later re-register upserts the same device). On: the same
 * payload posts again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushToggleTest {

    private val app: QueueApp
        get() = RuntimeEnvironment.getApplication() as QueueApp

    private fun postedCount(): Int =
        shadowOf(app.getSystemService(NotificationManager::class.java))
            .allNotifications.size

    private fun payload(id: String) =
        """{"kind":"finished","session_id":"$id","title":"Toggle probe"}"""

    @Test
    fun offDropsPayloadsOnPostsThemAgain() {
        app.settingsStore.setNotifyEnabled(true)
        handleSessionPush(app, payload("on-1"))
        assertEquals(1, postedCount())

        app.settingsStore.setNotifyEnabled(false)
        handleSessionPush(app, payload("off-1"))
        handleSessionPush(app, payload("off-2"))
        assertEquals(1, postedCount()) // nothing while off

        app.settingsStore.setNotifyEnabled(true)
        handleSessionPush(app, payload("on-2"))
        assertEquals(2, postedCount()) // alerts restored
    }

    @Test
    fun unregisterDropsTheEndpointKeepsTheDeviceId() {
        val id = QueuePushService.deviceId(app) // stable identity
        app.getSharedPreferences("queue_push", 0).edit()
            .putString("endpoint", "https://ntfy.example/t/e2e").commit()
        // Settings carry no server here, so the unregister's server
        // leg is skipped (nothing to tell) and the test stays local.
        assertTrue(
            app.settingsStore.current().queueBaseUrl.isBlank()
        )

        PushRegistrar.unregister(app)

        assertNull(QueuePushService.savedEndpoint(app))
        assertEquals(id, QueuePushService.deviceId(app))
    }
}
