package com.kizakiworks.kizami.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.UsageRefresher
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DashboardUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val providers: List<ProviderUsageView> = emptyList(),
    val monthlyTotalUsd: Double = 0.0,
    val pollInterval: Duration = Duration.ofMinutes(30),
    val onboarded: Boolean = false,
    /** 主數字顯示已用還是剩餘;顏色與門檻不看它(見 UsagePercent / GaugeColors)。 */
    val usageDisplay: UsageDisplay = UsageDisplay.USED,
    val ringMetric: RingMetric = RingMetric.HIGHEST
) {
    val hasProviders: Boolean get() = providers.isNotEmpty()

    /** 有任何一家連線異常時,總覽列要收斂成一句話而不是滿屏紅字。 */
    val unhealthyCount: Int get() = providers.count { it.state.isUnhealthy || it.state.killSwitched }
}

class DashboardViewModel(private val graph: DataGraph, private val registry: ConnectorRegistry, private val refresher: UsageRefresher) :
    ViewModel() {
    private val refreshing = MutableStateFlow(false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<DashboardUiState> =
        combine(
            graph.settings.settings,
            refreshing
        ) { settings, isRefreshing -> settings to isRefreshing }
            .flatMapLatest { (settings, isRefreshing) ->
                combine(
                    graph.usage.observeViews(
                        providers = settings.visibleProviders,
                        tierOf = { registry.automatic(it)?.tier ?: SourceTier.MANUAL },
                        hasAutomatic = registry::hasAutomatic
                    ),
                    graph.subscriptions.observeMonthlyTotalUsd(settings.visibleProviders)
                ) { views, monthly ->
                    DashboardUiState(
                        loading = false,
                        refreshing = isRefreshing,
                        providers = views,
                        monthlyTotalUsd = monthly,
                        pollInterval = settings.freshnessBase,
                        onboarded = settings.onboarded,
                        usageDisplay = settings.usageDisplay,
                        ringMetric = settings.ringMetric
                    )
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                refresher.refreshAll()
            } finally {
                refreshing.value = false
            }
        }
    }

    fun refresh(provider: ProviderId) {
        viewModelScope.launch { refresher.refresh(provider) }
    }

    class Factory(private val graph: DataGraph, private val registry: ConnectorRegistry, private val refresher: UsageRefresher) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = DashboardViewModel(graph, registry, refresher) as T
    }
}
