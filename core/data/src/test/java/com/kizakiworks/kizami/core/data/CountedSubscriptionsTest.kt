package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.Subscription
import org.junit.Assert.assertEquals
import org.junit.Test

class CountedSubscriptionsTest {

    private fun sub(provider: ProviderId, enabled: Boolean = true) = Subscription(
        provider = provider,
        planId = "custom",
        planName = "",
        monthlyPriceUsd = 20.0,
        billingDay = null,
        enabled = enabled
    )

    @Test
    fun `only services that are switched on and counted add to the total`() {
        val all = listOf(sub(ProviderId.CLAUDE), sub(ProviderId.CHATGPT, enabled = false), sub(ProviderId.GROK))

        val counted = all.counted(visible = listOf(ProviderId.CLAUDE, ProviderId.CHATGPT))

        assertEquals(listOf(ProviderId.CLAUDE), counted.map { it.provider })
    }

    @Test
    fun `a service blocked by its terms never counts`() {
        assertEquals(emptyList<Subscription>(), listOf(sub(ProviderId.GEMINI)).counted(listOf(ProviderId.GEMINI)))
    }
}
