package com.kizakiworks.kizami.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.api.QuotaDiagnostics
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.UsageRefresher
import com.kizakiworks.kizami.core.datastore.MessageCounter
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryRange(val duration: Duration) {
    DAY(Duration.ofHours(24)),
    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(30))
}

data class DetailUiState(
    val provider: ProviderId,
    val loading: Boolean = true,
    val planName: String? = null,
    val windows: List<UsageSnapshot> = emptyList(),
    val primary: UsageSnapshot? = null,
    val history: List<Float> = emptyList(),
    /** [history] 每一點在時間軸上的位置,見 [historyPositions]。 */
    val historyPositions: List<Float> = emptyList(),
    /** 歷史線目前畫的是哪個窗口(依範圍切換,見 [selectHistoryWindowKey]);標示給使用者看。 */
    val historyWindow: UsageSnapshot? = null,
    /** 歷史實際涵蓋的長度;null = 資料充足,照範圍名稱標示。見 [historyCoverage]。 */
    val historyCoverage: Duration? = null,
    val range: HistoryRange = HistoryRange.WEEK,
    val state: ProviderState,
    val tier: SourceTier = SourceTier.MANUAL,
    val connected: Boolean = false,
    val hasAutomaticChannel: Boolean = false,
    val counter: MessageCounter? = null,
    /** 過期判斷的基準,跟儀表板同一個來源(`SyncInterval.freshnessBase`)。 */
    val pollInterval: Duration = Duration.ofMinutes(30),
    /** 這家的 connector 有沒有診斷資料可給(目前只有 Gemini)。 */
    val supportsDiagnostics: Boolean = false,
    /** 最近一次抓取解析出的 bucket 清單;只在記憶體,行程重啟後是 null。 */
    val diagnostics: QuotaDiagnostics? = null,
    /** 主數字顯示已用還是剩餘;歷史圖、顏色、門檻不看它。 */
    val usageDisplay: UsageDisplay = UsageDisplay.USED
) {
    /** Gemini 的兩個額度池(Gemini 模型 / Claude 與 GPT 模型);其他家與沒資料時為空。 */
    val quotaPools: List<QuotaPool>
        get() = if (provider == ProviderId.GEMINI) groupQuotaPools(windows) else emptyList()

    val isManualOnly: Boolean get() = !hasAutomaticChannel || !connected

    /**
     * 計數器只在**這家目前拿不到自動數字**時出現。
     *
     * 手動記錄用量整個移除了,這是僅存的例外,而且規則從「哪一家」
     * 改成「有沒有數字」:連上了就不該再手動數一個機器已經在算的東西
     * (那只會產生兩個互相矛盾的數字);還沒連上就總得有個退路,
     * 尤其 Gemini 是讀 DOM 的,Google 改版隨時可能失效。
     */
    val showsCounter: Boolean get() = isManualOnly
}

class DetailViewModel(
    private val provider: ProviderId,
    private val graph: DataGraph,
    registry: ConnectorRegistry,
    private val refresher: UsageRefresher,
    private val now: () -> Instant = Instant::now
) : ViewModel() {

    private val hasAutomatic = registry.hasAutomatic(provider)
    private val tier = registry.automatic(provider)?.tier ?: SourceTier.MANUAL

    private val diagnosticsFlow = registry.diagnostics(provider)

    private val range = MutableStateFlow(HistoryRange.WEEK)

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<DetailUiState> = combine(
        range,
        graph.settings.settings.map { it.freshnessBase to it.usageDisplay }.distinctUntilChanged()
    ) { selected, (poll, display) -> Triple(selected, poll, display) }
        .flatMapLatest { (selected, poll, display) ->
            combine(
                graph.usage.observeLatest(),
                graph.usage.observeHistory(provider, now().minus(selected.duration)),
                graph.usage.observeStates(),
                graph.subscriptions.observeAll(),
                graph.counters.observe(provider)
            ) { latest, history, states, subscriptions, counter ->
                val own = latest.filter { it.provider == provider }
                val primary = ProviderUsageView.pickPrimary(own)
                val historyKey = selectHistoryWindowKey(selected, primary, own)
                val points = history
                    .filter { historyKey == null || it.windowKey == historyKey }
                    .mapNotNull { s -> s.utilizationPct?.let { s.fetchedAt to it } }
                val at = now()
                val coverage = historyCoverage(selected, points.minOfOrNull { it.first }, at, poll)
                DetailUiState(
                    provider = provider,
                    loading = false,
                    planName = subscriptions.firstOrNull { it.provider == provider }?.planName?.takeIf { it.isNotBlank() },
                    windows = own.sortedBy { it.windowType.ordinal },
                    primary = primary,
                    history = points.map { it.second },
                    historyPositions = historyPositions(points.map { it.first }, coverage ?: selected.duration, at),
                    historyWindow = own.firstOrNull { it.windowKey == historyKey },
                    historyCoverage = coverage,
                    range = selected,
                    state = states[provider] ?: ProviderState(provider),
                    tier = tier,
                    connected = graph.credentials.isConnected(provider),
                    hasAutomaticChannel = hasAutomatic,
                    counter = counter,
                    pollInterval = poll,
                    usageDisplay = display,
                    supportsDiagnostics = diagnosticsFlow != null
                )
            }.combine(diagnosticsFlow ?: flowOf(null)) { state, diagnostics ->
                state.copy(diagnostics = diagnostics)
            }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            DetailUiState(provider = provider, state = ProviderState(provider))
        )

    fun setRange(value: HistoryRange) {
        range.value = value
    }

    fun refresh() {
        viewModelScope.launch { refresher.refresh(provider) }
    }

    fun bumpCounter() {
        viewModelScope.launch { graph.counters.bump(provider) }
    }

    fun undoCounter() {
        viewModelScope.launch { graph.counters.undo(provider) }
    }

    fun resetCounter() {
        viewModelScope.launch { graph.counters.resetWindow(provider) }
    }

    class Factory(
        private val provider: ProviderId,
        private val graph: DataGraph,
        private val registry: ConnectorRegistry,
        private val refresher: UsageRefresher
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            DetailViewModel(provider, graph, registry, refresher) as T
    }
}
