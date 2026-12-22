package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.model.ManualEntry
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.security.CredentialStore
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * 用量資料的唯一來源。歷史表是 append-only,
 * 「現在的狀態」= 每個窗口的最新一筆(SQL 那層就做完了,不整表撈進記憶體)。
 */
class UsageRepository(private val db: GaugeDatabase, private val credentials: CredentialStore) {

    private val snapshotDao = db.usageSnapshotDao()
    private val stateDao = db.providerStateDao()
    private val subscriptionDao = db.subscriptionDao()
    private val manualDao = db.manualEntryDao()

    fun observeLatest(): Flow<List<UsageSnapshot>> =
        snapshotDao.observeLatest().map { rows -> rows.mapNotNull { it.toModel() } }

    fun observeHistory(provider: ProviderId, since: Instant): Flow<List<UsageSnapshot>> =
        snapshotDao.observeHistory(provider.key, since.toEpochMilli())
            .map { rows -> rows.mapNotNull { it.toModel() } }

    fun observeStates(): Flow<Map<ProviderId, ProviderState>> =
        stateDao.observeAll().map { rows ->
            rows.mapNotNull { it.toModel() }.associateBy { it.provider }
        }

    /**
     * 儀表板要的完整視圖。
     *
     * @param providers 使用者啟用且排序後的清單
     * @param tierOf 每家走哪一層(由 registry 決定,repository 不認識 connector)
     */
    fun observeViews(
        providers: List<ProviderId>,
        tierOf: (ProviderId) -> SourceTier,
        hasAutomatic: (ProviderId) -> Boolean
    ): Flow<List<ProviderUsageView>> = combine(
        observeLatest(),
        observeStates(),
        subscriptionDao.observeAll()
    ) { snapshots, states, subscriptions ->
        val byProvider = snapshots.groupBy { it.provider }
        val planNames = subscriptions.mapNotNull { it.toModel() }.associate { it.provider to it.planName }

        providers.map { provider ->
            val own = byProvider[provider].orEmpty()
            val primary = ProviderUsageView.pickPrimary(own)
            ProviderUsageView(
                provider = provider,
                // 沒填方案名時存的是空字串,畫面會照樣畫出一顆空白膠囊
                planName = planNames[provider]?.takeIf { it.isNotBlank() },
                primary = primary,
                secondary = own.filter { it !== primary },
                state = states[provider] ?: ProviderState(provider),
                tier = tierOf(provider),
                connected = credentials.isConnected(provider),
                hasAutomaticChannel = hasAutomatic(provider)
            )
        }
    }

    suspend fun record(snapshots: List<UsageSnapshot>) {
        if (snapshots.isEmpty()) return
        snapshotDao.insertAll(snapshots.map { it.toEntity() })
    }

    /** 保留 90 天。歷史圖只畫得到這個範圍,再久也沒人看。 */
    suspend fun prune(now: Instant = Instant.now(), retention: Duration = Duration.ofDays(90)): Int =
        snapshotDao.pruneOlderThan(now.minus(retention).toEpochMilli())

    suspend fun addManualEntry(entry: ManualEntry): Long = manualDao.insert(entry.toEntity())

    fun observeManualEntries(provider: ProviderId, limit: Int = 20): Flow<List<ManualEntry>> =
        manualDao.observeRecent(provider.key, limit).map { rows -> rows.mapNotNull { it.toModel() } }

    suspend fun deleteManualEntry(id: Long) = manualDao.delete(id)

    /** 手動 connector 的資料來源:每個窗口取最新一筆手動記錄。 */
    suspend fun latestManualSnapshots(provider: ProviderId): List<UsageSnapshot> =
        manualDao.latestPerWindow()
            .mapNotNull { it.toModel() }
            .filter { it.provider == provider }
            .map { it.toSnapshot() }

    /** 使用者把某家斷開連接時,清掉憑證但**保留**歷史——資料是使用者的。 */
    suspend fun disconnect(provider: ProviderId) {
        credentials.clear(provider)
        stateDao.delete(provider.key)
    }

    suspend fun forget(provider: ProviderId) {
        credentials.clear(provider)
        stateDao.delete(provider.key)
        snapshotDao.deleteProvider(provider.key)
    }

    suspend fun clearAllUsage() = snapshotDao.clear()

    internal fun database(): GaugeDatabase = db
}
