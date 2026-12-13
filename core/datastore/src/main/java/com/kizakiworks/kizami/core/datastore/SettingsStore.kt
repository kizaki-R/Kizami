package com.kizakiworks.kizami.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.UsageDisplay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "gauge_settings")

class SettingsStore(context: Context) {

    private val store = context.applicationContext.dataStore

    val settings: Flow<GaugeSettings> = store.data.map { it.toSettings() }

    suspend fun current(): GaugeSettings = settings.first()

    suspend fun setSyncInterval(interval: SyncInterval) = edit { it[Keys.SYNC_MINUTES] = interval.minutes }

    suspend fun setAutoSync(value: Boolean) = edit { it[Keys.AUTO_SYNC] = value }

    suspend fun setWifiOnly(value: Boolean) = edit { it[Keys.WIFI_ONLY] = value }

    suspend fun setTheme(mode: ThemeMode) = edit { it[Keys.THEME] = mode.name }

    suspend fun setDensity(density: CardDensity) = edit { it[Keys.DENSITY] = density.name }

    suspend fun setUsageDisplay(mode: UsageDisplay) = edit { it[Keys.USAGE_DISPLAY] = mode.name }

    suspend fun setTourSeen(value: Boolean) = edit { it[Keys.TOUR_SEEN] = value }

    suspend fun snoozeNotificationNag(untilMillis: Long) = edit { it[Keys.NOTIF_NAG_AFTER] = untilMillis }

    suspend fun snoozeBatteryNag(untilMillis: Long) = edit { it[Keys.BATTERY_NAG_AFTER] = untilMillis }

    suspend fun setRingMetric(metric: RingMetric) = edit { it[Keys.RING_METRIC] = metric.name }

    suspend fun setNotify80(value: Boolean) = edit { it[Keys.NOTIFY_80] = value }

    suspend fun setNotify95(value: Boolean) = edit { it[Keys.NOTIFY_95] = value }

    suspend fun setNotifyReset(value: Boolean) = edit { it[Keys.NOTIFY_RESET] = value }

    suspend fun setNotifyBilling(value: Boolean) = edit { it[Keys.NOTIFY_BILLING] = value }

    suspend fun setOnboarded(value: Boolean) = edit { it[Keys.ONBOARDED] = value }

    suspend fun setKeepAlive(value: Boolean) = edit { it[Keys.KEEP_ALIVE] = value }

    suspend fun setProviderEnabled(provider: ProviderId, enabled: Boolean) = edit { prefs ->
        val current = prefs.readEnabled().toMutableSet()
        if (enabled) current += provider else current -= provider
        prefs[Keys.ENABLED] = current.joinToString(",") { it.key }
    }

    suspend fun setProviderOrder(order: List<ProviderId>) = edit { prefs ->
        prefs[Keys.ORDER] = order.joinToString(",") { it.key }
    }

    /**
     * 偵測已經替哪幾家填過訂閱方案。每一家只填一次。
     *
     * 這個標記非放不可,而且不能放在 `subscriptions` 表裡:「使用者把那一列刪掉了」在表上
     * 不留任何痕跡,少了它,他在花費分頁按掉的方案會在下一次同步被原封不動加回去,
     * 最上方的月支出總額也跟著跳回一個他明明取消過的數字。放 DataStore 是因為它不必動
     * Room migration(db 仍是 version 1、沒有 fallback),而這本來就不是一筆訂閱資料。
     */
    suspend fun autoFilledPlans(): Set<ProviderId> = store.data.first().readAutoFilledPlans()

    suspend fun markPlanAutoFilled(provider: ProviderId) = edit { prefs ->
        prefs[Keys.PLAN_AUTOFILLED] = (prefs.readAutoFilledPlans() + provider).joinToString(",") { it.key }
    }

    /** 把某家往上/往下挪一格。設定頁用得到,拖曳排序也走這個。 */
    suspend fun moveProvider(provider: ProviderId, delta: Int) = edit { prefs ->
        val order = prefs.readOrder().toMutableList()
        val from = order.indexOf(provider)
        if (from >= 0) {
            val to = (from + delta).coerceIn(0, order.lastIndex)
            if (to != from) {
                order.removeAt(from)
                order.add(to, provider)
                prefs[Keys.ORDER] = order.joinToString(",") { it.key }
            }
        }
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit(block)
    }

    private object Keys {
        val SYNC_MINUTES = intPreferencesKey("sync_minutes")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val THEME = stringPreferencesKey("theme")
        val DENSITY = stringPreferencesKey("density")
        val NOTIFY_80 = booleanPreferencesKey("notify_80")
        val NOTIFY_95 = booleanPreferencesKey("notify_95")
        val NOTIFY_RESET = booleanPreferencesKey("notify_reset")
        val NOTIFY_BILLING = booleanPreferencesKey("notify_billing")
        val ENABLED = stringPreferencesKey("enabled_providers")
        val ORDER = stringPreferencesKey("provider_order")
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val KEEP_ALIVE = booleanPreferencesKey("keep_alive")
        val AUTO_SYNC = booleanPreferencesKey("auto_sync")
        val USAGE_DISPLAY = stringPreferencesKey("usage_display")
        val RING_METRIC = stringPreferencesKey("ring_metric")
        val TOUR_SEEN = booleanPreferencesKey("tour_seen")
        val NOTIF_NAG_AFTER = longPreferencesKey("notification_nag_after")
        val BATTERY_NAG_AFTER = longPreferencesKey("battery_nag_after")
        val PLAN_AUTOFILLED = stringPreferencesKey("plan_autofilled_providers")
    }

    private fun Preferences.readAutoFilledPlans(): Set<ProviderId> =
        this[Keys.PLAN_AUTOFILLED]?.split(",")?.mapNotNull(ProviderId::fromKey)?.toSet().orEmpty()

    private fun Preferences.readEnabled(): Set<ProviderId> =
        this[Keys.ENABLED]?.split(",")?.mapNotNull(ProviderId::fromKey)?.toSet()
            ?: setOf(ProviderId.CLAUDE)

    private fun Preferences.readOrder(): List<ProviderId> {
        val stored = this[Keys.ORDER]?.split(",")?.mapNotNull(ProviderId::fromKey).orEmpty()
        // 新增的 provider 補在尾巴,不會因為舊設定而消失
        return stored + ProviderCatalog.defaultOrder.filterNot { it in stored }
    }

    private fun Preferences.toSettings() = GaugeSettings(
        // 舊版把「手動」存成間隔 0;沒有新開關的紀錄時,0 要翻成「自動同步關閉」才不會讓人莫名其妙開回來
        autoSync = this[Keys.AUTO_SYNC] ?: ((this[Keys.SYNC_MINUTES] ?: 30) != 0),
        syncInterval = SyncInterval.fromMinutes(this[Keys.SYNC_MINUTES] ?: 30),
        wifiOnly = this[Keys.WIFI_ONLY] ?: false,
        theme = this[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.OBSIDIAN,
        density = this[Keys.DENSITY]?.let { runCatching { CardDensity.valueOf(it) }.getOrNull() } ?: CardDensity.COMFORTABLE,
        notifyThreshold80 = this[Keys.NOTIFY_80] ?: true,
        notifyThreshold95 = this[Keys.NOTIFY_95] ?: true,
        notifyReset = this[Keys.NOTIFY_RESET] ?: false,
        notifyBilling = this[Keys.NOTIFY_BILLING] ?: true,
        enabledProviders = readEnabled(),
        providerOrder = readOrder(),
        onboarded = this[Keys.ONBOARDED] ?: false,
        keepAliveService = this[Keys.KEEP_ALIVE] ?: true,
        usageDisplay = UsageDisplay.fromStored(this[Keys.USAGE_DISPLAY]),
        ringMetric = RingMetric.fromStored(this[Keys.RING_METRIC]),
        tourSeen = tourSeenFrom(this[Keys.TOUR_SEEN], this[Keys.ONBOARDED]),
        notificationNagAfter = this[Keys.NOTIF_NAG_AFTER] ?: 0L,
        batteryNagAfter = this[Keys.BATTERY_NAG_AFTER] ?: 0L
    )
}

/**
 * 導覽看過了沒。**已經設定過的使用者(onboarded)一律視為看過**:導覽最後一頁要兩項權限真的開了才能完成,
 * 老使用者不能因為升級或「重看導覽」被卡在裡面出不來。只有全新安裝(沒存過、也沒 onboarded)才會看到導覽。
 * 「重看導覽」是暫時的畫面狀態,不改這個值。
 */
internal fun tourSeenFrom(stored: Boolean?, onboarded: Boolean?): Boolean = stored == true || onboarded == true
