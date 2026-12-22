package com.kizakiworks.kizami.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.core.data.BackupRepository
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.CardDensity
import com.kizakiworks.kizami.core.datastore.GaugeSettings
import com.kizakiworks.kizami.core.datastore.SyncInterval
import com.kizakiworks.kizami.core.datastore.ThemeMode
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProviderSettingRow(
    val provider: ProviderId,
    val enabled: Boolean,
    val connected: Boolean,
    val hasAutomaticChannel: Boolean,
    val tier: SourceTier,
    val state: ProviderState
)

/** 匯出 / 匯入的結果,顯示成一行狀態文字就好,不做彈窗。 */
enum class TransferStatus {
    NONE,
    EXPORTED,
    IMPORTED,
    FAILED
}

data class SettingsUiState(
    val settings: GaugeSettings = GaugeSettings(),
    val providers: List<ProviderSettingRow> = emptyList(),
    val transfer: TransferStatus = TransferStatus.NONE,
    val importedCounts: Triple<Int, Int, Int>? = null
)

class SettingsViewModel(
    private val appContext: Context,
    private val graph: DataGraph,
    private val registry: ConnectorRegistry,
    /** 同步相關設定(自動同步、間隔、僅 Wi-Fi、常駐)改了之後,由 :app 去重排程與起停前景服務(feature 不認識 :sync)。 */
    private val onSyncSettingsChanged: (GaugeSettings) -> Unit,
    /** 「顯示邏輯」切換後,由 :app 去重繪桌面 widget(feature 不認識 :widget)。 */
    private val onUsageDisplayChanged: suspend () -> Unit
) : ViewModel() {

    private val transfer = MutableStateFlow(TransferStatus.NONE)
    private val importedCounts = MutableStateFlow<Triple<Int, Int, Int>?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        graph.settings.settings,
        graph.usage.observeStates(),
        transfer,
        importedCounts
    ) { settings, states, transferStatus, counts ->
        SettingsUiState(
            settings = settings,
            providers = settings.providerOrder.map { provider ->
                ProviderSettingRow(
                    provider = provider,
                    enabled = provider in settings.enabledProviders,
                    connected = graph.credentials.isConnected(provider),
                    hasAutomaticChannel = registry.hasAutomatic(provider),
                    tier = registry.automatic(provider)?.tier ?: SourceTier.MANUAL,
                    state = states[provider] ?: ProviderState(provider)
                )
            },
            transfer = transferStatus,
            importedCounts = counts
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setProviderEnabled(provider: ProviderId, enabled: Boolean) = launch {
        graph.settings.setProviderEnabled(provider, enabled)
    }

    fun moveProvider(provider: ProviderId, delta: Int) = launch {
        graph.settings.moveProvider(provider, delta)
    }

    fun setAutoSync(value: Boolean) = launch {
        graph.settings.setAutoSync(value)
        onSyncSettingsChanged(graph.settings.current())
    }

    fun setSyncInterval(interval: SyncInterval) = launch {
        graph.settings.setSyncInterval(interval)
        onSyncSettingsChanged(graph.settings.current())
    }

    fun setWifiOnly(value: Boolean) = launch {
        graph.settings.setWifiOnly(value)
        onSyncSettingsChanged(graph.settings.current())
    }

    fun setKeepAlive(value: Boolean) = launch {
        graph.settings.setKeepAlive(value)
        onSyncSettingsChanged(graph.settings.current())
    }

    fun setTheme(mode: ThemeMode) = launch { graph.settings.setTheme(mode) }

    fun setDensity(density: CardDensity) = launch { graph.settings.setDensity(density) }

    fun setRingMetric(metric: RingMetric) = launch { graph.settings.setRingMetric(metric) }

    fun setUsageDisplay(mode: UsageDisplay) = launch {
        graph.settings.setUsageDisplay(mode)
        // widget 平常只在同步後才重繪;不補這一下,切換之後桌面上的數字會停在舊邏輯直到下一次同步
        // (SyncSideEffects.dispatch 內部已 runCatching,widget 掛了不會讓設定寫入看起來失敗)
        onUsageDisplayChanged()
    }

    fun setNotify80(value: Boolean) = launch { graph.settings.setNotify80(value) }

    fun setNotify95(value: Boolean) = launch { graph.settings.setNotify95(value) }

    fun setNotifyReset(value: Boolean) = launch { graph.settings.setNotifyReset(value) }

    fun setNotifyBilling(value: Boolean) = launch { graph.settings.setNotifyBilling(value) }

    /** 斷開連接:清憑證,但**保留歷史資料**——那是使用者的東西。 */
    fun disconnect(provider: ProviderId) = launch { graph.usage.disconnect(provider) }

    fun forget(provider: ProviderId) = launch { graph.usage.forget(provider) }

    fun clearAllUsage() = launch { graph.usage.clearAllUsage() }

    fun export(uri: Uri) = launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val payload = graph.backup.export()
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray())
                } ?: error("could not open $uri")
            }.isSuccess
        }
        transfer.value = if (ok) TransferStatus.EXPORTED else TransferStatus.FAILED
    }

    fun import(uri: Uri) = launch {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val raw = appContext.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() } ?: error("could not read $uri")
                graph.backup.import(raw)
            }.getOrElse { BackupRepository.ImportResult.Invalid }
        }
        when (result) {
            is BackupRepository.ImportResult.Success -> {
                importedCounts.value = Triple(result.subscriptions, result.snapshots, result.manualEntries)
                transfer.value = TransferStatus.IMPORTED
                // 備份裡帶著同步與顯示設定,不套用的話排程與小工具會停在舊設定
                onSyncSettingsChanged(graph.settings.current())
                onUsageDisplayChanged()
            }
            else -> transfer.value = TransferStatus.FAILED
        }
    }

    fun clearTransferStatus() {
        transfer.value = TransferStatus.NONE
        importedCounts.value = null
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    class Factory(
        private val appContext: Context,
        private val graph: DataGraph,
        private val registry: ConnectorRegistry,
        private val onSyncSettingsChanged: (GaugeSettings) -> Unit,
        private val onUsageDisplayChanged: suspend () -> Unit
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(appContext, graph, registry, onSyncSettingsChanged, onUsageDisplayChanged) as T
    }
}
