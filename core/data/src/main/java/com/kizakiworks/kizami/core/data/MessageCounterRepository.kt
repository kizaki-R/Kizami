package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.datastore.CounterDefaults
import com.kizakiworks.kizami.core.datastore.CounterStore
import com.kizakiworks.kizami.core.datastore.MessageCounter
import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ManualEntry
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * 手動計數器 → 統一資料流的橋。
 *
 * 每按一次 +1 就寫一筆 snapshot,所以計數出來的用量跟自動抓的用量**走完全一樣的下游**:
 * 同一張卡、同一個歷史圖、同一套通知門檻。UI 不需要為手動計數開特例。
 */
class MessageCounterRepository(private val store: CounterStore, private val usage: UsageRepository) {

    fun observe(provider: ProviderId): Flow<MessageCounter> =
        store.observe(provider, CounterDefaults.of(provider))

    suspend fun bump(provider: ProviderId, now: Instant = Instant.now()): MessageCounter {
        val counter = store.bump(provider, CounterDefaults.of(provider), now)
        publish(counter, now)
        return counter
    }

    suspend fun undo(provider: ProviderId, now: Instant = Instant.now()) {
        store.undo(provider, CounterDefaults.of(provider))
        publish(observeOnce(provider), now)
    }

    suspend fun resetWindow(provider: ProviderId, now: Instant = Instant.now()) {
        store.resetWindow(provider, now)
        publish(observeOnce(provider), now)
    }

    suspend fun setCap(provider: ProviderId, cap: Int) {
        store.setCap(provider, cap)
    }

    private suspend fun observeOnce(provider: ProviderId): MessageCounter = observe(provider).first()

    private suspend fun publish(counter: MessageCounter, now: Instant) {
        usage.addManualEntry(
            ManualEntry(
                provider = counter.provider,
                windowType = WindowType.FIVE_HOUR,
                utilizationPct = counter.utilizationPct,
                note = "counter:${counter.count}/${counter.cap}",
                resetsAt = counter.resetsAt,
                createdAt = now
            )
        )
        usage.record(
            listOf(
                UsageSnapshot(
                    provider = counter.provider,
                    windowType = WindowType.FIVE_HOUR,
                    utilizationPct = counter.utilizationPct,
                    remaining = (counter.cap - counter.count).coerceAtLeast(0).toDouble(),
                    total = counter.cap.toDouble(),
                    resetsAt = counter.resetsAt,
                    fetchedAt = now,
                    source = DataSource.MANUAL
                )
            )
        )
    }
}
