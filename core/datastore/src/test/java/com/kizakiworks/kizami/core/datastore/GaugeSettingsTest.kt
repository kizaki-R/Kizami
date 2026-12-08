package com.kizakiworks.kizami.core.datastore

import com.kizakiworks.kizami.core.model.UsageDisplay
import org.junit.Assert.assertEquals
import org.junit.Test

class GaugeSettingsTest {

    @Test
    fun `display logic defaults to used so existing users see no change`() {
        assertEquals(UsageDisplay.USED, GaugeSettings().usageDisplay)
    }

    @Test
    fun `stored value survives a name round trip and garbage falls back to used`() {
        // SettingsStore 存的是 mode.name、讀的是 fromStored——這兩端的契約
        assertEquals(UsageDisplay.REMAINING, UsageDisplay.fromStored(UsageDisplay.REMAINING.name))
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored("garbage"))
        assertEquals(UsageDisplay.USED, UsageDisplay.fromStored(null))
    }

    @Test
    fun `persisted enum names are frozen`() {
        // DataStore 與備份檔存的是 name;改名 = 使用者的設定被靜默重置回 USED
        assertEquals(listOf("USED", "REMAINING"), UsageDisplay.entries.map { it.name })
    }
}
