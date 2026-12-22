package com.kizakiworks.kizami.sync

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowIdentityTest {

    private val reset = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()

    @Test
    fun `a reset time that wobbles is still the same window`() {
        assertTrue(isSameWindow(reset, reset))
        assertTrue(isSameWindow(reset, reset + 700))
        // 跨過整分鐘也一樣,單純取整到分鐘會在這裡判錯
        assertTrue(isSameWindow(reset - 1, reset + 1))
    }

    @Test
    fun `a warned window counts as reset once a different one shows up`() {
        val fiveHours = Duration.ofHours(5).toMillis()
        assertFalse(hasReset(warned = reset, current = reset + 700, now = reset - 1))
        assertTrue(hasReset(warned = reset, current = reset + fiveHours, now = reset + 1))
    }

    @Test
    fun `without a reset time only the clock decides`() {
        assertFalse(hasReset(warned = reset, current = 0, now = reset - 1))
        assertTrue(hasReset(warned = reset, current = 0, now = reset + 1))
        // 警告當時就不知道何時重置,之後也無從判斷
        assertFalse(hasReset(warned = 0, current = reset, now = reset + 1))
    }

    @Test
    fun `the next five hour window is a different one`() {
        assertFalse(isSameWindow(reset, reset + Duration.ofHours(5).toMillis()))
    }
}
