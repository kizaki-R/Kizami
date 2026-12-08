package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端點回應的實際結構還沒實證過(見 [GeminiEndpoints]),所以這裡測的是
 * **解析器對各種可能形狀的韌性**,而不是某一份標準答案。
 * 每個測試都對應一種真實可能出現的包法。
 */
class GeminiUsageParserTest {

    private val fetchedAt: Instant = Instant.parse("2026-08-07T02:00:00Z")

    @Test
    fun `reads used and limit from a nested quota block`() {
        val body = """
            {"currentTier":{"id":"pro"},
             "quota":{"sessionQuota":{"used":35,"limit":100,"resetTime":"2026-08-07T05:00:00Z"}}}
        """.trimIndent()

        val snapshot = GeminiUsageParser.parse(body, fetchedAt)!!.single()
        assertEquals(ProviderId.GEMINI, snapshot.provider)
        assertEquals(35f, snapshot.utilizationPct)
        assertEquals(100.0, snapshot.total)
        assertEquals(65.0, snapshot.remaining)
        assertEquals(Instant.parse("2026-08-07T05:00:00Z"), snapshot.resetsAt)
    }

    @Test
    fun `tells a weekly window from a session one by where it sits in the tree`() {
        val body = """
            {"limits":{
               "session":{"usedPercent":70,"resetSeconds":1786100000},
               "weekly":{"usedPercent":45,"resetSeconds":1786500000}}}
        """.trimIndent()

        val windows = GeminiUsageParser.parse(body, fetchedAt)!!
        assertEquals(2, windows.size)
        val weekly = windows.single { it.windowType == WindowType.WEEKLY }
        val session = windows.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(45f, weekly.utilizationPct)
        assertEquals(70f, session.utilizationPct)
    }

    @Test
    fun `treats a zero-to-one value with no denominator as a ratio`() {
        val body = """{"usage":{"utilization":0.42}}"""
        assertEquals(42f, GeminiUsageParser.parse(body, fetchedAt)!!.single().utilizationPct)
    }

    @Test
    fun `treats a value above one with no denominator as an already-computed percent`() {
        val body = """{"usage":{"usedPercent":42}}"""
        assertEquals(42f, GeminiUsageParser.parse(body, fetchedAt)!!.single().utilizationPct)
    }

    @Test
    fun `accepts epoch seconds, epoch millis and iso for the reset time`() {
        val seconds = GeminiUsageParser.parse("""{"q":{"used":1,"limit":2,"resetAt":1786100000}}""", fetchedAt)
        val millis = GeminiUsageParser.parse("""{"q":{"used":1,"limit":2,"resetAt":1786100000000}}""", fetchedAt)
        val iso = GeminiUsageParser.parse("""{"q":{"used":1,"limit":2,"resetAt":"2026-08-07T05:33:20Z"}}""", fetchedAt)

        val expected = Instant.ofEpochSecond(1786100000)
        assertEquals(expected, seconds!!.single().resetsAt)
        assertEquals(expected, millis!!.single().resetsAt)
        assertNotNull(iso!!.single().resetsAt)
    }

    @Test
    fun `survives a payload wrapped in arrays`() {
        val body = """{"tiers":[{"name":"pro"},{"weeklyLimit":{"used":10,"total":50}}]}"""
        val windows = GeminiUsageParser.parse(body, fetchedAt)!!
        assertEquals(20f, windows.single().utilizationPct)
        assertEquals(WindowType.WEEKLY, windows.single().windowType)
    }

    @Test
    fun `clamps instead of showing an impossible percentage`() {
        val over = GeminiUsageParser.parse("""{"q":{"used":150,"limit":100}}""", fetchedAt)!!.single()
        assertEquals(100f, over.utilizationPct)
    }

    @Test
    fun `a missing reset time is not a failure`() {
        val snapshot = GeminiUsageParser.parse("""{"q":{"used":5,"limit":10}}""", fetchedAt)!!.single()
        assertEquals(50f, snapshot.utilizationPct)
        assertNull(snapshot.resetsAt)
    }

    @Test
    fun `returns null when nothing in the payload looks like a quota`() {
        // 這些都是「端點活著但回的不是用量」的真實形態,必須跟成功明確分開
        assertNull(GeminiUsageParser.parse("""{"currentTier":{"id":"free"}}""", fetchedAt))
        assertNull(GeminiUsageParser.parse("{}", fetchedAt))
        assertNull(GeminiUsageParser.parse("[]", fetchedAt))
        assertNull(GeminiUsageParser.parse("<html>404</html>", fetchedAt))
        assertNull(GeminiUsageParser.parse("", fetchedAt))
    }

    @Test
    fun `never throws on hostile numbers`() {
        val hostile = listOf(
            """{"q":{"used":1e400,"limit":1e400}}""",
            """{"q":{"used":-5,"limit":0}}""",
            """{"q":{"used":"abc","limit":"def"}}""",
            """{"q":{"used":null,"limit":null}}"""
        )
        hostile.forEach { body ->
            val result = runCatching { GeminiUsageParser.parse(body, fetchedAt) }
            assertTrue("threw on $body", result.isSuccess)
        }
    }
}
