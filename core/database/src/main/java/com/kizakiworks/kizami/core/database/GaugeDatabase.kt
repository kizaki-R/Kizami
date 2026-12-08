package com.kizakiworks.kizami.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        UsageSnapshotEntity::class,
        SubscriptionEntity::class,
        ManualEntryEntity::class,
        ProviderStateEntity::class,
        NotificationMarkEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class GaugeDatabase : RoomDatabase() {

    abstract fun usageSnapshotDao(): UsageSnapshotDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun manualEntryDao(): ManualEntryDao
    abstract fun providerStateDao(): ProviderStateDao
    abstract fun notificationMarkDao(): NotificationMarkDao

    companion object {
        @Volatile
        private var instance: GaugeDatabase? = null

        fun get(context: Context): GaugeDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                GaugeDatabase::class.java,
                "gauge.db"
            ).build().also { instance = it }
        }
    }
}
