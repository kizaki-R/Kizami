package com.kizakiworks.kizami.sync

import android.content.Context
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.OriginBoundConnector
import com.kizakiworks.kizami.connector.api.OriginFetcher
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.connector.api.errorKey
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.recordDetectedPlan
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.oauth.OAuthFlow
import com.kizakiworks.kizami.core.oauth.OAuthResult
import com.kizakiworks.kizami.core.webfetch.HeadlessOrigin
import java.time.Duration
import java.time.Instant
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
    private val now: () -> Instant = Instant::now,
    /**
     * 需要「在網站頁面內」才抓得到的家(見 [OriginBoundConnector])在背景同步時
     * 用什麼管道。`:app` 接的是無畫面 WebView;測試傳 null 就退回純 OkHttp 路徑。
     */
    private val originFetchers: OriginFetcherProvider? = null
) {

    /**
     * 依來源開一條同源管道。開不起來(離線、被擋)就把 null 交給 [block]。
     *
     * 不是 `fun interface`:方法帶泛型參數,SAM 轉換不支援。
     */
    interface OriginFetcherProvider {
        suspend fun <T> withOrigin(origin: String, block: suspend (OriginFetcher?) -> T): T
    }

    suspend fun syncAll(force: Boolean = false): SyncReport = coroutineScope {
        val settings = graph.settings.current()
        val providers = settings.visibleProviders

        val results = providers.map { provider ->
            async { provider to syncOne(provider, force) }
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

    suspend fun syncProvider(provider: ProviderId, force: Boolean = true): Outcome =
        syncOne(provider, force)

    private suspend fun syncOne(provider: ProviderId, force: Boolean): Outcome {
        val at = now()
        val state = graph.providerState.get(provider)

        if (state.killSwitched) return Outcome.Skipped("kill_switched")

        val credentials = graph.credentials.load(provider)?.let { refreshIfNeeded(provider, it, at) }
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

        val result = fetch(connector, credentials ?: Credentials.None)

        return when (result) {
            is ConnectorResult.Success -> {
                if (result.value.isEmpty()) {
                    Outcome.Skipped("no_data")
                } else {
                    graph.usage.record(result.value)
                    // 方案等級是跟這批用量同一份回應讀到的,順路寫進 subscriptions 表。
                    // 使用者自己選過的方案不會被動到,規則在 DetectedPlan
                    result.value.firstNotNullOfOrNull { it.planName }
                        ?.let { graph.recordDetectedPlan(provider, it) }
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
                if (result.detail.startsWith(WALK_MARKER)) {
                    // 「還在頁面裡找路」不是改版。走訪要靠連續多次輪詢才走得完,
                    // 而背景同步一次只跑一輪——把它當成端點失效會直接 kill switch,
                    // 那是一扇單向門:使用者得手動重新連接才救得回來
                    graph.providerState.recordFailure(provider, "network_error", backoffFor("network_error"), at)
                    Outcome.Failed("network_error")
                } else {
                    // 這條半官方管道大概是改版了,停掉自動同步但保留舊資料與手動路徑
                    graph.providerState.killSwitch(provider, "endpoint_changed")
                    Outcome.Failed("endpoint_changed")
                }
            }

            else -> {
                val key = result.errorKey ?: "unknown"
                graph.providerState.recordFailure(provider, key, backoffFor(key), at)
                Outcome.Failed(key)
            }
        }
    }

    /**
     * 抓一次用量。
     *
     * 先走 connector 自己的路(多半是 OkHttp 帶 cookie),**只在它回報憑證失效、
     * 而這家又是「必須在頁面內才抓得到」的家**時,才開一個無畫面 WebView 重試一次。
     *
     * 為什麼不是一律用 WebView:那是重量級的東西(一個 render process),
     * 能用 OkHttp 解決的就不該付這個代價。而為什麼非有這條退路不可:
     * Grok 的 gRPC-Web 根本不可能從 app 外面打,沒有它那家的數字永遠不會更新。
     */
    private suspend fun fetch(
        connector: UsageConnector,
        credentials: Credentials
    ): ConnectorResult<List<UsageSnapshot>> {
        val direct = connector.fetchUsage(credentials)
        if (direct !is ConnectorResult.AuthExpired) return direct

        val originBound = connector as? OriginBoundConnector ?: return direct
        val provider = originFetchers ?: return direct

        return provider.withOrigin(originBound.origin) { fetcher ->
            // 頁面載不起來跟「憑證真的過期了」是兩件事,別把離線說成要重新登入
            fetcher?.let { originBound.fetchUsageVia(it) }
                ?: ConnectorResult.NetworkError("could not open ${originBound.origin}")
        }
    }

    /**
     * OAuth token 快過期就先換一張。
     *
     * 這是 OAuth 相對於「貼 token」最實際的好處:access token 幾小時就過期,
     * 有 refresh token 就能自己續,使用者不必每天重新連接一次。
     * 換失敗**不清掉舊憑證**——可能只是暫時連不上,清掉就等於逼使用者重登。
     */
    private suspend fun refreshIfNeeded(
        provider: ProviderId,
        credentials: Credentials,
        at: Instant
    ): Credentials {
        if (credentials !is Credentials.OAuthToken || !credentials.needsRefresh(at)) return credentials
        val config = registry.automatic(provider)?.credentialSpec()?.oauth ?: return credentials
        val token = credentials.refreshToken ?: return credentials

        return when (val result = OAuthFlow.refresh(config, token)) {
            is OAuthResult.Success -> {
                // 有些 provider 換發時不回新的 refresh token,那就沿用舊的
                val renewed = result.credentials.copy(
                    refreshToken = result.credentials.refreshToken ?: token
                )
                graph.credentials.save(provider, renewed)
                renewed
            }

            // refresh token 被撤銷了:交給下游打端點時拿 401,UI 才會正確引導重新登入
            OAuthResult.Rejected -> credentials
            is OAuthResult.Unexpected -> credentials
            is OAuthResult.NetworkError -> credentials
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
        private val DEFAULT_RATE_LIMIT_BACKOFF: Duration = Duration.ofMinutes(30)

        /** connector 用這個開頭表示「剛點進下一層,還沒放棄」(見 feature:onboarding 的 WALKING)。 */
        private const val WALK_MARKER = "OPENED"

        fun from(context: Context): SyncOrchestrator {
            val app = context.applicationContext
            return SyncOrchestrator(
                graph = DataGraph.get(app),
                registry = ConnectorRegistry.get(),
                originFetchers = object : OriginFetcherProvider {
                    override suspend fun <T> withOrigin(
                        origin: String,
                        block: suspend (OriginFetcher?) -> T
                    ): T = HeadlessOrigin.use(app, origin, block)
                }
            )
        }
    }
}
