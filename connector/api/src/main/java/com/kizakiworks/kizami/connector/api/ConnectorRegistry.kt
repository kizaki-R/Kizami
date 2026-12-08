package com.kizakiworks.kizami.connector.api

import com.kizakiworks.kizami.core.model.ProviderId
import kotlinx.coroutines.flow.StateFlow

/**
 * connector 的登記處。由 `:app` 的 Application 在啟動時填入——
 * 這是唯一知道所有具體 connector 的地方,sync / feature 只透過這裡取用。
 *
 * 每家可能同時有「自動」與「手動」兩條路;手動一定存在,自動不一定。
 */
class ConnectorRegistry(automatic: List<UsageConnector>, manual: List<UsageConnector>) {

    private val autoByProvider = automatic.associateBy { it.providerId }
    private val manualByProvider = manual.associateBy { it.providerId }

    val automatic: List<UsageConnector> = automatic

    /** 這家有沒有自動管道可用。沒有的(Gemini)在 UI 上要誠實說「官方未提供介接管道」。 */
    fun hasAutomatic(provider: ProviderId): Boolean = provider in autoByProvider

    fun automatic(provider: ProviderId): UsageConnector? = autoByProvider[provider]

    /**
     * 這家的自動 connector 若有診斷資料(只在記憶體)就回它的流,沒有就 null。
     * 放在 registry 是為了讓 feature 層不必認識任何具體 connector。
     */
    fun diagnostics(provider: ProviderId): StateFlow<QuotaDiagnostics?>? =
        (autoByProvider[provider] as? DiagnosticsSource)?.diagnostics

    fun manual(provider: ProviderId): UsageConnector =
        manualByProvider[provider] ?: error("No manual connector for $provider")

    /**
     * 決定這次同步該走哪一條。有憑證且使用者沒指定手動 → 自動;否則手動。
     */
    fun resolve(provider: ProviderId, useAutomatic: Boolean): UsageConnector =
        if (useAutomatic) autoByProvider[provider] ?: manual(provider) else manual(provider)

    companion object {
        @Volatile
        private var instance: ConnectorRegistry? = null

        fun install(registry: ConnectorRegistry) {
            instance = registry
        }

        fun get(): ConnectorRegistry =
            instance ?: error("ConnectorRegistry not installed. Did GaugeApplication.onCreate run?")
    }
}
