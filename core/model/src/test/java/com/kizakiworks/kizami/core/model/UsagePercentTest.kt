package com.kizakiworks.kizami.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsagePercentTest {

    @Test
    fun `rounds used first then subtracts so the pair always sums to 100`() {
        assertEquals(57, UsagePercent.used(57.4f))
        assertEquals(43, UsagePercent.left(57.4f))
        assertEquals(58, UsagePercent.used(57.5f))
        assertEquals(42, UsagePercent.left(57.5f))
        listOf(0f, 0.4f, 12.5f, 33.3f, 62.4f, 99.5f, 99.6f, 100f).forEach {
            assertEquals(100, UsagePercent.used(it)!! + UsagePercent.left(it)!!)
        }
    }

    @Test
    fun `edges are zero and one hundred`() {
        assertEquals(0, UsagePercent.used(0f))
        assertEquals(100, UsagePercent.left(0f))
        assertEquals(100, UsagePercent.used(100f))
        assertEquals(0, UsagePercent.left(100f))
    }

    @Test
    fun `unknown stays unknown and never turns into 100 percent left`() {
        assertNull(UsagePercent.used(null))
        assertNull(UsagePercent.left(null))
        assertNull(UsagePercent.left(Float.NaN))
        assertNull(UsagePercent.big(null, UsageDisplay.REMAINING))
        assertNull(UsagePercent.small(null, UsageDisplay.REMAINING))
        assertNull(UsagePercent.arc(null, UsageDisplay.REMAINING))
    }

    @Test
    fun `out of range input is clamped`() {
        assertEquals(100, UsagePercent.used(130f))
        assertEquals(0, UsagePercent.left(130f))
        assertEquals(0, UsagePercent.used(-5f))
        assertEquals(100, UsagePercent.left(-5f))
    }

    @Test
    fun `big and small are opposite faces of the same number`() {
        assertEquals(57, UsagePercent.big(57.4f, UsageDisplay.USED))
        assertEquals(43, UsagePercent.small(57.4f, UsageDisplay.USED))
        assertEquals(43, UsagePercent.big(57.4f, UsageDisplay.REMAINING))
        assertEquals(57, UsagePercent.small(57.4f, UsageDisplay.REMAINING))
    }

    @Test
    fun `the arc follows the main number - an almost full quota is an almost full ring`() {
        assertEquals(97f, UsagePercent.arc(3f, UsageDisplay.REMAINING)!!, 0.001f)
        assertEquals(3f, UsagePercent.arc(3f, UsageDisplay.USED)!!, 0.001f)
        assertEquals(0f, UsagePercent.arc(150f, UsageDisplay.REMAINING)!!, 0.001f)
    }

    @Test
    fun `health level is decided by used usage in either mode`() {
        // 剩 3% 的環雖然畫得很短,警示色仍必須依已用 97% 判成 CRITICAL:
        // 顏色函式只吃已用值,畫面層絕不可以把剩餘值餵給它
        assertEquals(UsageLevel.CRITICAL, UsageLevel.of(97f))
        // 反例:若誤把剩餘值(3)餵進去,會把快用完的額度判成健康——這就是畫面層不准做的事
        assertEquals(UsageLevel.HEALTHY, UsageLevel.of(UsagePercent.left(97f)!!.toFloat()))
    }

    @Test
    fun `stored value parsing is tolerant`() {
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored(null))
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored(""))
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored("SOMETHING_FROM_THE_FUTURE"))
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored("remaining"))
        assertEquals(UsageDisplay.REMAINING, UsageDisplay.fromStored("REMAINING"))
        UsageDisplay.entries.forEach { assertEquals(it, UsageDisplay.fromStored(it.name)) }
    }

    @Test
    fun `infinite values clamp instead of throwing`() {
        assertEquals(100, UsagePercent.used(Float.POSITIVE_INFINITY))
        assertEquals(0, UsagePercent.left(Float.POSITIVE_INFINITY))
        assertEquals(0, UsagePercent.used(Float.NEGATIVE_INFINITY))
        assertEquals(100, UsagePercent.left(Float.NEGATIVE_INFINITY))
        assertNull(UsagePercent.arc(Float.NaN, UsageDisplay.USED))
    }

    @Test
    fun `the arc is continuous and not rounded`() {
        // 環要平順動畫,所以長度保留小數;只有數字才取整
        assertEquals(42.6f, UsagePercent.arc(57.4f, UsageDisplay.REMAINING)!!, 0.001f)
        assertEquals(57.4f, UsagePercent.arc(57.4f, UsageDisplay.USED)!!, 0.001f)
    }
}
