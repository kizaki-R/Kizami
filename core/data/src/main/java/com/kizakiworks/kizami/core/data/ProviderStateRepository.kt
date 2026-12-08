package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import java.time.Duration
import java.time.Instant

/**
 * 每家 connector 的健康狀態。同步流程用它決定「這輪要不要跳過這家」,
 * UI 用它決定要不要在卡片上掛失效標記。
 */
class ProviderStateRepository(db: GaugeDatabase) {

    private val dao = db.providerStateDao()

    suspend fun get(provider: ProviderId): ProviderState =
        dao.get(provider.key)?.toModel() ?: ProviderState(provider)

    suspend fun recordSuccess(provider: ProviderId, at: Instant) {
        dao.upsert(
            ProviderState(
                provider = provider,
                lastSuccessAt = at,
                lastErrorKey = null,
                consecutiveFailures = 0,
                killSwitched = false,
                backoffUntil = null
            ).toEntity()
        )
    }

    suspend fun recordFailure(provider: ProviderId, errorKey: String, backoff: Duration?, now: Instant) {
        val previous = get(provider)
        dao.upsert(
            previous.copy(
                lastErrorKey = errorKey,
                consecutiveFailures = previous.consecutiveFailures + 1,
                backoffUntil = backoff?.let(now::plus)
            ).toEntity()
        )
    }

    /** 端點確定改版時踩下的 kill switch:停掉自動同步,但**不動舊資料**。 */
    suspend fun killSwitch(provider: ProviderId, errorKey: String) {
        val previous = get(provider)
        dao.upsert(previous.copy(killSwitched = true, lastErrorKey = errorKey).toEntity())
    }

    suspend fun clearKillSwitch(provider: ProviderId) {
        val previous = get(provider)
        dao.upsert(previous.copy(killSwitched = false, consecutiveFailures = 0).toEntity())
    }
}
