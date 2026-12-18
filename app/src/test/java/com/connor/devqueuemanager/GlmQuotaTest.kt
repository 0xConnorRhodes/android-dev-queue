package com.connor.devqueuemanager

import com.connor.devqueuemanager.data.GlmQuotaException
import com.connor.devqueuemanager.data.GlmQuotaParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** Parses the Z.ai quota-monitor response shape (data.limits[] with
 *  type/unit/number/percentage/nextResetTime). Robolectric provides the
 *  real org.json implementation (the JVM android.jar stubs throw). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GlmQuotaTest {

    private fun response(tokensRow: String?, weeklyRow: String? = null): String {
        val rows = listOfNotNull(tokensRow, weeklyRow).joinToString(",")
        return """{"data":{"level":"max","limits":[$rows]}}"""
    }

    private val tokens35 = """
        {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":35.0,
         "usage":35,"currentValue":35,"remaining":65,
         "nextResetTime":1795464840000}
    """.trimIndent().replace("\n", " ")

    private val weekly = """
        {"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":10.0,
         "usage":10,"currentValue":10,"remaining":90,
         "nextResetTime":1796000000000}
    """.trimIndent().replace("\n", " ")

    @Test
    fun parsesFiveHourRowUsedAsIs() {
        val q = GlmQuotaParser.parse(response(tokens35))
        assertEquals(35, q.usedPercent) // percentage_used, never inverted
        assertEquals(1795464840000L, q.nextResetEpochMs)
    }

    @Test
    fun weeklyRowAloneIsAnError() {
        try {
            GlmQuotaParser.parse(response(tokensRow = null, weeklyRow = weekly))
            throw AssertionError("expected GlmQuotaException")
        } catch (e: GlmQuotaException) {
            assertTrue(e.message!!.contains("no 5-hour TOKENS_LIMIT row"))
        }
    }

    @Test
    fun missingRowIsAnErrorNotZero() {
        try {
            GlmQuotaParser.parse("""{"data":{"level":"max","limits":[]}}""")
            throw AssertionError("expected GlmQuotaException")
        } catch (e: GlmQuotaException) {
            assertTrue(e.message!!.contains("no 5-hour"))
        }
    }

    @Test
    fun creditLimitRowAccepted() {
        val credit = """
            {"type":"CREDIT_LIMIT","unit":3,"number":5,"percentage":72.4,
             "usage":72.4,"currentValue":72.4,"remaining":27.6,
             "nextResetTime":1795464840000}
        """.trimIndent().replace("\n", " ")
        val q = GlmQuotaParser.parse(response(credit, weekly))
        assertEquals(72, q.usedPercent) // 72.4 rounded, as-is
    }

    @Test
    fun fullyUsedWindowKeepsResetTime() {
        // percentage 100.0 -> 100% used; the reset epoch survives parsing.
        val full = """
            {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":100.0,
             "usage":100,"currentValue":100,"remaining":0,
             "nextResetTime":1795464840000}
        """.trimIndent().replace("\n", " ")
        val q = GlmQuotaParser.parse(response(full))
        assertEquals(100, q.usedPercent)
        assertEquals(1795464840000L, q.nextResetEpochMs)
    }

    @Test
    fun nonNumberNextResetTimeIsNull() {
        val row = """
            {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":1.0,
             "usage":1,"currentValue":1,"remaining":99,"nextResetTime":null}
        """.trimIndent().replace("\n", " ")
        val q = GlmQuotaParser.parse(response(row))
        assertNull(q.nextResetEpochMs)
    }

    @Test
    fun resetFormatsLikeTheWebApp() {
        // 2026-11-22 20:14:00Z == 2:14 PM CST in America/Chicago (CST after
        // the Nov 1 DST end). the server-side formatter's exact shape.
        val epochMs = Instant.parse("2026-11-22T20:14:00Z").toEpochMilli()
        assertEquals(
            "Tokens reset at Sun Nov 22, 2:14 PM CST",
            GlmQuotaParser.formatReset(epochMs),
        )
    }
}
