package com.connor.devqueuemanager.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Default bound for one connection probe. It sits above the HTTP
 *  clients' call timeout (15 s), so a stalled call normally fails
 *  first with its own raw network error. This timeout is the backstop
 *  that guarantees the probe returns. */
const val CONNECTION_PROBE_TIMEOUT_MS = 20_000L

/** Run the settings connection probes OFF the caller's thread and
 *  return one result line per probe, in probe order.
 *
 *  The probe lambdas are blocking network calls (OkHttp execute()).
 *  Callers invoke this from the main thread (the settings screen's
 *  coroutine scope and the import section's scope both default to
 *  Main), and running the lambdas inline there blocked the main
 *  thread in the TLS handshake until Android killed the app with an
 *  ANR. The whole body therefore runs on Dispatchers.IO, and each
 *  probe is bounded by [timeoutMs]: a probe that overruns returns a
 *  timeout line instead of hanging.
 *
 *  A probe returns its full success line ("Queue: OK (...)"). A
 *  failure becomes "<label>: <raw error>": the exception's own
 *  message, never reworded. A null probe is skipped (the service is
 *  not configured). */
suspend fun probeConnectionLines(
    timeoutMs: Long = CONNECTION_PROBE_TIMEOUT_MS,
    queueProbe: (() -> String)? = null,
    quotaProbe: (() -> String)? = null,
): List<String> = withContext(Dispatchers.IO) {
    val lines = mutableListOf<String>()
    if (queueProbe != null) lines.add(probeLine("Queue", timeoutMs, queueProbe))
    if (quotaProbe != null) lines.add(probeLine("Quota", timeoutMs, quotaProbe))
    lines
}

private fun probeLine(
    label: String,
    timeoutMs: Long,
    fetch: () -> String,
): String {
    // fetch() is a blocking call, so it cannot observe coroutine
    // cancellation: withTimeout around it (or around an async child
    // running it) only delivers the timeout after the blocking call
    // returns on its own, because structured concurrency waits for
    // the child to finish. Bound it with a Future.get timeout
    // instead, which releases the caller at the bound even when the
    // fetch never answers. The fetch runs on a daemon thread and is
    // interrupted on timeout; a fetch that ignores the interrupt
    // (a socket read can) finishes or fails on its own client
    // timeout without holding anyone up.
    val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r).apply { isDaemon = true }
    }
    return try {
        executor.submit(Callable { fetch() }).get(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (e: TimeoutException) {
        "$label: Timed out waiting for $timeoutMs ms"
    } catch (e: ExecutionException) {
        val cause = e.cause ?: e
        "$label: ${cause.message ?: cause.toString()}"
    } catch (e: Exception) {
        "$label: ${e.message ?: e.toString()}"
    } finally {
        executor.shutdownNow()
    }
}
