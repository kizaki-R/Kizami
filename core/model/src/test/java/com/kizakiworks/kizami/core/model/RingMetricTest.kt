package com.kizakiworks.kizami.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RingMetricTest {

    private val at: Instant = Instant.parse("2026-12-11T04:00:00Z")

    private fun snap(type: WindowType, pct: Float?, scope: String? = null) = UsageSnapshot(
        provider = ProviderId.CLAUDE,
        windowType = type,
        scope = scope,
        utilizationPct = pct,
        fetchedAt = at,
        source = DataSource.AUTO
    )

    private fun view(primary: UsageSnapshot?, vararg secondary: UsageSnapshot) = ProviderUsageView(
        provider = ProviderId.CLAUDE,
        planName = null,
        primary = primary,
        secondary = secondary.toList(),
        state = ProviderState(ProviderId.CLAUDE),
        tier = SourceTier.SEMI_OFFICIAL,
        connected = true,
        hasAutomaticChannel = true
    )

    private val fiveHour = snap(WindowType.FIVE_HOUR, 30f)
    private val weekly = snap(WindowType.WEEKLY, 12f)
    private val monthly = snap(WindowType.MONTHLY, 50f)

    @Test
    fun `highest picks whichever window is closer to its limit`() {
        assertEquals(WindowType.FIVE_HOUR, view(fiveHour, weekly).ringSnapshot(RingMetric.HIGHEST)?.windowType)
        val heavyWeek = snap(WindowType.WEEKLY, 37f)
        assertEquals(WindowType.WEEKLY, view(fiveHour, heavyWeek).ringSnapshot(RingMetric.HIGHEST)?.windowType)
    }

    @Test
    fun `an explicit window is honoured and falls back to the main one when the provider lacks it`() {
        assertEquals(WindowType.WEEKLY, view(fiveHour, weekly).ringSnapshot(RingMetric.WEEKLY)?.windowType)
        assertEquals(WindowType.FIVE_HOUR, view(fiveHour, weekly).ringSnapshot(RingMetric.FIVE_HOUR)?.windowType)
        // Grok 只有週限額:要 5 小時也只能給週
        assertEquals(WindowType.WEEKLY, view(weekly).ringSnapshot(RingMetric.FIVE_HOUR)?.windowType)
        assertEquals(WindowType.WEEKLY, view(weekly).ringSnapshot(RingMetric.HIGHEST)?.windowType)
    }

    @Test
    fun `monthly never becomes the ring and the weekly beats monthly as the second window`() {
        val v = view(fiveHour, monthly, weekly)
        assertEquals(WindowType.WEEKLY, v.secondaryWindow?.windowType)
        assertEquals(WindowType.FIVE_HOUR, v.ringSnapshot(RingMetric.HIGHEST)?.windowType)
        assertEquals(WindowType.MONTHLY, view(fiveHour, monthly).secondaryWindow?.windowType)
    }

    @Test
    fun `sub scoped windows and the main window type are not offered as the second window`() {
        val opus = snap(WindowType.WEEKLY, 80f, scope = "opus")
        assertNull(view(fiveHour, opus).secondaryWindow)
        assertNull(view(fiveHour, snap(WindowType.FIVE_HOUR, 5f)).secondaryWindow)
    }

    @Test
    fun `a balance provider keeps its main window and no data stays null`() {
        val balance = snap(WindowType.BALANCE, null)
        assertEquals(WindowType.BALANCE, view(balance).ringSnapshot(RingMetric.HIGHEST)?.windowType)
        assertNull(view(null).ringSnapshot(RingMetric.HIGHEST))
    }

    @Test
    fun `a tile lists up to three windows in 5 hour, weekly, monthly order without duplicates or sub scopes`() {
        val v = view(fiveHour, monthly, weekly, snap(WindowType.WEEKLY, 80f, scope = "opus"))
        assertEquals(
            listOf(WindowType.FIVE_HOUR, WindowType.WEEKLY, WindowType.MONTHLY),
            v.tileWindows.map { it.windowType }
        )
        // Grok:只有週限額就一列
        assertEquals(listOf(WindowType.WEEKLY), view(weekly).tileWindows.map { it.windowType })
        // 主窗口是週時,後面只接月
        assertEquals(
            listOf(WindowType.WEEKLY, WindowType.MONTHLY),
            view(weekly, monthly).tileWindows.map { it.windowType }
        )
        assertEquals(emptyList<UsageSnapshot>(), view(null).tileWindows)
    }

    @Test
    fun `stored names are frozen and garbage falls back to highest`() {
        assertEquals(listOf("FIVE_HOUR", "WEEKLY", "HIGHEST"), RingMetric.entries.map { it.name })
        assertEquals(RingMetric.HIGHEST, RingMetric.fromStored("garbage"))
        assertEquals(RingMetric.HIGHEST, RingMetric.fromStored(null))
        assertEquals(RingMetric.WEEKLY, RingMetric.fromStored("WEEKLY"))
    }
}
