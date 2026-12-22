package com.kizakiworks.kizami.core.datastore

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSettingsTest {

    @Test
    fun `intervals offered are 5, 15, 30 and 60 minutes`() {
        assertEquals(listOf(5, 15, 30, 60), SyncInterval.entries.map { it.minutes })
    }

    @Test
    fun `an unknown or legacy manual value falls back to 30 minutes`() {
        assertEquals(SyncInterval.MIN_30, SyncInterval.fromMinutes(0))
        assertEquals(SyncInterval.MIN_30, SyncInterval.fromMinutes(7))
        assertEquals(SyncInterval.MIN_5, SyncInterval.fromMinutes(5))
    }

    @Test
    fun `freshness follows the interval while auto sync is on`() {
        val settings = GaugeSettings(autoSync = true, syncInterval = SyncInterval.MIN_60)
        assertEquals(Duration.ofMinutes(60), settings.freshnessBase)
    }

    @Test
    fun `a short interval does not mark healthy data stale because providers cap how often we poll`() {
        listOf(SyncInterval.MIN_5, SyncInterval.MIN_15).forEach {
            assertEquals(Duration.ofMinutes(20), GaugeSettings(autoSync = true, syncInterval = it).freshnessBase)
        }
    }

    @Test
    fun `freshness is one hour when auto sync is off so nothing is marked stale at once`() {
        val settings = GaugeSettings(autoSync = false, syncInterval = SyncInterval.MIN_5)
        assertEquals(Duration.ofMinutes(60), settings.freshnessBase)
    }

    @Test
    fun `the monitor service runs only when onboarded, auto sync is on and keep alive is on`() {
        val base = GaugeSettings(onboarded = true, autoSync = true, keepAliveService = true)
        assertTrue(base.runsMonitorService)
        assertFalse(base.copy(autoSync = false).runsMonitorService)
        assertFalse(base.copy(keepAliveService = false).runsMonitorService)
        assertFalse(base.copy(onboarded = false).runsMonitorService)
    }
}
