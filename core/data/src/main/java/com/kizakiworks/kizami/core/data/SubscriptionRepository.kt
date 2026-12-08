package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.Subscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SubscriptionRepository(db: GaugeDatabase) {

    private val dao = db.subscriptionDao()

    fun observeAll(): Flow<List<Subscription>> =
        dao.observeAll().map { rows -> rows.mapNotNull { it.toModel() } }

    /** 月支出總覽。停用的方案不計入——使用者可能只是暫時退訂。 */
    fun observeMonthlyTotalUsd(): Flow<Double> =
        observeAll().map { subs -> subs.filter { it.enabled }.sumOf { it.monthlyPriceUsd } }

    suspend fun upsert(subscription: Subscription) = dao.upsert(subscription.toEntity())

    suspend fun delete(provider: ProviderId) = dao.delete(provider.key)

    suspend fun all(): List<Subscription> = dao.all().mapNotNull { it.toModel() }
}
