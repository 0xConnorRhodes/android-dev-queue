package com.connor.devqueuemanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.devqueuemanager.data.ClearDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClearDiagnosticsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun cleanLog() {
        ClearDiagnostics.file(context).delete()
    }

    @Test
    fun emptyLogSharesThePlaceholder() {
        assertEquals("(no clear events)", ClearDiagnostics.readAll(context))
    }

    @Test
    fun appendAndShareRoundTripKeepsEveryLine() {
        ClearDiagnostics.append(context, "clear finished: closed 292, skipped 0")
        ClearDiagnostics.append(context, "clear failed FAILED: HTTP 500: boom")
        val shared = ClearDiagnostics.readAll(context)
        val lines = shared.lines()
        assertEquals(2, lines.size)
        // Each line is UTC-timestamped, then the event verbatim.
        assertTrue(lines[0].endsWith("clear finished: closed 292, skipped 0"))
        assertTrue(lines[1].endsWith("clear failed FAILED: HTTP 500: boom"))
        assertTrue(Regex("^\\d{4}-\\d{2}-\\d{2}T").containsMatchIn(lines[0]))
    }
}
