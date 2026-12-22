package com.kizakiworks.kizami.connector.codex

import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexUsageParserTest {

    private val fetchedAt: Instant = Instant.parse("2026-07-28T10:00:00Z")

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    @Test
    fun `reads the shape the live endpoint actually returns`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage.json"), fetchedAt))
        assertEquals(3, snapshots.size)

        val session = snapshots.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(43.2f, session.utilizationPct!!, 0.01f)
        // reset_at 是 epoch 秒,不是「還剩幾秒」
        assertEquals(Instant.parse("2026-07-28T12:00:00Z"), session.resetsAt)

        val weekly = snapshots.single { it.windowType == WindowType.WEEKLY }
        assertEquals(11.8f, weekly.utilizationPct!!, 0.01f)
        assertEquals(Instant.parse("2026-08-01T00:00:00Z"), weekly.resetsAt)
    }

    @Test
    fun `the credit balance rides along as its own snapshot`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage.json"), fetchedAt))

        val balance = snapshots.single { it.windowType == WindowType.BALANCE }
        assertEquals(12.5, balance.remaining!!, 0.001)
        assertEquals(UsageUnit.CURRENCY, balance.unit)
        assertEquals("USD", balance.currency)
        // 餘額沒有「用掉幾成」可言
        assertNull(balance.utilizationPct)
    }

    @Test
    fun `an account without credits simply has no balance snapshot`() {
        val body = """{"rate_limit":{"primary_window":{"used_percent":43.2}}}"""

        val snapshots = checkNotNull(CodexUsageParser.parse(body, fetchedAt))

        assertEquals(1, snapshots.size)
        assertEquals(WindowType.FIVE_HOUR, snapshots.single().windowType)
    }

    @Test
    fun `still reads the old rate_limits shape, and still lets length overrule the label`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage_legacy.json"), fetchedAt))
        assertEquals(2, snapshots.size)

        // 這份的 primary 帶的是一週的長度,就得算週限——排第一不代表它是 5 小時窗口
        val weekly = snapshots.single { it.windowType == WindowType.WEEKLY }
        assertEquals(11.8f, weekly.utilizationPct!!, 0.01f)

        val session = snapshots.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(43.2f, session.utilizationPct!!, 0.01f)
        assertEquals(fetchedAt.plusSeconds(7200), session.resetsAt)
    }

    /** openai/codex 原始碼裡 rate_limit_window_snapshot 的四個欄位。 */
    private fun officialWindow(seconds: Long, resetAfter: Long = 100, resetAt: Long = 1785247200) =
        """{"rate_limit":{"primary_window":{"used_percent":10,"limit_window_seconds":$seconds,""" +
            """"reset_after_seconds":$resetAfter,"reset_at":$resetAt}}}"""

    @Test
    fun `limit_window_seconds decides the window even in the primary slot`() {
        mapOf(
            18_000L to WindowType.FIVE_HOUR,
            604_800L to WindowType.WEEKLY,
            2_592_000L to WindowType.MONTHLY
        ).forEach { (seconds, expected) ->
            val snapshots = checkNotNull(CodexUsageParser.parse(officialWindow(seconds), fetchedAt))
            assertEquals("seconds=$seconds", expected, snapshots.single().windowType)
        }
    }

    @Test
    fun `the absolute reset time wins, so polling twice gives the same instant`() {
        val first = checkNotNull(CodexUsageParser.parse(officialWindow(18_000, resetAfter = 7200), fetchedAt))
        val later = fetchedAt.plusMillis(900_700)
        val second = checkNotNull(CodexUsageParser.parse(officialWindow(18_000, resetAfter = 6300), later))

        assertEquals(Instant.ofEpochSecond(1785247200), first.single().resetsAt)
        assertEquals(first.single().resetsAt, second.single().resetsAt)
    }

    @Test
    fun `a window that has not started has no reset time, a used one does`() {
        fun resetOf(percent: Double, after: Long) = checkNotNull(
            CodexUsageParser.parse(
                officialWindow(18_000, resetAfter = after).replace("\"used_percent\":10", "\"used_percent\":$percent"),
                fetchedAt
            )
        ).single().resetsAt

        assertNull(resetOf(percent = 0.0, after = 18_000))
        // 剛開始用、或開了頭但還沒算到 1% 的窗口,重置時刻是真的
        assertEquals(Instant.ofEpochSecond(1785247200), resetOf(percent = 1.0, after = 18_000))
        assertEquals(Instant.ofEpochSecond(1785247200), resetOf(percent = 0.0, after = 17_000))
    }

    @Test
    fun `an absurd reset value means no reset time, never an exception`() {
        listOf(
            """"reset_after_seconds":1e18""",
            """"reset_at":-1""",
            """"reset_at":"not a date""" + "\""
        ).forEach { field ->
            val body = """{"rate_limit":{"primary_window":{"used_percent":10,$field}}}"""
            assertNull(field, checkNotNull(CodexUsageParser.parse(body, fetchedAt)).single().resetsAt)
        }
    }

    @Test
    fun `handles a flat payload with counts and fractions`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage_flat.json"), fetchedAt))
        assertEquals(2, snapshots.size)

        // used/limit → 自己算;沒有 window_minutes 時 primary 當 5 小時窗口
        val session = snapshots.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(60f, session.utilizationPct!!, 0.1f)
        assertNull(session.resetsAt)

        // usage_percent 沒有實機佐證,0.62 這種值仍當比例讀
        val weekly = snapshots.single { it.windowType == WindowType.WEEKLY }
        assertEquals(62f, weekly.utilizationPct!!, 0.1f)
    }

    @Test
    fun `a used_percent below one is a real percentage, not a fraction`() {
        val body = """{"rate_limit":{"primary_window":{"used_percent":0.4}}}"""

        val snapshots = checkNotNull(CodexUsageParser.parse(body, fetchedAt))

        // 把剛開始用的人畫成 40% 比沒有數字更糟
        assertEquals(0.4f, snapshots.single().utilizationPct!!, 0.001f)
    }

    @Test
    fun `stamps the plan type from the payload onto every snapshot`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage.json"), fetchedAt))

        // 下游只取 firstNotNullOfOrNull,而誰排第一會隨端點回了哪些窗口而變,所以每一筆都要有
        assertTrue(snapshots.all { it.planName == "Plus" })
        // 方案名不能影響窗口身分,否則換方案的那天歷史圖會斷成兩條
        assertEquals(3, snapshots.map { it.windowKey }.toSet().size)
        assertTrue(snapshots.none { "Plus" in it.windowKey })
    }

    @Test
    fun `also reads the plan under its other spellings`() {
        listOf("plan_type", "planType", "plan").forEach { key ->
            val body = """{"$key":"pro","rate_limit":{"primary_window":{"used_percent":10}}}"""
            val snapshots = checkNotNull(CodexUsageParser.parse(body, fetchedAt))
            assertEquals("plan=$key", "Pro", snapshots.single().planName)
        }
    }

    @Test
    fun `an account whose payload has no plan simply has no plan name`() {
        val snapshots = checkNotNull(CodexUsageParser.parse(fixture("codex_usage_flat.json"), fetchedAt))
        assertTrue(snapshots.all { it.planName == null })

        // 空字串、只有空白、字面上的 "null"、真的 null、根本不是字串——都不是方案名
        listOf("\"\"", "\"   \"", "\"null\"", "null", "{}", "[]").forEach { raw ->
            val body = """{"plan_type":$raw,"rate_limit":{"primary_window":{"used_percent":10}}}"""
            assertNull("plan_type=$raw", CodexUsageParser.parse(body, fetchedAt)?.single()?.planName)
        }
    }

    @Test
    fun `title-cases the plan the way the provider writes it on its own site`() {
        assertEquals("Plus", CodexUsageParser.prettyPlanName("plus"))
        assertEquals("Pro", CodexUsageParser.prettyPlanName("pro"))
        // 沒實機看過的等級也要能原樣露出來,認不得就變 null 比沒有方案名更糟
        assertEquals("Business", CodexUsageParser.prettyPlanName("BUSINESS"))
        assertEquals("Team Legacy", CodexUsageParser.prettyPlanName("team_legacy"))
        assertEquals("Plus", CodexUsageParser.prettyPlanName("  plus "))
        assertNull(CodexUsageParser.prettyPlanName(null))
        assertNull(CodexUsageParser.prettyPlanName("   "))
    }

    @Test
    fun `returns null when the endpoint stops looking like itself`() {
        assertNull(CodexUsageParser.parse(fixture("codex_usage_renamed.json"), fetchedAt))
        assertNull(CodexUsageParser.parse("""{"detail":"Unauthorized"}""", fetchedAt))
        assertNull(CodexUsageParser.parse("<html>login</html>", fetchedAt))
    }
}
