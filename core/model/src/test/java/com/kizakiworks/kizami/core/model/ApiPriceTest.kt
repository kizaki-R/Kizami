package com.kizakiworks.kizami.core.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 日期感知計價。這是最容易靜靜算錯的一塊:價格改了但 app 還在用舊價,
 * 使用者不會發現,只會覺得「划算度」怪怪的。
 */
class ApiPriceTest {

    private val sonnet = ApiPrice(
        vendor = "anthropic",
        modelId = "claude-sonnet-5",
        displayName = "Claude Sonnet 5",
        tiers = listOf(
            ApiPriceTier(LocalDate.parse("2025-01-01"), input = 2.0, cachedInput = 0.2, output = 10.0),
            ApiPriceTier(LocalDate.parse("2026-09-01"), input = 3.0, cachedInput = 0.3, output = 15.0)
        ),
        verifiedAt = LocalDate.parse("2026-07-27")
    )

    @Test
    fun `picks the tier in force on the given day`() {
        assertEquals(2.0, sonnet.tierOn(LocalDate.parse("2026-07-28"))!!.input, 0.0001)
    }

    @Test
    fun `switches on the effective date itself, not the day after`() {
        assertEquals(3.0, sonnet.tierOn(LocalDate.parse("2026-09-01"))!!.input, 0.0001)
        assertEquals(2.0, sonnet.tierOn(LocalDate.parse("2026-08-31"))!!.input, 0.0001)
    }

    @Test
    fun `returns null before any tier is in force`() {
        assertNull(sonnet.tierOn(LocalDate.parse("2024-12-31")))
    }

    @Test
    fun `keeps using the last tier indefinitely`() {
        assertEquals(3.0, sonnet.tierOn(LocalDate.parse("2030-01-01"))!!.input, 0.0001)
    }
}
