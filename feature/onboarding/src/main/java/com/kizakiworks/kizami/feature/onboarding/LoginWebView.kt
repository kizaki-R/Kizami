package com.kizakiworks.kizami.feature.onboarding

import android.annotation.SuppressLint
import android.content.Context
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * 登入用 WebView 的設定。三家(Claude / Codex / Grok)的登入都走這裡——
 * 因為用量必須在**登入後的那個頁面內**同源取得(見 [WebLoginOverlay]),
 * Custom Tabs 那種獨立瀏覽器沙箱拿不到頁面裡的東西。
 *
 * 這裡每一行都是為了修一個實際遇到的問題,不是抄來的樣板:
 *
 * 1. **`LAYER_TYPE_HARDWARE`** — 保留,但注意:它救不了 `Dialog`。Dialog 是另一個
 *    window,沒有硬體加速時這個 flag 會**靜默降級成軟體渲染**,grok.com 的主體
 *    照樣一片黑。真正的修法是根本不放進 Dialog——
 *    見 [WebLoginOverlay] 的說明(T-34)。
 * 2. **行動版 Chrome 的 User-Agent** — 預設的 Android WebView UA 會被不少站台判定成
 *    非正規瀏覽器而降級或直接擋掉,登入頁常常因此白/黑屏。
 * 3. **`setSupportMultipleWindows`** — grok.com 走 X SSO 會用 `window.open` 開新視窗。
 *    不接 `onCreateWindow` 的話那次點擊就石沉大海,畫面停在原地。
 *    這裡把新視窗導回同一個 WebView,流程才走得下去。
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configureForLogin(
    onNavigate: (String) -> Boolean,
    onLoadingChanged: (Boolean) -> Unit,
    onPageSettled: (String?) -> Unit,
    /**
     * ChatGPT 在 MIUI 上要用軟體渲染。某些小米的 WebView 版本會用過期的全螢幕邊界
     * 把 ChatGPT 的登入畫面合成到 Compose 上面,結果是畫面亂掉、觸控座標對不上。
     * 軟體渲染犧牲一點流暢度換正確,而登入只有短短幾十秒。
     */
    softwareLayer: Boolean = false
) {
    setLayerType(if (softwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE, null)

    with(settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        loadWithOverviewMode = true
        useWideViewPort = true
        userAgentString = DESKTOP_CLASS_UA
    }

    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(this@configureForLogin, true)
    }

    webChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            // 把 window.open 的目標接回同一個 WebView,而不是開一個看不見的新視窗
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val popup = WebView(view?.context ?: return false).apply {
                settings.javaScriptEnabled = true
                settings.userAgentString = DESKTOP_CLASS_UA
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        popupView: WebView?,
                        url: String?
                    ): Boolean {
                        url?.let { view.loadUrl(it) }
                        return true
                    }
                }
            }
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }
    }

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: android.webkit.WebResourceRequest?
        ): Boolean {
            val url = request?.url ?: return false
            // grok.com 會用 intent:// 把使用者踢去原生 Grok app。那一跳出去,
            // 登入就發生在別的 app 裡,我們的 WebView 永遠等不到 session。
            // 非 http(s) 一律擋下——登入該在這個頁面裡完成
            if (url.scheme != "http" && url.scheme != "https") return true
            // iframe 的導航(登入頁常內嵌驗證框)不代表主頁面要換掉,
            // 不該觸發「頁面要沒了」的收尾動作
            if (!request.isForMainFrame) return false
            return onNavigate(url.toString())
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            onLoadingChanged(true)
            url?.let(onNavigate)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            onLoadingChanged(false)
            onPageSettled(url)
        }
    }

    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )
}

internal fun newLoginWebView(context: Context): WebView = WebView(context)

/**
 * 這個 UA 讓站台把我們當成一般的行動版 Chrome。
 * 不是為了偽裝成別人,是為了不要被當成不支援的瀏覽器而收到降級頁面。
 */
private const val DESKTOP_CLASS_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"
