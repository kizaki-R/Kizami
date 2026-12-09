package com.kizakiworks.kizami.core.model

import java.time.Instant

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
