package com.kizakiworks.kizami.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface UsageSnapshotDao {

    @Insert
    suspend fun insertAll(snapshots: List<UsageSnapshotEntity>)

    /**
     * 每個窗口只取最新一筆。用 MAX(fetchedAt) 分組,避免把整張歷史表撈進記憶體。
     */
    @Query(
        """
        SELECT s.* FROM usage_snapshots s
        INNER JOIN (
            SELECT windowKey, MAX(fetchedAt) AS maxFetched
            FROM usage_snapshots GROUP BY windowKey
        ) latest ON s.windowKey = latest.windowKey AND s.fetchedAt = latest.maxFetched
        GROUP BY s.windowKey
        """
    )
    fun observeLatest(): Flow<List<UsageSnapshotEntity>>

    @Query("SELECT * FROM usage_snapshots WHERE provider = :provider AND fetchedAt >= :since ORDER BY fetchedAt ASC")
    fun observeHistory(provider: String, since: Long): Flow<List<UsageSnapshotEntity>>

    @Query("SELECT * FROM usage_snapshots ORDER BY fetchedAt ASC")
    suspend fun all(): List<UsageSnapshotEntity>

    @Query("DELETE FROM usage_snapshots WHERE fetchedAt < :cutoff")
    suspend fun pruneOlderThan(cutoff: Long): Int

    @Query("DELETE FROM usage_snapshots WHERE provider = :provider")
    suspend fun deleteProvider(provider: String)

    @Query("DELETE FROM usage_snapshots")
    suspend fun clear()
}

@Dao
interface SubscriptionDao {

    @Query("SELECT * FROM subscriptions")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Upsert
    suspend fun upsert(subscription: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE provider = :provider")
    suspend fun delete(provider: String)

    @Query("SELECT * FROM subscriptions")
    suspend fun all(): List<SubscriptionEntity>
}

@Dao
interface ManualEntryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ManualEntryEntity): Long

    @Query("SELECT * FROM manual_entries WHERE provider = :provider ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(provider: String, limit: Int): Flow<List<ManualEntryEntity>>

    @Query(
        """
        SELECT * FROM manual_entries m WHERE m.createdAt = (
            SELECT MAX(createdAt) FROM manual_entries
            WHERE provider = m.provider AND windowType = m.windowType
        )
        """
    )
    suspend fun latestPerWindow(): List<ManualEntryEntity>

    @Query("SELECT * FROM manual_entries ORDER BY createdAt ASC")
    suspend fun all(): List<ManualEntryEntity>

    @Query("DELETE FROM manual_entries WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ProviderStateDao {

    @Query("SELECT * FROM provider_state")
    fun observeAll(): Flow<List<ProviderStateEntity>>

    @Query("SELECT * FROM provider_state WHERE provider = :provider")
    suspend fun get(provider: String): ProviderStateEntity?

    @Upsert
    suspend fun upsert(state: ProviderStateEntity)

    @Query("DELETE FROM provider_state WHERE provider = :provider")
    suspend fun delete(provider: String)
}

@Dao
interface NotificationMarkDao {

    @Query("SELECT COUNT(*) FROM notification_marks WHERE windowKey = :windowKey AND threshold = :threshold AND windowVersion = :version")
    suspend fun isMarked(windowKey: String, threshold: Int, version: Long): Int

    /** 同 [isMarked],但版本容許一段範圍:重置時刻會有小幅抖動,完全相等比不出是同一個窗口。 */
    @Query(
        "SELECT COUNT(*) FROM notification_marks WHERE windowKey = :windowKey AND threshold = :threshold " +
            "AND windowVersion BETWEEN :from AND :to"
    )
    suspend fun isMarkedBetween(windowKey: String, threshold: Int, from: Long, to: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun mark(mark: NotificationMarkEntity)

    /** 這個窗口上一次被「快用完了」提醒時,是哪一版窗口。用來判斷窗口有沒有滾過去。 */
    @Query("SELECT MAX(windowVersion) FROM notification_marks WHERE windowKey = :windowKey AND threshold >= 80")
    suspend fun lastWarnedVersion(windowKey: String): Long?

    @Query("DELETE FROM notification_marks WHERE notifiedAt < :cutoff")
    suspend fun prune(cutoff: Long)
}
