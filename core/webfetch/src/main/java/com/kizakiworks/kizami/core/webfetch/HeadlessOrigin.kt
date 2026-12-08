package com.kizakiworks.kizami.core.webfetch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.kizakiworks.kizami.connector.api.OriginFetcher
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 背景同步用的**看不見的 WebView**。
 *
 * 為什麼需要它:Grok 的用量只能用 gRPC-Web 在 grok.com 頁面內同源取得,
 * 而背景同步沒有畫面可用。沒有這條路的話,Grok 的數字只會在使用者手動
 * 重新登入時更新一次——那等於沒有儀表板。
 *
 * 為什麼這是安全且合理的:cookie 存在 app 全域的 [CookieManager] 裡,
 * 跟登入時那個 WebView 是同一份;我們只是再開一個沒有貼到畫面上的 WebView
 * 把同一個頁面載起來,好在裡面發那一次請求。沒有額外權限,也沒有多存任何東西。
 *
 * 用完一定要 [close]:WebView 是重量級物件,漏掉會一直佔著記憶體與一個 render process。
 */
class HeadlessOrigin private constructor(private val webView: WebView, val fetcher: WebViewFetcher) : AutoCloseable {

    override fun close() {
        fetcher.detach()
        // 這次造訪若讓 Cloudflare / grok.com 滾新了 cookie,它們現在只在記憶體裡。
        // 不 flush 的話行程一死就丟了,下次背景刷新又拿舊 cookie 去撞挑戰——
        // Grok 完全靠 CookieManager(不存靜態 cookie 字串),受這個影響最深
        runCatching { CookieManager.getInstance().flush() }
        Handler(Looper.getMainLooper()).post {
            runCatching {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    companion object {

        /**
         * 開一個看不見的 WebView、把 [origin] 載起來,回傳可用的同源管道。
         *
         * @return null 表示頁面在時限內沒載起來(離線、對方擋人),呼叫端應視為網路失敗。
         */
        @SuppressLint("SetJavaScriptEnabled")
        suspend fun open(
            context: Context,
            origin: String,
            timeoutMillis: Long = DEFAULT_LOAD_TIMEOUT_MILLIS
        ): HeadlessOrigin? {
            val main = Handler(Looper.getMainLooper())

            val created = withTimeoutOrNull(timeoutMillis) {
                suspendCancellableCoroutine<HeadlessOrigin?> { continuation ->
                    main.post {
                        val webView = WebView(context.applicationContext)
                        webView.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            userAgentString = HEADLESS_UA
                        }
                        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

                        val fetcher = WebViewFetcher(webView, origin)
                        fetcher.attach()

                        webView.webViewClient = object : WebViewClient() {
                            private var settled = false

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (settled) return
                                settled = true
                                if (continuation.isActive) {
                                    continuation.resume(HeadlessOrigin(webView, fetcher))
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                                error: android.webkit.WebResourceError?
                            ) {
                                // 只認主文件的失敗;子資源(廣告、字型)失敗不影響我們要發的請求
                                if (settled || request?.isForMainFrame != true) return
                                settled = true
                                fetcher.detach()
                                runCatching { webView.destroy() }
                                if (continuation.isActive) continuation.resume(null)
                            }

                            override fun onPageStarted(v: WebView?, u: String?, f: Bitmap?) = Unit
                        }

                        continuation.invokeOnCancellation {
                            main.post { runCatching { webView.destroy() } }
                        }
                        webView.loadUrl(origin)
                    }
                }
            }
            return created
        }

        /** 開一個、用完就關。連不上就把 null 交給 [block],由呼叫端決定怎麼回報。 */
        suspend fun <T> use(
            context: Context,
            origin: String,
            block: suspend (OriginFetcher?) -> T
        ): T {
            val session = open(context, origin)
            return try {
                block(session?.fetcher)
            } finally {
                session?.close()
            }
        }

        private const val DEFAULT_LOAD_TIMEOUT_MILLIS = 30_000L

        /** 跟登入時那個 WebView 用同一個 UA,免得對方把兩者當成不同裝置。 */
        private const val HEADLESS_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
