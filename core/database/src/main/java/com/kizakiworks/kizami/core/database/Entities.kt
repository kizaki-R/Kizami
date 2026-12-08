package com.kizakiworks.kizami.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * append-only。歷史圖直接查這張表;保留 90 天,每日由 WorkManager 清理。
 */
@Entity(
    tableName = "usage_snapshots",
    indices = [Index("provider", "fetchedAt"), Index("windowKey", "fetchedAt")]
)
data class UsageSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val provider: String,
    val windowType: String,
    val scope: String?,
    val windowKey: String,
    val utilizationPct: Float?,
    val remaining: Double?,
    val total: Double?,
    val unit: String,
    val currency: String?,
    val resetsAt: Long?,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val cachedTokens: Long?,
    val fetchedAt: Long,
    val source: String
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val provider: String,
    val planId: String,
    val planName: String,
    val monthlyPriceUsd: Double,
    val billingDay: Int?,
    val currency: String,
    val enabled: Boolean
)

@Entity(tableName = "manual_entries", indices = [Index("provider", "createdAt")])
data class ManualEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val provider: String,
    val windowType: String,
    val utilizationPct: Float,
    val note: String?,
    val resetsAt: Long?,
    val createdAt: Long
)

@Entity(tableName = "provider_state")
data class ProviderStateEntity(
    @PrimaryKey val provider: String,
    val lastSuccessAt: Long?,
    val lastErrorKey: String?,
    val consecutiveFailures: Int,
    val killSwitched: Boolean,
    val backoffUntil: Long?
)

/**
 * 通知去重用。同一個窗口(以 resetsAt 當版本)同一個閾值只發一次;
 * 窗口重置後 resetsAt 變了,自然就能再發。
 */
@Entity(tableName = "notification_marks", primaryKeys = ["windowKey", "threshold", "windowVersion"])
data class NotificationMarkEntity(val windowKey: String, val threshold: Int, val windowVersion: Long, val notifiedAt: Long)
