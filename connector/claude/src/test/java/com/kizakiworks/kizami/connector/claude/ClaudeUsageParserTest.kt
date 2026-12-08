package com.kizakiworks.kizami.connector.claude

import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ClaudeUsageParserTest {

    private val fetchedAt: Instant = Instant.parse("2026-07-27T15:00:00Z")

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    @Test
    fun `parses every known window from a real payload`() {
        val parsed = ClaudeUsageParser.parse(fixture("claude_usage.json"), fetchedAt)
        assertNotNull(parsed)
        checkNotNull(parsed)

        assertEquals(4, parsed.snapshots.size)

        val fiveHour = parsed.snapshots.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(62.4f, fiveHour.utilizationPct!!, 0.01f)
        assertEquals(Instant.parse("2026-07-27T18:00:00Z"), fiveHour.resetsAt)

        val opus = parsed.snapshots.single { it.scope == ClaudeUsageParser.SCOPE_OPUS }
        assertEquals(WindowType.WEEKLY, opus.windowType)
        assertEquals(12f, opus.utilizationPct!!, 0.01f)

        // 整體週限與 per-model 週限必須是不同的 windowKey,否則歷史圖會互相蓋掉
        val keys = parsed.snapshots.map { it.windowKey }.toSet()
        assertEquals(4, keys.size)
    }

    @Test
    fun `reads the subscription type and prettifies it`() {
        val parsed = ClaudeUsageParser.parse(fixture("claude_usage.json"), fetchedAt)
        assertEquals("max_5x", parsed?.subscriptionType)
        assertEquals("Max 5x", ClaudeUsageParser.prettyPlanName(parsed?.subscriptionType))
    }

    @Test
    fun `a subscription type that is not really there never becomes a plan name`() {
        // JSON 的 null 讀出來是字面上的 "null"。放它過去,儀表板上就會出現一個叫「null」的方案,
        // 而且偵測寫進 subscriptions 表之後不會再被覆蓋(見 DetectedPlan 的合併規則)
        listOf("\"\"", "\"   \"", "\"null\"", "null", "{}", "[]").forEach { raw ->
            val body = """{"five_hour":{"utilization":50},"subscriptionType":$raw}"""
            val parsed = ClaudeUsageParser.parse(body, fetchedAt)
            assertEquals("subscriptionType=$raw should still yield the window", 1, parsed?.snapshots?.size)
            assertNull("subscriptionType=$raw", ClaudeUsageParser.prettyPlanName(parsed?.subscriptionType))
        }

        assertNull(ClaudeUsageParser.prettyPlanName(null))
    }

    @Test
    fun `returns null when the endpoint changes shape`() {
        // 一個窗口都認不得 → connector 必須回報 EndpointChanged 而不是假裝成功
        assertNull(ClaudeUsageParser.parse(fixture("claude_usage_renamed.json"), fetchedAt))
    }

    @Test
    fun `returns null for garbage instead of throwing`() {
        assertNull(ClaudeUsageParser.parse("<html>502 Bad Gateway</html>", fetchedAt))
        assertNull(ClaudeUsageParser.parse("", fetchedAt))
    }

    @Test
    fun `accepts a numeric resets_at in both seconds and milliseconds`() {
        val seconds = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":1785000000}}""", fetchedAt)
        assertEquals(Instant.ofEpochSecond(1785000000), seconds?.snapshots?.first()?.resetsAt)

        val millis = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":1785000000000}}""", fetchedAt)
        assertEquals(Instant.ofEpochSecond(1785000000), millis?.snapshots?.first()?.resetsAt)
    }

    @Test
    fun `tolerates a window that lost its resets_at`() {
        val body = """{"five_hour":{"utilization":50}}"""
        val parsed = ClaudeUsageParser.parse(body, fetchedAt)
        assertEquals(1, parsed?.snapshots?.size)
        assertNull(parsed?.snapshots?.first()?.resetsAt)
    }

    @Test
    fun `an out-of-range numeric resets_at drops the instant instead of throwing`() {
        // Instant 有上下界,而秒數是從遠端回應直接拿的;超界只該讓 resetsAt 變 null,
        // 讓整個 parse 炸出去等於背景同步當場掛掉
        val body = """{"five_hour":{"utilization":50,"resets_at":-40000000000000000}}"""
        val parsed = ClaudeUsageParser.parse(body, fetchedAt)
        assertEquals(1, parsed?.snapshots?.size)
        assertNull(parsed?.snapshots?.first()?.resetsAt)
    }

    @Test
    fun `accepts both the Z and the plus-zero-zero form of a reset timestamp`() {
        val expected = Instant.parse("2026-07-27T18:00:00Z")

        val zulu = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":"2026-07-27T18:00:00Z"}}""", fetchedAt)
        assertEquals(expected, zulu?.snapshots?.first()?.resetsAt)

        // 真帳號回過這個寫法,而 Instant.parse 只認 Z——漏掉這條路等於倒數計時整個不見
        val offset =
            ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":"2026-07-27T18:00:00+00:00"}}""", fetchedAt)
        assertEquals(expected, offset?.snapshots?.first()?.resetsAt)
    }

    @Test
    fun `no hostile resets_at value can make the parser throw`() {
        // resets_at 的內容完全由遠端決定。這裡的每個值都曾經是某個 parser 的當機原因:
        // 超界的秒/毫秒、負數、指數寫法、空字串、根本不是日期的字串、數字合法但月日超界
        val hostile = listOf(
            "${Long.MIN_VALUE}",
            "${Long.MAX_VALUE}",
            "-1",
            "0",
            "1e18",
            "\"\"",
            "\"not-a-date\"",
            "\"2026-13-45T99:99:99Z\"",
            "null",
            "[]",
            "{}",
            "true"
        )

        hostile.forEach { raw ->
            val parsed = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":$raw}}""", fetchedAt)
            // 重置時間認不得永遠只是「沒有重置時間」,不是解析失敗
            assertEquals("resets_at=$raw should still yield the window", 1, parsed?.snapshots?.size)
            assertEquals("resets_at=$raw should keep the utilization", 50f, parsed?.snapshots?.first()?.utilizationPct!!, 0.01f)
        }

        // 這些必須明確落成 null:超出 Instant 範圍、或者根本不是時間的寫法
        listOf("${Long.MIN_VALUE}", "1e18", "\"\"", "\"not-a-date\"", "\"2026-13-45T99:99:99Z\"")
            .forEach { raw ->
                val parsed = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":$raw}}""", fetchedAt)
                assertNull("resets_at=$raw should drop the instant", parsed?.snapshots?.first()?.resetsAt)
            }

        // Long.MAX_VALUE 當毫秒解仍落在 Instant 範圍內(西元 292278994 年),所以它會活下來。
        // 這不是漏網之魚:它沒有丟例外,而「幾億年後重置」頂多讓倒數看起來很蠢,不會弄壞任何東西
        val absurd = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":${Long.MAX_VALUE}}}""", fetchedAt)
        assertEquals(Instant.ofEpochMilli(Long.MAX_VALUE), absurd?.snapshots?.first()?.resetsAt)

        // 而落在合法範圍的紀元秒數必須照樣讀出來,別為了容錯把好資料一起丟掉
        val epoch = ClaudeUsageParser.parse("""{"five_hour":{"utilization":50,"resets_at":0}}""", fetchedAt)
        assertEquals(Instant.EPOCH, epoch?.snapshots?.first()?.resetsAt)
    }

    @Test
    fun `extra usage becomes a credit window when both the spend and the cap are known`() {
        val parsed = ClaudeUsageParser.parse(fixture("claude_usage_extra_credits.json"), fetchedAt)
        checkNotNull(parsed)

        val credit = parsed.snapshots.single { it.windowType == WindowType.CREDIT }
        assertEquals(UsageUnit.CREDITS, credit.unit)
        assertEquals(4.25f, credit.utilizationPct!!, 0.01f)
        assertEquals(95.75, credit.remaining!!, 0.001)
        assertEquals(100.0, credit.total!!, 0.001)
        // 窗口本身還是要照常讀到,額外用量只是多一張卡
        assertEquals(2, parsed.snapshots.count { it.windowType != WindowType.CREDIT })

        // 這份 fixture 的 resets_at 是 +00:00 寫法,順帶證明真實 payload 讀得動
        val fiveHour = parsed.snapshots.single { it.windowType == WindowType.FIVE_HOUR }
        assertEquals(Instant.parse("2026-07-27T18:00:00Z"), fiveHour.resetsAt)
    }

    @Test
    fun `extra usage without a cap is skipped rather than guessed`() {
        // used_credits 單獨存在時沒有分母,塞進 remaining 或 total 都會變成假資訊
        val parsed = ClaudeUsageParser.parse(fixture("claude_usage.json"), fetchedAt)
        assertEquals(0, parsed?.snapshots?.count { it.windowType == WindowType.CREDIT })

        val noCap = ClaudeUsageParser.parse(
            """{"five_hour":{"utilization":50},"extra_usage":{"is_enabled":true,"used_credits":4.25}}""",
            fetchedAt
        )
        assertEquals(1, noCap?.snapshots?.size)

        val zeroCap = ClaudeUsageParser.parse(
            """{"five_hour":{"utilization":50},"extra_usage":{"used_credits":0,"monthly_limit":0}}""",
            fetchedAt
        )
        assertEquals(1, zeroCap?.snapshots?.size)
    }

    @Test
    fun `extra usage is also read from the camelCase spelling`() {
        // 同一份回應裡 resets_at 是 snake、subscriptionType 是 camel,所以兩種都得認
        val parsed = ClaudeUsageParser.parse(
            """{"five_hour":{"utilization":50},"extra_usage":{"usedCredits":25,"monthlyLimit":50}}""",
            fetchedAt
        )
        val credit = checkNotNull(parsed).snapshots.single { it.windowType == WindowType.CREDIT }
        assertEquals(50f, credit.utilizationPct!!, 0.01f)
        assertEquals(25.0, credit.remaining!!, 0.001)
    }

    @Test
    fun `a garbled extra_usage never costs us the real windows`() {
        val parsed = ClaudeUsageParser.parse(
            """{"five_hour":{"utilization":50},"extra_usage":"none"}""",
            fetchedAt
        )
        assertEquals(1, parsed?.snapshots?.size)
    }
}
