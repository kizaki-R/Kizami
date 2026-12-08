package com.kizakiworks.kizami.core.model

import java.time.Instant

/** 定價資料的信心水準;low 的在 UI 上要標「參考價」。 */
enum class PriceConfidence {
    HIGH,
    MEDIUM,
    LOW
}

/** 打包在 assets 的方案參考資料(使用者可覆寫)。 */
data class PlanTemplate(
    val provider: ProviderId,
    val planId: String,
    val displayName: String,
    val monthlyUsd: Double,
    val confidence: PriceConfidence,
    val note: String? = null
)

/** 使用者實際登記的訂閱。 */
data class Subscription(
    val provider: ProviderId,
    val planId: String,
    val planName: String,
    val monthlyPriceUsd: Double,
    val billingDay: Int?,
    val currency: String = "USD",
    val enabled: Boolean = true
)

/** API 單價,單位 USD / 1M tokens。 */
data class ApiPriceTier(val effectiveFrom: java.time.LocalDate, val input: Double, val cachedInput: Double?, val output: Double)

data class ApiPrice(
    val vendor: String,
    val modelId: String,
    val displayName: String,
    val tiers: List<ApiPriceTier>,
    val verifiedAt: java.time.LocalDate?
) {
    /** 日期感知計價:取「今日 ≥ effective_from 的最後一筆」。 */
    fun tierOn(date: java.time.LocalDate): ApiPriceTier? =
        tiers.filter { !it.effectiveFrom.isAfter(date) }.maxByOrNull { it.effectiveFrom }
}

/** 一次換算的結果。estimated = true 時 UI 必須標「≈ 估算」。 */
data class EquivalentCost(
    val provider: ProviderId,
    val modelId: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedTokens: Long,
    val usd: Double,
    val estimated: Boolean
)

data class ProviderState(
    val provider: ProviderId,
    val lastSuccessAt: Instant? = null,
    val lastErrorKey: String? = null,
    val consecutiveFailures: Int = 0,
    val killSwitched: Boolean = false,
    val backoffUntil: Instant? = null
) {
    /** 連續失敗 3 次以上才在 UI 上喊「連線異常」,避免一次抖動就嚇人。 */
    val isUnhealthy: Boolean get() = consecutiveFailures >= 3
}

/** 手動記錄的一筆。 */
data class ManualEntry(
    val id: Long = 0,
    val provider: ProviderId,
    val windowType: WindowType,
    val utilizationPct: Float,
    val note: String? = null,
    val resetsAt: Instant? = null,
    val createdAt: Instant
)
