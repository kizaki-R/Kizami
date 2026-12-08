package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.OriginBoundConnector
import com.kizakiworks.kizami.connector.api.OriginFetcher
import com.kizakiworks.kizami.connector.api.OriginScriptRunner
import com.kizakiworks.kizami.core.model.Capability
import com.kizakiworks.kizami.core.model.CredentialField
import com.kizakiworks.kizami.core.model.CredentialFieldType
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

/**
 * Gemini —— **在已登入的 gemini.google.com 頁面裡讀用量**。
 *
 * 所以這家跟 Claude / ChatGPT / Grok 一樣走 [OriginBoundConnector],差別只在:
 * 那三家有內部路由可以 `fetch()`,**Gemini 沒有**——數字只存在已經畫出來的畫面上,
 * 只能靠 [OriginScriptRunner] 讀 DOM。讀 DOM 比打端點脆弱得多(對方改版面就壞),
 * 這是沒有選擇之下的選擇,不是偷懶。
 *
 * ⚠ **目前是探針階段**:我們手上還沒有一份真實頁面的樣本,所以 [GeminiProbe] 會把
 * 頁面上「長得像配額」的文字帶回 UI(會自己回報的探針)。看到真實輸出之後,
 * 才輪得到寫真正的解析。在那之前**不要猜著寫死選擇器**。
 */
class GeminiConnector(private val now: () -> Instant = Instant::now) : OriginBoundConnector {

    override val providerId = ProviderId.GEMINI

    override val tier = SourceTier.SEMI_OFFICIAL

    override val capabilities = setOf(Capability.USAGE_PERCENT, Capability.RESET_TIME, Capability.MULTI_WINDOW)

    override val minPollInterval: Duration = Duration.ofMinutes(15)

    override val origin: String = ORIGIN

    override suspend fun testConnection(credentials: Credentials): ConnectorResult<Unit> =
        when (val r = fetchUsage(credentials)) {
            is ConnectorResult.Success -> ConnectorResult.Success(Unit)
            is ConnectorResult.AuthExpired -> r
            is ConnectorResult.RateLimited -> r
            is ConnectorResult.EndpointChanged -> r
            is ConnectorResult.NetworkError -> r
            is ConnectorResult.ServerError -> r
        }

    /**
     * 背景同步:讀 DOM 需要一個真的把頁面畫出來的 WebView,cookie 帶著打 HTTP 是拿不到的
     * (回來的是還沒執行 JS 的骨架)。所以這裡誠實地回 AuthExpired——
     * `SyncOrchestrator` 看到 [OriginBoundConnector] + AuthExpired 會改用無畫面 WebView
     * 重試一次,那條路才有機會。跟 Grok 同一個道理。
     */
    override suspend fun fetchUsage(credentials: Credentials): ConnectorResult<List<UsageSnapshot>> =
        ConnectorResult.AuthExpired()

    /**
     * 走到用量頁並讀數字。
     *
     * **為什麼這裡自己迴圈**:用量藏在兩層選單後面(主選單 → 設定 → 用量限制),
     * 一次 `evaluate` 只點得動一步。登入畫面有 1.2 秒的輪詢,多問幾次就走到了;
     * 但**背景同步與下拉刷新只呼叫這個方法一次**——如果每次只走一步就回報「還在路上」,
     * 那兩條路永遠到不了終點。所以走訪的迴圈屬於 connector,不屬於 UI。
     */
    override suspend fun fetchUsageVia(fetcher: OriginFetcher): ConnectorResult<List<UsageSnapshot>> {
        // 沒有內部路由可打,所以這家**只能**走腳本這條路。轉不到就老實說做不到,
        // 不要退回去打某個猜出來的網址(試過,是 404)
        val runner = fetcher as? OriginScriptRunner
            ?: return ConnectorResult.EndpointChanged("gemini needs a script runner, got ${fetcher::class.simpleName}")

        var last: GeminiUsageParser.Scan? = null

        repeat(MAX_WALK_STEPS) { step ->
            val raw = runner.evaluate(GeminiProbe.scanScript())
                ?: return ConnectorResult.NetworkError("probe did not run (page gone?)")

            val scan = GeminiUsageParser.parseScan(raw)
                ?: return ConnectorResult.EndpointChanged("probe returned unreadable json: ${raw.take(DETAIL_CHARS)}")
            last = scan

            // 還在登入頁 = 使用者還沒登入完,那是常態不是故障。報成 EndpointChanged
            // 會讓 orchestrator kill switch 這家,而那是一扇單向門
            if (!scan.signedIn) return ConnectorResult.AuthExpired()

            // 到站了:用量卡就在眼前
            GeminiUsageParser.parseCards(scan.cards, scan.plan, now())
                ?.let { return ConnectorResult.Success(it) }

            // 沒東西可點又沒讀到數字 = 走不下去了,再等也沒用
            if (scan.walked.isBlank()) {
                return ConnectorResult.EndpointChanged(scan.describe().take(DETAIL_CHARS))
            }

            // 點完要給 Angular 換頁的時間。最後一步不必等——反正等完也不會再問了
            if (step < MAX_WALK_STEPS - 1) delay(STEP_SETTLE_MILLIS)
        }

        // 步數用完還沒到。用 WALK_MARKER 開頭跟「真的壞了」區分開:
        // 少了這個標記,orchestrator 會把它當端點改版而 kill switch 整條管道(單向門)
        return ConnectorResult.EndpointChanged(
            "$WALK_MARKER gave up after $MAX_WALK_STEPS steps; last: ${last?.describe().orEmpty().take(DETAIL_CHARS)}"
        )
    }

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.SESSION_COOKIE,
        fields = listOf(
            // hint 就是 onboarding 要開哪個網域的登入頁,不是給人看的提示字
            CredentialField(FIELD_COOKIE, "gemini_cookie", CredentialFieldType.COOKIE_CAPTURE, hint = COOKIE_DOMAIN)
        ),
        instructionsKey = "gemini_instructions",
        riskNoticeKey = "gemini_risk",
        oauth = null
    )

    companion object {
        const val FIELD_COOKIE = "cookie"
        private const val ORIGIN = "https://gemini.google.com"
        private const val COOKIE_DOMAIN = "gemini.google.com"

        /** 探針階段刻意放寬:這行字是唯一的線索,截太短等於白跑一趟。 */
        private const val DETAIL_CHARS = 900

        /**
         * 「還在往用量頁走」的前綴。`SyncOrchestrator` 與 onboarding 都靠它把
         * 走訪中途跟真正的端點失效分開——後者會踩 kill switch,那是一扇單向門。
         * 三處必須一致,改動時一起改。
         */
        private const val WALK_MARKER = "OPENED"

        /**
         * 走訪的步數上限。實際只要三步(主選單 → 設定 → 用量限制),
         * 多留一點餘裕給版面改動,但**必須有上限**——沒有的話,對方改版之後
         * 這裡會變成一個在別人網站上無限點擊的迴圈。
         */
        private const val MAX_WALK_STEPS = 6

        /** 點完等 Angular 換頁。跟登入畫面的輪詢同一個節奏,那個值是實機調出來的。 */
        private const val STEP_SETTLE_MILLIS = 1_200L
    }
}
