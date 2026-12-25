package com.connor.devqueuemanager.data

import android.content.Context
import java.io.File
import java.time.Instant

/** Append-only local log of bulk clear events, one line per event:
 *  "<utc iso> clear <section>: closed N, skipped M (...)" on success
 *  or "<utc iso> clear <section> FAILED: <raw server error>" on
 *  failure. Nothing else is recorded — clear events only, no general
 *  telemetry. The Settings screen's Share diagnostics action sends
 *  the file's text, so a failed clear on the phone leaves evidence
 *  that can be shared back to the server operator. */
object ClearDiagnostics {
    private const val NAME = "clear-events.log"

    fun file(context: Context): File = File(context.filesDir, NAME)

    /** One event, timestamped UTC. A logging failure never breaks the
     *  action it records. */
    fun append(context: Context, line: String) {
        try {
            file(context).appendText("${Instant.now()} $line\n")
        } catch (_: Exception) {
        }
    }

    /** The whole log as shareable text; "(no clear events)" when the
     *  log is missing or empty. */
    fun readAll(context: Context): String = try {
        file(context).takeIf { it.exists() }
            ?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "(no clear events)"
    } catch (_: Exception) {
        "(no clear events)"
    }
}
