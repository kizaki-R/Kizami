package com.kizakiworks.kizami.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncGateTest {

    @Test
    fun `wifi only blocks a metered connection and nothing else does`() {
        assertFalse(AutoSyncGate.allows(wifiOnly = true, unmetered = false, batteryLow = false))
        assertTrue(AutoSyncGate.allows(wifiOnly = true, unmetered = true, batteryLow = false))
        assertTrue(AutoSyncGate.allows(wifiOnly = false, unmetered = false, batteryLow = false))
    }

    @Test
    fun `a low battery blocks even on wifi`() {
        assertFalse(AutoSyncGate.allows(wifiOnly = false, unmetered = true, batteryLow = true))
    }

    @Test
    fun `low means at or under fifteen percent and not charging`() {
        assertTrue(AutoSyncGate.isLow(level = 15, scale = 100, charging = false))
        assertFalse(AutoSyncGate.isLow(level = 16, scale = 100, charging = false))
        assertFalse(AutoSyncGate.isLow(level = 5, scale = 100, charging = true))
        // 有些裝置的 scale 不是 100
        assertTrue(AutoSyncGate.isLow(level = 20, scale = 200, charging = false))
    }

    @Test
    fun `an unreadable battery does not stop syncing forever`() {
        assertFalse(AutoSyncGate.isLow(level = -1, scale = -1, charging = false))
    }
}
