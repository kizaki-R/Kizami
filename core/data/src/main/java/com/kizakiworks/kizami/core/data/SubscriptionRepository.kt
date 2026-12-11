package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.model.ProviderCatalog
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
        observeAll().map { subs ->
            // 條款不允許的家(Antigravity)沒有在用,不能把它的預設月費算進總額
            subs.filter { it.enabled && !ProviderCatalog.isPolicyBlocked(it.provider) }.sumOf { it.monthlyPriceUsd }
        }

    /**
     * 每個要顯示的 provider 都有一筆訂閱,月費預設 [DEFAULT_MONTHLY_USD],使用者自己改。
     * 不內建價格表:各家方案、地區與稅金一直在變,打包進去的數字很快就過時,
     * 而這個數字直接決定總額——與其放一個會錯的,不如放一個明顯是預設值、讓人去改的。
     * 已經有紀錄的(包含使用者關掉計入的)不動。
     */
    suspend fun ensureDefaults(providers: Collection<ProviderId>) {
        val existing = dao.all().map { it.provider }.toSet()
        providers.filter { it.key !in existing && !ProviderCatalog.isPolicyBlocked(it) }.forEach {
            upsert(
                Subscription(
                    provider = it,
                    planId = CUSTOM_PLAN_ID,
                    planName = "",
                    monthlyPriceUsd = DEFAULT_MONTHLY_USD,
                    billingDay = null,
                    enabled = true
                )
            )
        }
    }

    suspend fun upsert(subscription: Subscription) = dao.upsert(subscription.toEntity())

    suspend fun delete(provider: ProviderId) = dao.delete(provider.key)

    suspend fun all(): List<Subscription> = dao.all().mapNotNull { it.toModel() }

    companion object {
        const val DEFAULT_MONTHLY_USD = 20.0
        const val CUSTOM_PLAN_ID = "custom"
    }
}
