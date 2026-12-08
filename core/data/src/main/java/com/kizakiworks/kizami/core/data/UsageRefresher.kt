package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.model.ProviderId

/**
 * 「去把資料更新一下」的抽象。
 *
 * feature 層需要能觸發同步,但不該認識 WorkManager 或 SyncOrchestrator——
 * 那是 `:sync` 的事。`:app` 在組裝時把真正的實作接上來。
 */
interface UsageRefresher {

    /** @return 是否至少有一家成功更新。 */
    suspend fun refreshAll(): Boolean

    suspend fun refresh(provider: ProviderId): Boolean

    /**
     * 剛連上線後,把常駐監控前景服務拉起來(若使用者沒關掉開關)。
     * feature 層不認識 `:sync`,所以走這個接縫,由 `:app` 實作。
     */
    suspend fun ensureBackgroundMonitor() {}

    companion object {
        /** 預覽 / 測試用的空實作。 */
        val Noop = object : UsageRefresher {
            override suspend fun refreshAll() = false
            override suspend fun refresh(provider: ProviderId) = false
        }
    }
}
