package com.kizakiworks.kizami.feature.detail

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistorySeriesTest {

    private val now: Instant = Instant.parse("2026-10-22T10:00:00Z")
    private val poll: Duration = Duration.ofMinutes(30)

    private fun snap(provider: ProviderId, type: WindowType, scope: String? = null) = UsageSnapshot(
        provider = provider,
        windowType = type,
        scope = scope,
        utilizationPct = 10f,
        fetchedAt = now,
        source = DataSource.AUTO
    )

    // Claude 的窗口清單:5 小時是 primary;Opus 週限排在前面,確認不會被誤選
    private val claudeWindows = listOf(
        snap(ProviderId.CLAUDE, WindowType.WEEKLY, scope = "opus"),
        snap(ProviderId.CLAUDE, WindowType.FIVE_HOUR),
        snap(ProviderId.CLAUDE, WindowType.WEEKLY)
    )

    @Test
    fun `day range keeps the primary five hour window`() {
        val primary = snap(ProviderId.CLAUDE, WindowType.FIVE_HOUR)
        assertEquals(
            "claude/FIVE_HOUR",
            selectHistoryWindowKey(HistoryRange.DAY, primary, claudeWindows)
        )
    }

    @Test
    fun `week and month ranges switch to the unscoped weekly window`() {
        val primary = snap(ProviderId.CLAUDE, WindowType.FIVE_HOUR)
        assertEquals("claude/WEEKLY", selectHistoryWindowKey(HistoryRange.WEEK, primary, claudeWindows))
        assertEquals("claude/WEEKLY", selectHistoryWindowKey(HistoryRange.MONTH, primary, claudeWindows))
    }

    @Test
    fun `chatgpt follows the same rule as claude`() {
        val windows = listOf(
            snap(ProviderId.CHATGPT, WindowType.FIVE_HOUR),
            snap(ProviderId.CHATGPT, WindowType.WEEKLY)
        )
        val primary = windows.first()
        assertEquals("chatgpt/FIVE_HOUR", selectHistoryWindowKey(HistoryRange.DAY, primary, windows))
        assertEquals("chatgpt/WEEKLY", selectHistoryWindowKey(HistoryRange.WEEK, primary, windows))
    }

    @Test
    fun `grok has only a weekly window so every range resolves to it`() {
        val weekly = snap(ProviderId.GROK, WindowType.WEEKLY)
        val windows = listOf(weekly)
        assertEquals("grok/WEEKLY", selectHistoryWindowKey(HistoryRange.DAY, weekly, windows))
        assertEquals("grok/WEEKLY", selectHistoryWindowKey(HistoryRange.WEEK, weekly, windows))
        assertEquals("grok/WEEKLY", selectHistoryWindowKey(HistoryRange.MONTH, weekly, windows))
    }

    @Test
    fun `a scoped weekly window is never picked for week or month`() {
        val primary = snap(ProviderId.CLAUDE, WindowType.FIVE_HOUR)
        val onlyOpus = listOf(primary, snap(ProviderId.CLAUDE, WindowType.WEEKLY, scope = "opus"))
        // 沒有不帶 scope 的週限時退回 primary,而不是拿 Opus 的週限充數
        assertEquals("claude/FIVE_HOUR", selectHistoryWindowKey(HistoryRange.WEEK, primary, onlyOpus))
    }

    @Test
    fun `without a weekly window week and month fall back to primary`() {
        val primary = snap(ProviderId.CLAUDE, WindowType.FIVE_HOUR)
        assertEquals(
            "claude/FIVE_HOUR",
            selectHistoryWindowKey(HistoryRange.MONTH, primary, listOf(primary))
        )
    }

    @Test
    fun `no primary means no filter`() {
        assertNull(selectHistoryWindowKey(HistoryRange.WEEK, null, emptyList()))
        assertNull(selectHistoryWindowKey(HistoryRange.DAY, null, claudeWindows))
    }

    @Test
    fun `coverage is null when the series spans the whole range`() {
        val earliest = now.minus(Duration.ofDays(8))
        assertNull(historyCoverage(HistoryRange.WEEK, earliest, now, poll))
    }

    @Test
    fun `coverage reports the real span when the series is short`() {
        val earliest = now.minus(Duration.ofDays(3))
        assertEquals(
            Duration.ofDays(3),
            historyCoverage(HistoryRange.MONTH, earliest, now, poll)
        )
    }

    @Test
    fun `a shortfall within two poll intervals is normal jitter and not reported`() {
        // 7 天範圍只差 1 小時(< 2 × 30 分鐘 = 1 小時 → 不超過門檻),不算不足
        val earliest = now.minus(Duration.ofDays(7)).plus(Duration.ofMinutes(30))
        assertNull(historyCoverage(HistoryRange.WEEK, earliest, now, poll))
    }

    @Test
    fun `no points means no coverage claim`() {
        assertNull(historyCoverage(HistoryRange.DAY, null, now, poll))
    }

    @Test
    fun `points sit where they happened, so a gap in the data shows as a gap`() {
        val times = listOf(24L, 23L, 6L, 0L).map { now.minus(Duration.ofHours(it)) }
        val positions = historyPositions(times, Duration.ofHours(24), now)
        listOf(0f, 1f / 24, 18f / 24, 1f).forEachIndexed { i, expected -> assertEquals(expected, positions[i], 0.001f) }
    }

    @Test
    fun `positions stay on the axis for out of range times and a zero span`() {
        val times = listOf(now.minus(Duration.ofDays(9)), now.plus(Duration.ofMinutes(5)))
        assertEquals(listOf(0f, 1f), historyPositions(times, Duration.ofDays(7), now))
        assertEquals(listOf(1f), historyPositions(listOf(now), Duration.ZERO, now))
    }
}
