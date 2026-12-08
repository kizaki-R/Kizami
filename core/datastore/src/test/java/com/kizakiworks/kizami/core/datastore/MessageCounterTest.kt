package com.kizakiworks.kizami.core.datastore

import com.kizakiworks.kizami.core.model.ProviderId
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageCounterTest {

    private val start: Instant = Instant.parse("2026-07-28T09:00:00Z")

    private fun counter(count: Int, cap: Int = 160, window: Duration = Duration.ofHours(3)) =
        MessageCounter(ProviderId.CHATGPT, count, start, cap, window)

    @Test
    fun `percentage is count over cap`() {
        assertEquals(50f, counter(80).utilizationPct, 0.01f)
        assertEquals(0f, counter(0).utilizationPct, 0.01f)
    }

    @Test
    fun `going over the cap clamps at a hundred instead of reporting 130 percent`() {
        assertEquals(100f, counter(208).utilizationPct, 0.01f)
    }

    @Test
    fun `a zero cap does not divide by zero`() {
        assertEquals(0f, counter(5, cap = 0).utilizationPct, 0.01f)
    }

    @Test
    fun `the window expires exactly at its end, not a tick later`() {
        val c = counter(10)
        assertEquals(start.plus(Duration.ofHours(3)), c.resetsAt)
        assertFalse(c.isExpired(start.plus(Duration.ofHours(2).plusMinutes(59))))
        assertTrue(c.isExpired(start.plus(Duration.ofHours(3))))
    }

    @Test
    fun `chatgpt defaults match the documented reference numbers`() {
        val defaults = CounterDefaults.of(ProviderId.CHATGPT)
        assertEquals(160, defaults.cap)
        assertEquals(Duration.ofHours(3), defaults.window)
    }
}
