package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.database.ManualEntryEntity
import com.kizakiworks.kizami.core.database.UsageSnapshotEntity
import com.kizakiworks.kizami.core.datastore.SettingsStore
import com.kizakiworks.kizami.core.datastore.SyncInterval
import com.kizakiworks.kizami.core.datastore.ThemeMode
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.UsageDisplay
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 匯出 / 匯入。
 *
 * **憑證永遠不會被匯出**——那是整個 app 隱私姿態的底線:憑證只活在 Keystore 加密的
 * 儲存區裡,不進 Room、不進 log、也不進備份檔。匯入到新機器之後要重新連接一次,
 * 這個麻煩是刻意的。
 */
class BackupRepository(
    private val subscriptions: SubscriptionRepository,
    private val settings: SettingsStore,
    private val db: GaugeDatabase
) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun export(now: Instant = Instant.now()): String {
        val current = settings.current()
        val backup = BackupFile(
            exportedAt = now.toString(),
            settings = SettingsDto(
                syncMinutes = current.syncInterval.minutes,
                autoSync = current.autoSync,
                wifiOnly = current.wifiOnly,
                theme = current.theme.name,
                notify80 = current.notifyThreshold80,
                notify95 = current.notifyThreshold95,
                notifyReset = current.notifyReset,
                notifyBilling = current.notifyBilling,
                keepAlive = current.keepAliveService,
                usageDisplay = current.usageDisplay.name,
                ringMetric = current.ringMetric.name,
                enabledProviders = current.enabledProviders.map { it.key },
                providerOrder = current.providerOrder.map { it.key }
            ),
            subscriptions = subscriptions.all().map {
                SubscriptionDto(
                    provider = it.provider.key,
                    planId = it.planId,
                    planName = it.planName,
                    monthlyPriceUsd = it.monthlyPriceUsd,
                    billingDay = it.billingDay,
                    currency = it.currency,
                    enabled = it.enabled
                )
            },
            snapshots = db.usageSnapshotDao().all().map {
                SnapshotDto(
                    provider = it.provider,
                    windowType = it.windowType,
                    scope = it.scope,
                    utilizationPct = it.utilizationPct,
                    remaining = it.remaining,
                    total = it.total,
                    unit = it.unit,
                    currency = it.currency,
                    resetsAt = it.resetsAt,
                    fetchedAt = it.fetchedAt,
                    source = it.source
                )
            },
            manualEntries = db.manualEntryDao().all().map {
                ManualEntryDto(
                    provider = it.provider,
                    windowType = it.windowType,
                    utilizationPct = it.utilizationPct,
                    note = it.note,
                    resetsAt = it.resetsAt,
                    createdAt = it.createdAt
                )
            }
        )
        return json.encodeToString(BackupFile.serializer(), backup)
    }

    /**
     * 匯入是**疊加**而不是覆蓋:快照與手動記錄直接追加(歷史本來就是 append-only),
     * 訂閱與設定則覆蓋同名項目。這樣使用者從舊機匯入不會弄丟新機上已經累積的東西。
     */
    suspend fun import(raw: String): ImportResult {
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), raw) }.getOrNull()
            ?: return ImportResult.Invalid
        if (file.schemaVersion > SCHEMA_VERSION) return ImportResult.TooNew

        file.subscriptions.forEach { dto ->
            val provider = ProviderId.fromKey(dto.provider) ?: return@forEach
            subscriptions.upsert(
                com.kizakiworks.kizami.core.model.Subscription(
                    provider = provider,
                    planId = dto.planId,
                    planName = dto.planName,
                    monthlyPriceUsd = dto.monthlyPriceUsd,
                    billingDay = dto.billingDay,
                    currency = dto.currency,
                    enabled = dto.enabled
                )
            )
        }

        db.usageSnapshotDao().insertAll(
            file.snapshots.mapNotNull { dto ->
                val provider = ProviderId.fromKey(dto.provider) ?: return@mapNotNull null
                UsageSnapshotEntity(
                    provider = dto.provider,
                    windowType = dto.windowType,
                    scope = dto.scope,
                    windowKey = buildString {
                        append(provider.key)
                        append('/')
                        append(dto.windowType)
                        dto.scope?.let {
                            append('/')
                            append(it)
                        }
                    },
                    utilizationPct = dto.utilizationPct,
                    remaining = dto.remaining,
                    total = dto.total,
                    unit = dto.unit,
                    currency = dto.currency,
                    resetsAt = dto.resetsAt,
                    inputTokens = null,
                    outputTokens = null,
                    cachedTokens = null,
                    fetchedAt = dto.fetchedAt,
                    source = dto.source
                )
            }
        )

        file.manualEntries.forEach { dto ->
            db.manualEntryDao().insert(
                ManualEntryEntity(
                    provider = dto.provider,
                    windowType = dto.windowType,
                    utilizationPct = dto.utilizationPct,
                    note = dto.note,
                    resetsAt = dto.resetsAt,
                    createdAt = dto.createdAt
                )
            )
        }

        file.settings?.let { dto ->
            dto.enabledProviders.mapNotNull(ProviderId::fromKey).forEach {
                settings.setProviderEnabled(it, true)
            }
            val order = dto.providerOrder.mapNotNull(ProviderId::fromKey)
            if (order.isNotEmpty()) settings.setProviderOrder(order)
            settings.setWifiOnly(dto.wifiOnly)
            settings.setNotify80(dto.notify80)
            settings.setNotify95(dto.notify95)
            settings.setSyncInterval(SyncInterval.fromMinutes(dto.syncMinutes))
            // 舊備份沒有 autoSync;它們用 sync_minutes = 0 表示「手動」
            settings.setAutoSync((dto.autoSync ?: true) && dto.syncMinutes != 0)
            ThemeMode.entries.firstOrNull { it.name == dto.theme }?.let { settings.setTheme(it) }
            // 舊備份沒有這個欄位(null)就不動現有設定;陌生的值經 fromStored 退回預設,不會讓匯入失敗
            dto.usageDisplay?.let { settings.setUsageDisplay(UsageDisplay.fromStored(it)) }
            dto.ringMetric?.let { settings.setRingMetric(RingMetric.fromStored(it)) }
            dto.notifyReset?.let { settings.setNotifyReset(it) }
            dto.notifyBilling?.let { settings.setNotifyBilling(it) }
            dto.keepAlive?.let { settings.setKeepAlive(it) }
        }

        return ImportResult.Success(
            subscriptions = file.subscriptions.size,
            snapshots = file.snapshots.size,
            manualEntries = file.manualEntries.size
        )
    }

    sealed interface ImportResult {
        data class Success(val subscriptions: Int, val snapshots: Int, val manualEntries: Int) : ImportResult
        data object Invalid : ImportResult
        data object TooNew : ImportResult
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_NAME = "gauge-backup.json"
    }
}

@Serializable
internal data class BackupFile(
    @SerialName("schema_version") val schemaVersion: Int = BackupRepository.SCHEMA_VERSION,
    @SerialName("exported_at") val exportedAt: String,
    @SerialName("contains_credentials") val containsCredentials: Boolean = false,
    val settings: SettingsDto? = null,
    val subscriptions: List<SubscriptionDto> = emptyList(),
    val snapshots: List<SnapshotDto> = emptyList(),
    @SerialName("manual_entries") val manualEntries: List<ManualEntryDto> = emptyList()
)

@Serializable
internal data class SettingsDto(
    @SerialName("sync_minutes") val syncMinutes: Int,
    @SerialName("auto_sync") val autoSync: Boolean? = null,
    @SerialName("wifi_only") val wifiOnly: Boolean,
    val theme: String,
    @SerialName("notify_80") val notify80: Boolean,
    @SerialName("notify_95") val notify95: Boolean,
    @SerialName("enabled_providers") val enabledProviders: List<String>,
    @SerialName("provider_order") val providerOrder: List<String>,
    /** 較晚加入的欄位:一定要有預設值,舊備份檔(沒有這個 key)才讀得進來。 */
    @SerialName("usage_display") val usageDisplay: String? = null,
    @SerialName("ring_metric") val ringMetric: String? = null,
    @SerialName("notify_reset") val notifyReset: Boolean? = null,
    @SerialName("notify_billing") val notifyBilling: Boolean? = null,
    @SerialName("keep_alive") val keepAlive: Boolean? = null
)

@Serializable
internal data class SubscriptionDto(
    val provider: String,
    @SerialName("plan_id") val planId: String,
    @SerialName("plan_name") val planName: String,
    @SerialName("monthly_price_usd") val monthlyPriceUsd: Double,
    @SerialName("billing_day") val billingDay: Int?,
    val currency: String,
    val enabled: Boolean
)

@Serializable
internal data class SnapshotDto(
    val provider: String,
    @SerialName("window_type") val windowType: String,
    val scope: String?,
    @SerialName("utilization_pct") val utilizationPct: Float?,
    val remaining: Double?,
    val total: Double?,
    val unit: String,
    val currency: String?,
    @SerialName("resets_at") val resetsAt: Long?,
    @SerialName("fetched_at") val fetchedAt: Long,
    val source: String
)

@Serializable
internal data class ManualEntryDto(
    val provider: String,
    @SerialName("window_type") val windowType: String,
    @SerialName("utilization_pct") val utilizationPct: Float,
    val note: String?,
    @SerialName("resets_at") val resetsAt: Long?,
    @SerialName("created_at") val createdAt: Long
)
