package com.kizakiworks.kizami.feature.onboarding

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GhostButton
import com.kizakiworks.kizami.core.designsystem.component.IconTapTarget
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.webfetch.WebViewFetcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 在 app 內登入該家網站,然後**在同一個頁面裡真的抓一次用量**。
 *
 * 為什麼登入非得在 app 自己的 WebView 裡(而不是 Custom Tabs):
 * 這三家的用量都不是公開 API,而是網頁打給自己後端的內部路由——
 * Claude 要頁面裡的 sessionKey、Codex 要同源的 `/api/auth/session`、
 * Grok 要在頁面內發 gRPC-Web。Custom Tabs 是獨立的瀏覽器沙箱,
 * 這些東西一個都拿不到。
 *
 * **關閉條件只有一個:真的收到一份用量回應**([OnboardingViewModel.onWebPageSettled])。
 * 舊版是「cookie 夠長就當作登入成功」,結果未登入也顯示已找到 session——
 * 猜測式的判斷在這裡沒有存在價值,因為真正的答案(用量端點的回應)本來就拿得到。
 *
 * **為什麼是全螢幕覆蓋層而不是 `Dialog`**:WebView 在 Compose `Dialog` 的獨立 window
 * 裡沒有硬體加速,`LAYER_TYPE_HARDWARE` 會靜默降級成軟體渲染,
 * grok.com 的主體因此整片黑。畫在 Activity 自己的 window 上才是根治。
 */
@Composable
fun WebLoginOverlay(
    flow: LoginFlow.WebLogin,
    onFetcherReady: (com.kizakiworks.kizami.connector.api.OriginFetcher?) -> Unit,
    onPageSettled: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** MIUI 的 WebView 合成 ChatGPT 登入頁會出錯,那家改用軟體渲染。 */
    softwareLayer: Boolean = flow.domain.contains("chatgpt")
) {
    val colors = GaugeTheme.colors
    var loading by remember { mutableStateOf(true) }
    val cookieManager = remember { CookieManager.getInstance() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var activeFetcher by remember { mutableStateOf<WebViewFetcher?>(null) }
    val usageHost = remember(flow.domain) { flow.domain.trimEnd('/') }

    // 離開時把 cookie 寫回磁碟,不然剛登入的 session 可能還在記憶體裡就被丟掉
    DisposableEffect(Unit) {
        onDispose { runCatching { cookieManager.flush() } }
    }

    /**
     * **輪詢,不是等事件。** 這三家都是 SPA:使用者登入完成後畫面整個換掉,
     * 但 `onPageFinished` 不會再觸發一次——只靠頁面事件的話,登入成功的那一刻
     * 我們根本不會去問用量,使用者就卡在「請登入」。
     *
     * 只有 WebView 真的停在用量所在的網域時才試(Grok 的登入在 accounts.x.ai,
     * 在那裡發同源請求會打到錯的主機)。重入由 ViewModel 擋。
     */
    LaunchedEffect(flow.domain, flow.phase) {
        // 已經問出明確答案的狀態不再自動重試:再問一百次也是同樣的回答,
        // 只是白白打對方的端點。使用者按「重新檢查」才會再試
        if (flow.phase == WebLoginPhase.NO_USAGE || flow.phase == WebLoginPhase.ENDPOINT_CHANGED) {
            return@LaunchedEffect
        }
        while (isActive) {
            val host = webView?.url
                ?.let { runCatching { Uri.parse(it).host }.getOrNull() }
                .orEmpty()
            if (host == usageHost || host.endsWith(".$usageHost")) {
                onPageSettled(cookieManager.getCookie(flow.origin).orEmpty())
            }
            delay(POLL_INTERVAL_MILLIS)
        }
    }

    BackHandler { onDismiss() }

    Column(
        modifier
            .fillMaxSize()
            .background(colors.bgBase)
            .padding(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTapTarget(
                icon = GaugeIcons.Close,
                contentDescription = stringResource(R.string.onboarding_login_close),
                onClick = onDismiss
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.onboarding_login_title, flow.domain),
                    style = GaugeTheme.typography.body,
                    color = colors.textPrimary
                )
                // 狀態只放在標題底下一行,**絕不蓋住 WebView**——
                // 蓋住的話一旦狀態判斷失準,使用者就只會看到一片黑
                Text(
                    text = stringResource(phaseText(flow.phase, loading)),
                    style = GaugeTheme.typography.micro,
                    color = when (flow.phase) {
                        WebLoginPhase.ENDPOINT_CHANGED -> colors.critical
                        WebLoginPhase.NO_USAGE, WebLoginPhase.RETRYABLE -> colors.warn
                        WebLoginPhase.WALKING -> colors.accent
                        else -> colors.textTertiary
                    }
                )
                // 讀 DOM 的家(Gemini)沒有端點文件可以對照,診斷訊息就是唯一的線索。
                // 顯示在畫面上而不是寫進 log——出問題的時候使用者手上就有答案
                flow.detail?.let { detail ->
                    Text(
                        text = detail,
                        style = GaugeTheme.typography.micro,
                        color = colors.textTertiary,
                        // 探針階段這行是唯一的線索,截成三行等於看不到重點。
                        // 這是暫時的:Gemini 的解析寫出來之後就該調回去
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { context ->
                newLoginWebView(context).apply {
                    val fetcher = WebViewFetcher(this, flow.origin)
                    fetcher.attach()
                    activeFetcher = fetcher
                    onFetcherReady(fetcher)
                    configureForLogin(
                        onNavigate = {
                            // 導航 = 舊頁面的 JS 環境沒了,在飛的同源請求不會再回報。
                            // 立刻收斂成失敗,否則要等滿 20 秒逾時——而那段期間
                            // ViewModel 的重入鎖會把「登入剛完成」的輪詢全部丟掉,
                            // 使用者登入成功了 app 卻像沒看見
                            fetcher.abortPending("page navigated")
                            false
                        },
                        onLoadingChanged = { loading = it },
                        // 抓用量交給上面的輪詢;頁面事件只負責關掉載入指示
                        onPageSettled = {},
                        softwareLayer = softwareLayer
                    )
                    webView = this
                    loadUrl(flow.loginUrl)
                }
            },
            onRelease = {
                onFetcherReady(null)
                activeFetcher?.detach()
                activeFetcher = null
                webView = null
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 自動偵測沒接住時的退路(有些站台登入後不換頁,只換畫面內容)
            GhostButton(
                text = stringResource(R.string.onboarding_web_recheck),
                icon = GaugeIcons.Check,
                onClick = { onPageSettled(cookieManager.getCookie(flow.origin).orEmpty()) }
            )
            Text(
                text = stringResource(R.string.onboarding_cookie_privacy),
                style = GaugeTheme.typography.micro,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 1.2 秒:夠快讓登入完成後幾乎立刻接上,又不會把用量端點打成 DDoS。 */
private const val POLL_INTERVAL_MILLIS = 1_200L

private fun phaseText(phase: WebLoginPhase, loading: Boolean): Int = when {
    loading && phase == WebLoginPhase.SIGNING_IN -> R.string.onboarding_login_loading
    phase == WebLoginPhase.SIGNING_IN -> R.string.onboarding_web_sign_in_hint
    phase == WebLoginPhase.CHECKING -> R.string.onboarding_web_checking
    phase == WebLoginPhase.WALKING -> R.string.onboarding_web_walking
    phase == WebLoginPhase.NO_USAGE -> R.string.onboarding_web_no_usage
    phase == WebLoginPhase.ENDPOINT_CHANGED -> R.string.onboarding_web_endpoint_changed
    else -> R.string.onboarding_web_retryable
}
