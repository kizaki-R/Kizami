package com.kizakiworks.kizami.core.webfetch

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.kizakiworks.kizami.connector.api.OriginFetcher
import com.kizakiworks.kizami.connector.api.OriginRequest
import com.kizakiworks.kizami.connector.api.OriginResponse
import com.kizakiworks.kizami.connector.api.OriginScriptRunner
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/**
 * 在**已登入的 WebView 內**用網頁自己的 `fetch()` 發同源請求。
 *
 * 這是整條 usage bridge 的核心:三家的用量端點都是網頁打給自己後端的內部路由,
 * 從 app 外面用 OkHttp 帶 cookie 去打會被擋(Cloudflare 指紋、gRPC-Web 協定)。
 * 在頁面裡發就沒有這個問題——對後端而言,那就是網頁本人在講話。
 *
 * 責任邊界:這個類別只管「把請求送出去、把位元組帶回來」。
 * 它不認得任何一家 provider,也不解析任何回應。
 *
 * 執行緒:WebView 的 API 只能在主執行緒碰,所以 [fetch] 內部自己切回主執行緒;
 * 呼叫端可以在任何 dispatcher 上 await。
 */
class WebViewFetcher(private val webView: WebView, override val origin: String, private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS) :
    OriginFetcher,
    OriginScriptRunner {

    private val pending = ConcurrentHashMap<String, (Result) -> Unit>()
    private val counter = AtomicLong()
    private val main = Handler(Looper.getMainLooper())

    private data class Result(val status: Int, val body: String, val error: String)

    /**
     * JS 回呼的落點。**只回報結果、不接受任何指令**——
     * 頁面(或頁面上的第三方腳本)能透過這個介面做的事,僅止於讓某一次
     * 我們自己發起的請求提早結束。
     */
    private inner class Bridge {
        @JavascriptInterface
        fun onResult(requestId: String, status: Int, body: String, error: String) {
            // remove 而不是 get:同一個 id 只認第一次回報,重複呼叫直接被丟掉
            pending.remove(requestId)?.invoke(Result(status, body, error))
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    fun attach() {
        main.post {
            webView.settings.javaScriptEnabled = true
            webView.addJavascriptInterface(Bridge(), BRIDGE_NAME)
        }
    }

    /** 頁面關掉時務必呼叫:拔掉 JS 介面並讓所有還在等的請求收斂成傳輸失敗。 */
    fun detach() {
        main.post { runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) } }
        abortPending("fetcher detached")
    }

    /**
     * 主框架導航時呼叫:舊頁面的 JS 環境已被銷毀,在飛的 `fetch()` 永遠不會回報,
     * 放著不管就得等滿 [timeoutMillis]。登入流程裡這段死時間會蓋住「登入剛完成」
     * 的那幾次輪詢——使用者登入成功了,app 卻像沒看見。
     */
    fun abortPending(reason: String) {
        pending.keys.toList().forEach { id ->
            pending.remove(id)?.invoke(Result(0, "", reason))
        }
    }

    override suspend fun fetch(request: OriginRequest): OriginResponse {
        val requestId = "gauge-${counter.incrementAndGet()}"

        val result = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<Result> { continuation ->
                pending[requestId] = { continuation.resume(it) }
                continuation.invokeOnCancellation { pending.remove(requestId) }

                val script = FetchScript.build(requestId, request, BRIDGE_NAME)
                main.post {
                    // evaluateJavascript 只在頁面還活著時有意義;WebView 已銷毀會丟例外
                    val posted = runCatching { webView.evaluateJavascript(script, null) }
                    if (posted.isFailure) {
                        pending.remove(requestId)?.invoke(
                            Result(0, "", posted.exceptionOrNull()?.message ?: "webview gone")
                        )
                    }
                }
            }
        } ?: run {
            pending.remove(requestId)
            return OriginResponse.transportFailure("timed out after ${timeoutMillis}ms")
        }

        if (result.status == 0) {
            return OriginResponse.transportFailure(result.error.ifBlank { "fetch failed" })
        }

        val bytes = if (request.binaryResponse) {
            Base64.decode(result.body)
        } else {
            result.body.toByteArray(Charsets.UTF_8)
        }
        return OriginResponse(result.status, bytes)
    }

    /**
     * 在頁面裡跑一段腳本並取回它的值。
     *
     * `evaluateJavascript` 回來的東西是**JSON 編碼過的**——字串會多一層引號與跳脫。
     * 這裡把那層剝掉再交出去,呼叫端拿到的就是腳本真正回傳的字串。
     */
    override suspend fun evaluate(script: String): String? {
        val raw = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<String?> { continuation ->
                main.post {
                    val posted = runCatching {
                        webView.evaluateJavascript(script) { value ->
                            if (continuation.isActive) continuation.resume(value)
                        }
                    }
                    if (posted.isFailure && continuation.isActive) continuation.resume(null)
                }
            }
        } ?: return null

        if (raw == "null" || raw.isBlank()) return null
        return if (raw.length >= 2 && raw.first() == '"' && raw.last() == '"') {
            runCatching { json.parseToJsonElement(raw).jsonPrimitive.content }.getOrNull()
        } else {
            raw
        }
    }

    private companion object {
        /** 頁面上看得到這個名字,所以取一個不會跟站台自己的變數撞的。 */
        const val BRIDGE_NAME = "__gaugeBridge"
        const val DEFAULT_TIMEOUT_MILLIS = 20_000L
        val json = Json { ignoreUnknownKeys = true }
    }
}
