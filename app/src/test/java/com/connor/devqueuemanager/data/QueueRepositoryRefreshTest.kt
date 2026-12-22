package com.connor.devqueuemanager.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Regression test for the stale running count (2026-12-22).
 *
 *  The shipped HTTP clients had no overall call timeout, so one
 *  stalled fetch (a TLS handshake that never completed) held the
 *  refresh mutex forever. Every later refresh queued behind it, no
 *  error ever surfaced, and the app kept showing the last cached
 *  counts (2 running) while the backend had moved on (5 running).
 *
 *  This test drives the real repository against two local servers:
 *  first a server that accepts and never answers, then a working
 *  server reporting 5 running sessions. The failed fetch must land
 *  as a Failed state carrying the raw error within the bound, and
 *  the next refresh must replace the stale state with the backend's
 *  5 running sessions. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class QueueRepositoryRefreshTest {

    private fun stateJson(running: Int): String {
        val sessions = (1..running).joinToString(",") { i ->
            """{"id":"r$i","title":"Run $i","env":"host-a",""" +
                """"state":"running","display_section":"running"}"""
        }
        return """{"target":3,"native_target":10,"enabled":true,""" +
            """"queued":[],"running":[$sessions],"failed":[],""" +
            """"finished":[],"reviewed":[],"token_reset":null}"""
    }

    /** A server that accepts connections and never sends a byte. */
    private fun stallServer(): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        try { Thread.sleep(60_000) } catch (_: Exception) {}
                        try { socket.close() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }
        return server
    }

    /** A minimal HTTP server that answers every request with [body]. */
    private fun okServer(body: String): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        try {
                            val reader = socket.getInputStream().bufferedReader()
                            var line = reader.readLine()
                            while (!line.isNullOrEmpty()) line = reader.readLine()
                            val bytes = body.toByteArray(Charsets.UTF_8)
                            val head = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            val out = socket.getOutputStream()
                            out.write(head.toByteArray(Charsets.US_ASCII))
                            out.write(bytes)
                            out.flush()
                        } catch (_: Exception) {
                        } finally {
                            try { socket.close() } catch (_: Exception) {}
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return server
    }

    private fun awaitUi(repo: QueueRepository, timeoutMs: Long,
                        matches: (QueueUiState) -> Boolean): QueueUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val value = repo.ui.value
            if (matches(value)) return value
            Thread.sleep(50)
        }
        return repo.ui.value
    }

    @Test
    fun stalledFetchFailsRawAndNextRefreshShowsBackendCounts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SettingsStore(context)
        val stall = stallServer()
        try {
            store.save(AppSettings(
                queueBaseUrl = "http://127.0.0.1:${stall.localPort}",
                queueApiKey = "k",
            ))
            // A 2 second call timeout keeps the test fast. The
            // production default is 15 seconds.
            val repo = QueueRepository(context, store, callTimeoutSeconds = 2)
            repo.refresh()
            val failed = awaitUi(repo, 15_000) { it is QueueUiState.Failed }
            assertTrue("expected Failed, was $failed", failed is QueueUiState.Failed)
            val message = (failed as QueueUiState.Failed).message
            assertTrue("raw error should name the timeout: $message",
                       message.contains("timeout", ignoreCase = true))

            // The backend now reports 5 running. The next refresh
            // must land them, not stay stuck behind the stalled call
            // or keep serving the stale count.
            val ok = okServer(stateJson(running = 5))
            try {
                store.save(AppSettings(
                    queueBaseUrl = "http://127.0.0.1:${ok.localPort}",
                    queueApiKey = "k",
                ))
                repo.refresh()
                val ready = awaitUi(repo, 15_000) { it is QueueUiState.Ready }
                assertTrue("expected Ready, was $ready", ready is QueueUiState.Ready)
                assertEquals(5, (ready as QueueUiState.Ready).state.running.size)
            } finally {
                ok.close()
            }
        } finally {
            stall.close()
        }
    }
}
