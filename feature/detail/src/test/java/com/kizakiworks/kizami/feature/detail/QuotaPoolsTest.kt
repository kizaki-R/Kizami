package com.kizakiworks.kizami.feature.detail

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaPoolsTest {

    private val at: Instant = Instant.parse("2026-10-22T10:00:00Z")

    private fun snap(type: WindowType, scope: String?, pct: Float) = UsageSnapshot(
        provider = ProviderId.GEMINI,
        windowType = type,
        scope = scope,
        utilizationPct = pct,
        fetchedAt = at,
        source = DataSource.AUTO
    )

    private val four = listOf(
        // 故意把 Claude 池排在前面:分組只能看 scope,不能看順序
        snap(WindowType.FIVE_HOUR, "claude", 40f),
        snap(WindowType.WEEKLY, "claude", 0f),
        snap(WindowType.FIVE_HOUR, null, 5f),
        snap(WindowType.WEEKLY, null, 3f)
    )

    @Test
    fun `windows are grouped by scope, never by order - a claude window cannot land in the gemini pool`() {
        val pools = groupQuotaPools(four)

        assertEquals(listOf(QuotaPoolKind.GEMINI, QuotaPoolKind.CLAUDE_GPT), pools.map { it.kind })
        val gemini = pools[0]
        assertEquals(5f, gemini.fiveHour!!.utilizationPct!!, 0.001f)
        assertEquals(3f, gemini.weekly!!.utilizationPct!!, 0.001f)
        val claude = pools[1]
        assertEquals(40f, claude.fiveHour!!.utilizationPct!!, 0.001f)
        assertEquals(0f, claude.weekly!!.utilizationPct!!, 0.001f)
    }

    @Test
    fun `a missing window stays null instead of being filled in`() {
        val pools = groupQuotaPools(listOf(snap(WindowType.FIVE_HOUR, null, 5f)))

        assertEquals(2, pools.size)
        assertEquals(5f, pools[0].fiveHour!!.utilizationPct!!, 0.001f)
        assertNull(pools[0].weekly)
        assertNull(pools[1].fiveHour)
        assertNull(pools[1].weekly)
    }

    @Test
    fun `unknown scopes belong to neither pool, and no data means no pools`() {
        assertTrue(groupQuotaPools(emptyList()).isEmpty())
        assertTrue(groupQuotaPools(listOf(snap(WindowType.WEEKLY, "opus", 10f))).isEmpty())
    }

    @Test
    fun `pool rows take their left value from the shared conversion`() {
        assertEquals(95, UsagePercent.left(5f))
        assertEquals(97, UsagePercent.left(2.7f))
        assertEquals(100, UsagePercent.left(0f))
        assertEquals(0, UsagePercent.left(100f))
        assertNull(UsagePercent.left(null))
    }

    @Test
    fun `only the gemini detail state exposes pools`() {
        val gemini = DetailUiState(provider = ProviderId.GEMINI, state = ProviderState(ProviderId.GEMINI), windows = four)
        assertEquals(2, gemini.quotaPools.size)

        val claude = DetailUiState(provider = ProviderId.CLAUDE, state = ProviderState(ProviderId.CLAUDE), windows = four)
        assertTrue(claude.quotaPools.isEmpty())
    }
}
