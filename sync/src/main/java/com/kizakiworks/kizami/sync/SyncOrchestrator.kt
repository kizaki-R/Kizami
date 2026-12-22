package com.kizakiworks.kizami.sync

import android.content.Context
import android.util.Log
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.connector.api.errorKey
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.oauth.OAuthFlow
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** 一次同步的結果,給呼叫端決定要不要顯示「已更新」或錯誤。 */
data class SyncReport(val attempted: Int, val succeeded: Int, val skipped: Int, val failures: Map<ProviderId, String>) {
    val hasFailures: Boolean get() = failures.isNotEmpty()
}

/**
 * 同步協調器。規則:
 *
 * - 每家並行,一家失敗不影響其他家
 * - **強制尊重 connector 的 minPollInterval**,即使使用者把間隔設得更短。
 *   例外是 `force`(下拉刷新 / widget ↻ / 詳情頁)——那只會由使用者親手觸發,
 *   下限擋的是自動排程,不是一個正在等結果的人。force 之前不略過這條,
 *   結果是 15 分鐘內下拉刷新靜默無作為,畫面也不說為什麼
 * - 429 → 記 backoff,期間直接跳過(Claude 至少停 30 分鐘)
 * - 失敗**絕不清空舊資料**,只累加失敗次數
 */
class SyncOrchestrator(
    private val graph: DataGraph,
    private val registry: ConnectorRegistry,
    private val now: () -> Instant = Instant::now
) {

    private val tokens = TokenRefresher(
        load = graph.credentials::load,
        save = graph.credentials::save,
        exchange = { config, refreshToken -> OAuthFlow.refresh(config, refreshToken) }
    )

    suspend fun syncAll(force: Boolean = false): SyncReport = coroutineScope {
        val settings = graph.settings.current()
        val providers = settings.visibleProviders

        val results = providers.map { provider ->
            async { provider to syncProvider(provider, force) }
        }.awaitAll()

        val failures = results.mapNotNull { (provider, outcome) ->
            (outcome as? Outcome.Failed)?.let { provider to it.errorKey }
        }.toMap()

        SyncReport(
            attempted = results.count { it.second !is Outcome.Skipped },
            succeeded = results.count { it.second is Outcome.Updated },
            skipped = results.count { it.second is Outcome.Skipped },
            failures = failures
        )
    }

    /** 一家出了沒料到的例外(資料庫、Keystore…)只算那一家失敗,不能連累其他家或讓 app 閃退。 */
    suspend fun syncProvider(provider: ProviderId, force: Boolean = true): Outcome = guarded(
        onError = { error ->
            // 只記類別名:例外訊息可能夾帶請求內容
            Log.e(LOG_TAG, "sync failed for ${provider.key}: ${error.javaClass.name}")
            runCatching { graph.providerState.recordFailure(provider, UNKNOWN_ERROR, null, now()) }
            Outcome.Failed(UNKNOWN_ERROR)
        }
    ) { syncOne(provider, force) }

    private suspend fun syncOne(provider: ProviderId, force: Boolean): Outcome {
        val at = now()
        val state = graph.providerState.get(provider)

        if (state.killSwitched) return Outcome.Skipped("kill_switched")

        val credentials = tokens.current(provider, registry.automatic(provider)?.credentialSpec()?.oauth, at)
        val useAutomatic = credentials != null && registry.hasAutomatic(provider)
        val connector = registry.resolve(provider, useAutomatic)

        // force 一律來自使用者親手觸發的單次動作,跳過頻率保護;
        // 自動排程(force = false)才需要被 backoff 與輪詢下限擋住
        if (connector.tier != SourceTier.MANUAL && !force) {
            if (state.backoffUntil?.isAfter(at) == true) {
                return Outcome.Skipped("backoff")
            }
            if (tooSoon(connector, state.lastSuccessAt, at)) {
                return Outcome.Skipped("min_poll_interval")
            }
        }

        val result = connector.fetchUsage(credentials ?: Credentials.None)

        return when (result) {
            is ConnectorResult.Success -> {
                if (result.value.isEmpty()) {
                    Outcome.Skipped("no_data")
                } else {
                    graph.usage.record(result.value)
                    graph.providerState.recordSuccess(provider, at)
                    Outcome.Updated
                }
            }

            is ConnectorResult.RateLimited -> {
                // 端點沒給 Retry-After 時用保守值:被封數小時的代價遠大於晚半小時更新
                val backoff = result.retryAfter ?: DEFAULT_RATE_LIMIT_BACKOFF
                graph.providerState.recordFailure(provider, "rate_limited", backoff, at)
                Outcome.Failed("rate_limited")
            }

            is ConnectorResult.EndpointChanged -> {
                // 這條半官方管道大概是改版了,停掉自動同步但保留舊資料與手動路徑
                graph.providerState.killSwitch(provider, "endpoint_changed")
                Outcome.Failed("endpoint_changed")
            }

            else -> {
                val key = result.errorKey ?: UNKNOWN_ERROR
                graph.providerState.recordFailure(provider, key, backoffFor(key), at)
                Outcome.Failed(key)
            }
        }
    }

    private fun tooSoon(connector: UsageConnector, lastSuccess: Instant?, at: Instant): Boolean {
        if (lastSuccess == null) return false
        if (connector.minPollInterval.isZero) return false
        return Duration.between(lastSuccess, at) < connector.minPollInterval
    }

    private fun backoffFor(errorKey: String): Duration? = when (errorKey) {
        "network_error" -> Duration.ofMinutes(5)
        "server_error" -> Duration.ofMinutes(10)
        // 憑證過期不該 backoff:使用者一重新連接就該立刻能同步
        else -> null
    }

    sealed interface Outcome {
        data object Updated : Outcome
        data class Skipped(val reason: String) : Outcome
        data class Failed(val errorKey: String) : Outcome
    }

    companion object {
        private const val LOG_TAG = "KizamiSync"
        private const val UNKNOWN_ERROR = "unknown"
        private val DEFAULT_RATE_LIMIT_BACKOFF: Duration = Duration.ofMinutes(30)

        fun from(context: Context): SyncOrchestrator {
            val app = context.applicationContext
            return SyncOrchestrator(
                graph = DataGraph.get(app),
                registry = ConnectorRegistry.get()
            )
        }
    }
}

/** 跑 [block],例外交給 [onError] 變成結果。取消不是失敗,一定要往外傳,否則協程停不下來。 */
internal suspend fun <T> guarded(onError: suspend (Throwable) -> T, block: suspend () -> T): T =
    runCatching { block() }.getOrElse { error ->
        if (error is CancellationException) throw error
        onError(error)
    }
