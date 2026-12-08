package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 腳本的跳脫層數,以及用量卡的解析。
 *
 * 為什麼值得測:跳脫錯過一次,而且**失敗的樣子完全不像語法錯誤**
 * ——`evaluateJavascript` 對語法壞掉的腳本只回 `"null"`,一路收斂成「連不上用量端點」,
 * 看起來像網路問題。腳本是純字串、解析是純函式,這兩種錯都該在 JVM 就被擋下來。
 */
class GeminiProbeTest {

    private val script = GeminiProbe.scanScript()
    private val fetchedAt: Instant = Instant.parse("2026-08-10T03:57:00Z")

    @Test
    fun `regex escapes survive as single backslashes`() {
        assertTrue("expected \\d in script", script.contains("""\d"""))
        assertFalse("double-escaped \\\\d would match a literal backslash", script.contains("""\\d"""))
        assertFalse("double-escaped \\\\s is wrong too", script.contains("""\\s"""))
    }

    @Test
    fun `the script is a self-contained expression that cannot throw`() {
        assertTrue(script.trimStart().startsWith("(function"))
        assertTrue(script.contains("JSON.stringify"))
        assertTrue(script.contains("catch"))
    }

    @Test
    fun `walking only ever clicks navigation, never submits anything`() {
        // 點選單是走訪必需的(用量藏在兩層路由後面),但底線是絕不代替使用者操作:
        // 不送表單、不碰輸入框、不觸發任何生成請求(CLAUDE.md §1)
        listOf("submit(", "fetch(", "XMLHttpRequest", "form.", ".value =").forEach {
            assertFalse("probe must not $it", script.contains(it))
        }
        assertTrue("walking needs click()", script.contains(".click()"))
    }

    /** 這段文字是照實際頁面一字一句抄下來的,不是自己捏的。 */
    @Test
    fun `parses the real usage cards from the recorded page`() {
        val cards = listOf(
            "目前用量 ⓘ 已使用 9% 重設時間:上午3:57",
            "每週上限 已使用 1% 重設時間:8月11日 下午3:57"
        )

        val snapshots = checkNotNull(GeminiUsageParser.parseCards(cards, plan = "PRO", fetchedAt = fetchedAt))

        assertEquals(2, snapshots.size)
        val session = snapshots.first { it.windowType == WindowType.FIVE_HOUR }
        val weekly = snapshots.first { it.windowType == WindowType.WEEKLY }
        assertEquals(9f, checkNotNull(session.utilizationPct), 0f)
        assertEquals(1f, checkNotNull(weekly.utilizationPct), 0f)
        assertEquals("Pro", session.planName)
    }

    @Test
    fun `english wording works too since the ui follows the google account language`() {
        val cards = listOf("Current usage used 42% Resets at 3:57 AM", "Weekly limit used 7%")

        val snapshots = checkNotNull(GeminiUsageParser.parseCards(cards, plan = "ULTRA", fetchedAt = fetchedAt))

        assertEquals(42f, checkNotNull(snapshots.first { it.windowType == WindowType.FIVE_HOUR }.utilizationPct), 0f)
        assertEquals(7f, checkNotNull(snapshots.first { it.windowType == WindowType.WEEKLY }.utilizationPct), 0f)
    }

    @Test
    fun `reset time is deliberately left unparsed`() {
        // 「上午3:57」沒有日期也沒有時區,還原成時刻要猜兩件事。
        // 猜錯的話倒數計時會顯示一個錯的時間,那比空白更糟
        val snapshots = checkNotNull(
            GeminiUsageParser.parseCards(listOf("目前用量 已使用 9% 重設時間:上午3:57"), "", fetchedAt)
        )
        assertNull(snapshots.single().resetsAt)
    }

    @Test
    fun `a card without a percentage is not a usage card`() {
        assertNull(GeminiUsageParser.parseCards(listOf("訂閱 AI Ultra 即享 5 倍用量"), "PRO", fetchedAt))
        assertNull(GeminiUsageParser.parseCards(emptyList(), "PRO", fetchedAt))
    }

    @Test
    fun `nested containers do not produce duplicate windows`() {
        // querySelectorAll 會同時選到卡片和它的外層,兩者文字都含同一個百分比
        val cards = listOf("目前用量 已使用 9%", "目前用量 已使用 9% 重設時間:上午3:57")

        val snapshots = checkNotNull(GeminiUsageParser.parseCards(cards, "PRO", fetchedAt))

        assertEquals(1, snapshots.size)
    }
}
