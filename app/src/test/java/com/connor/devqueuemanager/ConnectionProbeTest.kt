package com.connor.devqueuemanager

import com.connor.devqueuemanager.data.probeConnectionLines
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Regression tests for the Test connection freeze (2026-12-22).
 *
 *  The shipped probe ran the blocking OkHttp call on the caller's
 *  thread. The settings screen calls it from a Main scope, so the
 *  main thread sat in the TLS handshake until the ANR. These tests
 *  pin the fix at the probe seam: called from a single-threaded
 *  "main" dispatcher, the probe must leave that thread free, must
 *  return within its bound even when the fetch never answers, and
 *  must surface failures as the raw exception text. */
class ConnectionProbeTest {

    @Test
    fun callerThreadStaysFreeWhileProbeRuns() = runBlocking {
        val caller = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val fetchStarted = CountDownLatch(1)
            val releaseFetch = CountDownLatch(1)
            val probe = async(caller) {
                probeConnectionLines(
                    queueProbe = {
                        fetchStarted.countDown()
                        // Block the probe's own thread until released,
                        // the way a stalled TLS handshake blocks.
                        releaseFetch.await(10, TimeUnit.SECONDS)
                        "Queue: OK (5 sessions)"
                    },
                )
            }
            assertTrue(fetchStarted.await(5, TimeUnit.SECONDS))
            // While the fetch is blocked, the caller thread must
            // still run work. If the probe ran inline on the caller
            // thread, this block could not run until the fetch
            // returned and the timeout would fire instead.
            var callerRan = false
            withTimeout(3_000) {
                withContext(caller) { callerRan = true }
            }
            assertTrue(callerRan)
            releaseFetch.countDown()
            assertEquals(listOf("Queue: OK (5 sessions)"), probe.await())
        } finally {
            caller.close()
        }
    }

    @Test
    fun probeFailureSurfacesTheRawError() = runBlocking {
        val lines = probeConnectionLines(
            queueProbe = { throw IOException("raw boom 12345") },
            quotaProbe = { throw IOException("quota raw 678") },
        )
        assertEquals(
            listOf("Queue: raw boom 12345", "Quota: quota raw 678"),
            lines,
        )
    }

    @Test
    fun probeIsBoundedWhenTheFetchNeverAnswers() = runBlocking {
        val startedAt = System.nanoTime()
        val lines = probeConnectionLines(
            timeoutMs = 200,
            queueProbe = {
                Thread.sleep(5_000)
                "Queue: OK (0 sessions)"
            },
        )
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Queue: "))
        assertTrue(lines[0], lines[0].contains("Timed out"))
        assertTrue("probe took ${elapsedMs}ms", elapsedMs < 3_000)
    }
}
