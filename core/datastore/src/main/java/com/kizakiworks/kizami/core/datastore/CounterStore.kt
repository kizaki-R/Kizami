package com.kizakiworks.kizami.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kizakiworks.kizami.core.model.ProviderId
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.counterDataStore: DataStore<Preferences> by preferencesDataStore(name = "gauge_counters")

/**
 * 手動計數器的狀態。
 *
 * 為什麼需要這東西:網頁版 ChatGPT 沒有任何用量端點,現有工具全是瀏覽器擴充在數
 * DOM,Android app 根本拿不到。所以唯一誠實的做法就是讓使用者自己按 +1,
 * 對照一個**非官方參考上限**。上限是估的,UI 上必須講清楚。
 */
data class MessageCounter(val provider: ProviderId, val count: Int, val windowStart: Instant, val cap: Int, val window: Duration) {
    val utilizationPct: Float
        get() = if (cap <= 0) 0f else (count.toFloat() / cap * 100f).coerceIn(0f, 100f)

    val resetsAt: Instant get() = windowStart.plus(window)

    fun isExpired(now: Instant): Boolean = !now.isBefore(resetsAt)
}

class CounterStore(context: Context) {

    private val store = context.applicationContext.counterDataStore

    fun observe(provider: ProviderId, defaults: CounterDefaults): Flow<MessageCounter> =
        store.data.map { it.read(provider, defaults) }

    /**
     * +1。窗口過期就先歸零再加——計數器**自己會滾動**,
     * 不需要背景排程去清它(少一個會漏跑的東西)。
     */
    suspend fun bump(provider: ProviderId, defaults: CounterDefaults, now: Instant): MessageCounter {
        var result: MessageCounter? = null
        store.edit { prefs ->
            val current = prefs.read(provider, defaults)
            val rolled = if (current.isExpired(now)) {
                current.copy(count = 0, windowStart = now)
            } else {
                current
            }
            val next = rolled.copy(count = rolled.count + 1)
            prefs[countKey(provider)] = next.count
            prefs[startKey(provider)] = next.windowStart.toEpochMilli()
            result = next
        }
        return result ?: MessageCounter(provider, 1, now, defaults.cap, defaults.window)
    }

    suspend fun undo(provider: ProviderId, defaults: CounterDefaults) {
        store.edit { prefs ->
            val current = prefs.read(provider, defaults)
            prefs[countKey(provider)] = (current.count - 1).coerceAtLeast(0)
        }
    }

    suspend fun resetWindow(provider: ProviderId, now: Instant) {
        store.edit { prefs ->
            prefs[countKey(provider)] = 0
            prefs[startKey(provider)] = now.toEpochMilli()
        }
    }

    suspend fun setCap(provider: ProviderId, cap: Int) {
        store.edit { prefs -> prefs[capKey(provider)] = cap.coerceAtLeast(1) }
    }

    private fun Preferences.read(provider: ProviderId, defaults: CounterDefaults) = MessageCounter(
        provider = provider,
        count = this[countKey(provider)] ?: 0,
        windowStart = this[startKey(provider)]?.let(Instant::ofEpochMilli) ?: Instant.EPOCH,
        cap = this[capKey(provider)] ?: defaults.cap,
        window = defaults.window
    )

    private fun countKey(p: ProviderId) = intPreferencesKey("count_${p.key}")
    private fun startKey(p: ProviderId) = longPreferencesKey("start_${p.key}")
    private fun capKey(p: ProviderId) = intPreferencesKey("cap_${p.key}")
}

/**
 * 每家的參考上限。**全部標 ⚠ 第三方數據**——官方一個都沒公布,
 * 而且 ChatGPT 的限制本身是動態的。使用者可以在 UI 上改。
 */
data class CounterDefaults(val cap: Int, val window: Duration) {
    companion object {
        fun of(provider: ProviderId): CounterDefaults = when (provider) {
            // ~160 則 / 3 小時(第三方數據,官方不公布)
            ProviderId.CHATGPT -> CounterDefaults(160, Duration.ofHours(3))
            // Gemini 2026-05 起改成不透明的 compute 制,連量級都沒有公開數字
            ProviderId.GEMINI -> CounterDefaults(100, Duration.ofHours(5))
            else -> CounterDefaults(100, Duration.ofHours(5))
        }
    }
}
