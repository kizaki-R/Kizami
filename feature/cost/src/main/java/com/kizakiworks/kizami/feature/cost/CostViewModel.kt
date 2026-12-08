package com.kizakiworks.kizami.feature.cost

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.model.PlanTemplate
import com.kizakiworks.kizami.core.model.PriceConfidence
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.Subscription
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SubscriptionRow(val provider: ProviderId, val subscription: Subscription?, val templates: List<PlanTemplate>) {
    val displayName: String get() = ProviderCatalog.brand(provider).displayName
}

data class CostUiState(
    val monthlyTotalUsd: Double = 0.0,
    val rows: List<SubscriptionRow> = emptyList(),
    val pricingGeneratedAt: String = ""
) {
    val activeCount: Int get() = rows.count { it.subscription?.enabled == true }
}

class CostViewModel(private val graph: DataGraph) : ViewModel() {

    val uiState: StateFlow<CostUiState> = combine(
        graph.subscriptions.observeAll(),
        graph.settings.settings
    ) { subscriptions, settings ->
        val byProvider = subscriptions.associateBy { it.provider }

        // visibleProviders 而不是 providerOrder:在設定關掉的 provider 就是使用者說「我沒有這個」,
        // 讓它繼續出現在方案清單裡等於要他每次都重新忽略一次
        val rows = settings.visibleProviders.map { provider ->
            SubscriptionRow(
                provider = provider,
                subscription = byProvider[provider],
                templates = graph.pricing.plansFor(provider)
            )
        }

        CostUiState(
            // 總額只加畫面上列得出來的那幾筆。清單改成只列 visibleProviders 之後,若總額照舊加總全部訂閱,
            // 被關掉的 provider 會在最上方留下一筆看不到、改不了也刪不掉的金額,而且跟下一行的
            // 「N 個生效中的訂閱」對不起來——一個對不上自己明細的總額,比少算還難讓人相信
            monthlyTotalUsd = rows.mapNotNull { it.subscription }.filter { it.enabled }.sumOf { it.monthlyPriceUsd },
            rows = rows,
            pricingGeneratedAt = graph.pricing.generatedAt
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CostUiState())

    fun choosePlan(provider: ProviderId, template: PlanTemplate) {
        viewModelScope.launch {
            graph.subscriptions.upsert(
                Subscription(
                    provider = provider,
                    planId = template.planId,
                    planName = template.displayName,
                    monthlyPriceUsd = template.monthlyUsd,
                    billingDay = null,
                    enabled = true
                )
            )
        }
    }

    /**
     * 覆寫月費。內建價格表是打包時的靜態快照,碰到區域定價、含稅金額、年繳攤提或團隊席次就會失準,
     * 而這個數字直接決定畫面最上方的總額——與其顯示一個使用者明知是錯的總額,不如讓他改掉。
     * 上限 9,999:再高就不是訂閱而是打錯字了,而錯字會把總額帶進垃圾區間。
     */
    fun setPrice(provider: ProviderId, priceUsd: Double) {
        viewModelScope.launch {
            val existing = graph.subscriptions.all().firstOrNull { it.provider == provider } ?: return@launch
            graph.subscriptions.upsert(existing.copy(monthlyPriceUsd = priceUsd.coerceIn(0.0, 9_999.0)))
        }
    }

    /** null = 不設扣款日。設 31 的方案在短月會自動落在該月最後一天(通知端處理)。 */
    fun setBillingDay(provider: ProviderId, day: Int?) {
        viewModelScope.launch {
            val existing = graph.subscriptions.all().firstOrNull { it.provider == provider } ?: return@launch
            graph.subscriptions.upsert(existing.copy(billingDay = day?.coerceIn(1, 31)))
        }
    }

    fun removePlan(provider: ProviderId) {
        viewModelScope.launch { graph.subscriptions.delete(provider) }
    }

    class Factory(private val graph: DataGraph) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = CostViewModel(graph) as T
    }
}

internal fun PriceConfidence.isLow(): Boolean = this == PriceConfidence.LOW
