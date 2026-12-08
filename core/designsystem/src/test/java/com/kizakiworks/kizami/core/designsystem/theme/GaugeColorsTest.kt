package com.kizakiworks.kizami.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「顯示邏輯」的安全契約:顏色與門檻永遠由**已用**值決定。
 * 剩餘模式下,畫面上的主數字可能是 3(剩 3%),但那條額度其實用掉 97%,必須是紅的。
 */
class GaugeColorsTest {

    private val c = gaugeColors(amoled = false)
    private val brand = Color(0xFFF4A57F)

    @Test
    fun `thresholds sit at 60 and 85 on the used value`() {
        assertEquals(c.textPrimary, c.percentColor(59.9f))
        assertEquals(c.warn, c.percentColor(60f))
        assertEquals(c.warn, c.percentColor(85f))
        assertEquals(c.critical, c.percentColor(85.1f))

        assertEquals(c.ok, c.dot(59.9f))
        assertEquals(c.warn, c.dot(60f))
        assertEquals(c.critical, c.dot(85.1f))

        assertEquals(brand, c.levelColor(85f, brand))
        assertEquals(c.critical, c.levelColor(85.1f, brand))

        // 未知值:不上警示色
        assertEquals(c.textPrimary, c.percentColor(null))
        assertEquals(c.textTertiary, c.dot(null))
        assertEquals(brand, c.levelColor(null, brand))
    }

    @Test
    fun `an exhausted quota stays critical whichever number is the big one`() {
        val used = 97f
        UsageDisplay.entries.forEach { mode ->
            // 主數字:USED=97、REMAINING=3;環長度也跟著變,但顏色只吃 used
            val big = UsagePercent.big(used, mode)
            assertEquals("mode=$mode big=$big", c.critical, c.percentColor(used))
            assertEquals("mode=$mode big=$big", c.critical, c.dot(used))
            assertEquals("mode=$mode big=$big", c.critical, c.levelColor(used, brand))
        }
        assertEquals(3f, UsagePercent.arc(used, UsageDisplay.REMAINING)!!, 0.001f)
    }

    @Test
    fun `feeding the left value to a colour function is the bug this contract forbids`() {
        val used = 97f
        val left = UsagePercent.left(used)!!.toFloat()
        assertEquals(c.critical, c.percentColor(used))
        // 反例:若畫面誤把剩餘值餵進去,快用完的額度會被染成健康的白色
        assertEquals(c.textPrimary, c.percentColor(left))
    }
}
