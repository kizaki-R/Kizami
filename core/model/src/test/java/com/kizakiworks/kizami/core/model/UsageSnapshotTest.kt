package com.kizakiworks.kizami.core.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageSnapshotTest {

    private val now: Instant = Instant.parse("2026-07-28T12:00:00Z")

    private fun snapshot(
        window: WindowType,
        scope: String? = null,
        pct: Float? = 50f,
        fetchedAt: Instant = now,
        resetsAt: Instant? = null
    ) = UsageSnapshot(
        provider = ProviderId.CLAUDE,
        windowType = window,
        scope = scope,
        utilizationPct = pct,
        resetsAt = resetsAt,
        fetchedAt = fetchedAt,
        source = DataSource.AUTO
    )

    @Test
    fun `per-model scopes get their own window key`() {
        val weekly = snapshot(WindowType.WEEKLY)
        val opus = snapshot(WindowType.WEEKLY, scope = "opus")
        // 撞在一起的話,Opus 週限的歷史會蓋掉整體週限的歷史
        assertNotEquals(weekly.windowKey, opus.windowKey)
        assertEquals("claude/WEEKLY", weekly.windowKey)
        assertEquals("claude/WEEKLY/opus", opus.windowKey)
    }

    @Test
    fun `staleness is two polling intervals, not one`() {
        val interval = Duration.ofMinutes(30)
        assertFalse(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(Duration.ofMinutes(50))).isStale(now, interval))
        assertTrue(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(Duration.ofMinutes(70))).isStale(now, interval))
    }

    @Test
    fun `very stale means more than twenty four hours old`() {
        val day = UsageSnapshot.VERY_STALE_AFTER
        assertEquals(Duration.ofHours(24), day)
        // 剛好 24 小時還不算,要超過才算
        assertFalse(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(day)).isVeryStale(now))
        assertFalse(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(day).plusSeconds(1)).isVeryStale(now))
        assertTrue(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(day).minusSeconds(1)).isVeryStale(now))
    }

    @Test
    fun `a fetch time in the future is never very stale`() {
        // 時鐘被撥回時 fetchedAt 會落在 now 之後,間隔是負的,不能被當成過期
        assertFalse(snapshot(WindowType.FIVE_HOUR, fetchedAt = now.plus(Duration.ofDays(3))).isVeryStale(now))
    }

    @Test
    fun `very staleness is independent of the soft stale check`() {
        // 軟過期(兩個輪詢間隔)與很久沒更新是兩個門檻,不能互相取代
        val interval = Duration.ofMinutes(30)
        val fresh = snapshot(WindowType.FIVE_HOUR, fetchedAt = now.minus(Duration.ofHours(2)))
        assertTrue(fresh.isStale(now, interval))
        assertFalse(fresh.isVeryStale(now))
    }

    @Test
    fun `a reset in the past reports no time remaining`() {
        val past = snapshot(WindowType.FIVE_HOUR, resetsAt = now.minusSeconds(60))
        assertNull(past.timeUntilReset(now))
    }

    @Test
    fun `usage level thresholds match the colour rules`() {
        assertEquals(UsageLevel.HEALTHY, UsageLevel.of(59.9f))
        assertEquals(UsageLevel.WARN, UsageLevel.of(60f))
        assertEquals(UsageLevel.WARN, UsageLevel.of(85f))
        assertEquals(UsageLevel.CRITICAL, UsageLevel.of(85.1f))
        assertEquals(UsageLevel.HEALTHY, UsageLevel.of(null))
    }
}

class ProviderUsageViewTest {

    private val now: Instant = Instant.parse("2026-07-28T12:00:00Z")

    private fun snapshot(window: WindowType, scope: String? = null) = UsageSnapshot(
        provider = ProviderId.CLAUDE,
        windowType = window,
        scope = scope,
        utilizationPct = 10f,
        fetchedAt = now,
        source = DataSource.AUTO
    )

    @Test
    fun `the five hour window wins over the weekly one`() {
        val picked = ProviderUsageView.pickPrimary(
            listOf(snapshot(WindowType.WEEKLY), snapshot(WindowType.FIVE_HOUR))
        )
        assertEquals(WindowType.FIVE_HOUR, picked?.windowType)
    }

    @Test
    fun `per-model windows are never the headline number`() {
        val picked = ProviderUsageView.pickPrimary(
            listOf(snapshot(WindowType.WEEKLY, scope = "opus"), snapshot(WindowType.WEEKLY))
        )
        assertNull(picked?.scope)
    }

    @Test
    fun `balance is the last resort, not the headline`() {
        val picked = ProviderUsageView.pickPrimary(
            listOf(snapshot(WindowType.BALANCE), snapshot(WindowType.MONTHLY))
        )
        assertEquals(WindowType.MONTHLY, picked?.windowType)
    }

    @Test
    fun `an empty list produces no primary instead of throwing`() {
        assertNull(ProviderUsageView.pickPrimary(emptyList()))
    }

    @Test
    fun `scoped windows alone never become the headline`() {
        // Gemini 自己那池不見了、只剩 Claude 池(scope = "claude")時,不能拿它當 Gemini 的主數字
        val picked = ProviderUsageView.pickPrimary(
            listOf(snapshot(WindowType.FIVE_HOUR, scope = "claude"), snapshot(WindowType.WEEKLY, scope = "claude"))
        )
        assertNull(picked)
    }

    @Test
    fun `an unscoped window still wins over scoped ones`() {
        val picked = ProviderUsageView.pickPrimary(
            listOf(snapshot(WindowType.FIVE_HOUR, scope = "claude"), snapshot(WindowType.WEEKLY))
        )
        assertEquals(WindowType.WEEKLY, picked?.windowType)
        assertNull(picked?.scope)
    }
}
