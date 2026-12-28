package com.connor.devqueuemanager

import android.app.Notification
import com.connor.devqueuemanager.data.SessionEventKind
import com.connor.devqueuemanager.data.SessionPush
import com.connor.devqueuemanager.notify.SessionNotifier
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The posted notification carries the app's own glyph as its
 * small icon (ic_stat_queue, the monochrome stacked-bars
 * drawable), never a stock system icon.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionNotifierTest {

    @Test
    fun builtNotificationUsesTheAppGlyphSmallIcon() {
        val notification: Notification = SessionNotifier.buildNotification(
            RuntimeEnvironment.getApplication(),
            SessionPush(SessionEventKind.FINISHED, "s1", "Task one"),
        )
        assertEquals(R.drawable.ic_stat_queue, notification.smallIcon.resId)
    }
}
