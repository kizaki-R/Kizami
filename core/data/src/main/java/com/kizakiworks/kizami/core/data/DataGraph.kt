package com.kizakiworks.kizami.core.data

import android.content.Context
import com.kizakiworks.kizami.core.database.GaugeDatabase
import com.kizakiworks.kizami.core.datastore.CounterStore
import com.kizakiworks.kizami.core.datastore.SettingsStore
import com.kizakiworks.kizami.core.security.CredentialStore

/**
 * 資料層的組裝點。
 *
 * 這裡刻意不用 Hilt:整個 app 只有一組單例、沒有 scope 變化,
 * 一個 lazy 的物件圖就夠了,而且 widget / WorkManager 這些
 * 「不在 Activity 生命週期裡」的入口取用起來反而更直接。
 */
class DataGraph private constructor(context: Context) {

    private val appContext = context.applicationContext

    val database: GaugeDatabase by lazy { GaugeDatabase.get(appContext) }

    val credentials: CredentialStore by lazy { CredentialStore(appContext) }

    val settings: SettingsStore by lazy { SettingsStore(appContext) }

    val usage: UsageRepository by lazy { UsageRepository(database, credentials) }

    val providerState: ProviderStateRepository by lazy { ProviderStateRepository(database) }

    val subscriptions: SubscriptionRepository by lazy { SubscriptionRepository(database) }

    val pricing: PricingRepository by lazy { PricingRepository(appContext) }

    val counters: MessageCounterRepository by lazy {
        MessageCounterRepository(CounterStore(appContext), usage)
    }

    val backup: BackupRepository by lazy {
        BackupRepository(subscriptions, settings, database)
    }

    companion object {
        @Volatile
        private var instance: DataGraph? = null

        fun get(context: Context): DataGraph = instance ?: synchronized(this) {
            instance ?: DataGraph(context).also { instance = it }
        }
    }
}
