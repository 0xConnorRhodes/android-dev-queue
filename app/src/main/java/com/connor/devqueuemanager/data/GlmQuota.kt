package com.connor.devqueuemanager.data

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** the user's GLM token usage for the 5-hour coding-plan window. */
data class GlmQuota(
    /** Percent USED, straight from the API row's percentage, rounded for
     *  display only (never inverted). */
    val usedPercent: Int,
    /** Epoch ms of the window reset, when the API provides it. */
    val nextResetEpochMs: Long?,
)

/** The 5-hour row is missing from the response, an error state, never 0%/100%. */
class GlmQuotaException(message: String) : Exception(message)

object GlmQuotaParser {
    // the server-side formatter: "%a %b %-d, %-I:%M %p %Z" in
    // America/Chicago, "Tokens reset at Sun Nov 22, 2:14 PM CST".
    private val fmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE MMM d, h:mm a z", Locale.US)
    private val CHICAGO: ZoneId = ZoneId.of("America/Chicago")

    /** Parse a /api/monitor/usage/quota/limit response body. Throws
     *  [GlmQuotaException] when the 5-hour TOKENS_LIMIT (or CREDIT_LIMIT)
     *  row is absent, weekly rows (unit 6) don't count. */
    fun parse(json: String): GlmQuota {
        val data = JSONObject(json).optJSONObject("data")
            ?: throw GlmQuotaException("quota response has no data object")
        val limits = data.optJSONArray("limits")
            ?: throw GlmQuotaException("quota response has no limits array")
        for (i in 0 until limits.length()) {
            val row = limits.optJSONObject(i) ?: continue
            val type = row.optString("type", "")
            val isWindow = (type == "TOKENS_LIMIT" || type == "CREDIT_LIMIT") &&
                row.optInt("unit", -1) == 3 && row.optInt("number", -1) == 5
            if (!isWindow) continue
            val usedRaw = row.optDouble("percentage", Double.NaN)
            if (usedRaw.isNaN()) {
                throw GlmQuotaException("quota row has no percentage")
            }
            val used = Math.round(usedRaw).toInt()
            val reset = when (val t = row.opt("nextResetTime")) {
                is Long -> t
                is Int -> t.toLong()
                is Number -> t.toLong()
                else -> null
            }
            return GlmQuota(usedPercent = used, nextResetEpochMs = reset)
        }
        throw GlmQuotaException(
            "no 5-hour TOKENS_LIMIT row in quota response (unit 3, number 5)")
    }

    /** the server-side formatter's format, America/Chicago. */
    fun formatReset(epochMs: Long): String =
        "Tokens reset at " + fmt.format(Instant.ofEpochMilli(epochMs).atZone(CHICAGO))
}
