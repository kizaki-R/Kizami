package com.kizakiworks.kizami.core.data

import com.kizakiworks.kizami.core.database.ManualEntryEntity
import com.kizakiworks.kizami.core.database.ProviderStateEntity
import com.kizakiworks.kizami.core.database.SubscriptionEntity
import com.kizakiworks.kizami.core.database.UsageSnapshotEntity
import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ManualEntry
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.Subscription
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant

internal fun UsageSnapshot.toEntity() = UsageSnapshotEntity(
    provider = provider.key,
    windowType = windowType.name,
    scope = scope,
    windowKey = windowKey,
    utilizationPct = utilizationPct,
    remaining = remaining,
    total = total,
    unit = unit.name,
    currency = currency,
    resetsAt = resetsAt?.toEpochMilli(),
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    cachedTokens = cachedTokens,
    fetchedAt = fetchedAt.toEpochMilli(),
    source = source.name
)

internal fun UsageSnapshotEntity.toModel(): UsageSnapshot? {
    val providerId = ProviderId.fromKey(provider) ?: return null
    val window = runCatching { WindowType.valueOf(windowType) }.getOrNull() ?: return null
    return UsageSnapshot(
        provider = providerId,
        windowType = window,
        scope = scope,
        utilizationPct = utilizationPct,
        remaining = remaining,
        total = total,
        unit = runCatching { UsageUnit.valueOf(unit) }.getOrDefault(UsageUnit.PERCENT),
        currency = currency,
        resetsAt = resetsAt?.let(Instant::ofEpochMilli),
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        cachedTokens = cachedTokens,
        fetchedAt = Instant.ofEpochMilli(fetchedAt),
        source = runCatching { DataSource.valueOf(source) }.getOrDefault(DataSource.AUTO)
    )
}

internal fun Subscription.toEntity() = SubscriptionEntity(
    provider = provider.key,
    planId = planId,
    planName = planName,
    monthlyPriceUsd = monthlyPriceUsd,
    billingDay = billingDay,
    currency = currency,
    enabled = enabled
)

internal fun SubscriptionEntity.toModel(): Subscription? {
    val providerId = ProviderId.fromKey(provider) ?: return null
    return Subscription(
        provider = providerId,
        planId = planId,
        planName = planName,
        monthlyPriceUsd = monthlyPriceUsd,
        billingDay = billingDay,
        currency = currency,
        enabled = enabled
    )
}

internal fun ProviderState.toEntity() = ProviderStateEntity(
    provider = provider.key,
    lastSuccessAt = lastSuccessAt?.toEpochMilli(),
    lastErrorKey = lastErrorKey,
    consecutiveFailures = consecutiveFailures,
    killSwitched = killSwitched,
    backoffUntil = backoffUntil?.toEpochMilli()
)

internal fun ProviderStateEntity.toModel(): ProviderState? {
    val providerId = ProviderId.fromKey(provider) ?: return null
    return ProviderState(
        provider = providerId,
        lastSuccessAt = lastSuccessAt?.let(Instant::ofEpochMilli),
        lastErrorKey = lastErrorKey,
        consecutiveFailures = consecutiveFailures,
        killSwitched = killSwitched,
        backoffUntil = backoffUntil?.let(Instant::ofEpochMilli)
    )
}

internal fun ManualEntry.toEntity() = ManualEntryEntity(
    id = id,
    provider = provider.key,
    windowType = windowType.name,
    utilizationPct = utilizationPct,
    note = note,
    resetsAt = resetsAt?.toEpochMilli(),
    createdAt = createdAt.toEpochMilli()
)

internal fun ManualEntryEntity.toModel(): ManualEntry? {
    val providerId = ProviderId.fromKey(provider) ?: return null
    val window = runCatching { WindowType.valueOf(windowType) }.getOrNull() ?: return null
    return ManualEntry(
        id = id,
        provider = providerId,
        windowType = window,
        utilizationPct = utilizationPct,
        note = note,
        resetsAt = resetsAt?.let(Instant::ofEpochMilli),
        createdAt = Instant.ofEpochMilli(createdAt)
    )
}

/** 手動記錄轉成 snapshot,讓它跟自動抓的資料走完全一樣的下游。 */
internal fun ManualEntry.toSnapshot() = UsageSnapshot(
    provider = provider,
    windowType = windowType,
    utilizationPct = utilizationPct,
    unit = UsageUnit.PERCENT,
    resetsAt = resetsAt,
    fetchedAt = createdAt,
    source = DataSource.MANUAL
)
