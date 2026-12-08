package com.kizakiworks.kizami.connector.api

import com.kizakiworks.kizami.core.model.UsageSnapshot

/**
 * **在使用者已登入的網站來源(origin)內發請求**的管道。
 *
 * 為什麼需要這個抽象:三家的用量端點都不是給外部呼叫的 API,而是網頁自己打給
 * 自己後端的內部路由。從 app 用 OkHttp 帶 cookie 去打,會踩到兩件事——
 * Cloudflare 的瀏覽器指紋檢查,以及 gRPC-Web 這種只有網頁前端在講的協定。
 * 真正可靠的做法是**在那個網站的 WebView 裡用網頁自己的 `fetch()` 發**,
 * 瀏覽器會自動帶上 cookie、正確的 `Origin` / `Sec-Fetch-*`,對後端來說就是網頁本人。
 *
 * 這個介面刻意只描述「送一個請求、拿回狀態碼與位元組」,不碰 Android WebView——
 * connector 模組因此仍然是純 JVM、可單元測試的;WebView 實作在 `core:webfetch`。
 */
interface OriginFetcher {

    /** 這個 fetcher 綁在哪個來源(例如 `https://grok.com`)。 */
    val origin: String

    suspend fun fetch(request: OriginRequest): OriginResponse
}

data class OriginRequest(
    /** 相對路徑(`/api/organizations`)。刻意不收絕對網址——跨來源就不是同源請求了。 */
    val path: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    /** 回應是二進位(gRPC-Web)還是文字(JSON)。 */
    val binaryResponse: Boolean = false
) {
    override fun equals(other: Any?) = other is OriginRequest &&
        path == other.path &&
        method == other.method &&
        headers == other.headers &&
        binaryResponse == other.binaryResponse &&
        (body?.contentEquals(other.body) ?: (other.body == null))

    override fun hashCode(): Int {
        var result = path.hashCode()
        result = 31 * result + method.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        result = 31 * result + binaryResponse.hashCode()
        return result
    }
}

/**
 * 同源請求的結果。
 *
 * [status] 0 表示請求根本沒送成功(網路斷線、頁面被關掉、JS 被擋),
 * 這跟「伺服器回了錯誤碼」是不同的事,連錯誤映射也不同——前者是 NetworkError,
 * 後者才輪得到 AuthExpired / ServerError。
 */
data class OriginResponse(val status: Int, val body: ByteArray, val detail: String? = null) {
    val text: String get() = body.toString(Charsets.UTF_8)

    val isOk: Boolean get() = status in HTTP_OK_RANGE

    val isUnauthorized: Boolean get() = status == HTTP_UNAUTHORIZED || status == HTTP_FORBIDDEN

    val isRateLimited: Boolean get() = status == HTTP_TOO_MANY_REQUESTS

    /** 請求沒送出去(不是伺服器回應)。 */
    val isTransportFailure: Boolean get() = status == 0

    override fun equals(other: Any?) = other is OriginResponse &&
        status == other.status &&
        body.contentEquals(other.body) &&
        detail == other.detail

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + body.contentHashCode()
        result = 31 * result + (detail?.hashCode() ?: 0)
        return result
    }

    companion object {
        private val HTTP_OK_RANGE = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429

        fun transportFailure(detail: String) = OriginResponse(0, ByteArray(0), detail)
    }
}

/** [OriginResponse] → [ConnectorResult] 的統一映射,免得三家各寫各的。 */
fun <T> OriginResponse.toFailure(): ConnectorResult<T> = when {
    isTransportFailure -> ConnectorResult.NetworkError(detail ?: "request did not complete")
    isUnauthorized -> ConnectorResult.AuthExpired()
    isRateLimited -> ConnectorResult.RateLimited(null)
    else -> ConnectorResult.ServerError(status)
}

/**
 * 需要「在已登入的網頁來源內」才能取得用量的 connector。
 *
 * 登入流程必須用這個介面**真的抓一次用量**才算連接成功——能登入不等於抓得到用量,
 * 而使用者要的是後者。
 */
interface OriginBoundConnector : UsageConnector {

    /** 這家要在哪個來源裡發請求(例如 `https://grok.com`)。 */
    val origin: String

    /** 登入完成後、關掉 WebView 之前,用這個真的抓一次用量。 */
    suspend fun fetchUsageVia(fetcher: OriginFetcher): ConnectorResult<List<UsageSnapshot>>
}

/**
 * 在頁面裡**跑一段腳本並取回結果**的能力。
 *
 * 為什麼跟 [OriginFetcher] 分開:三家有內部路由可打的用 `fetch()` 就夠了,
 * 那是乾淨的做法——請求什麼、回什麼,一目了然。但 Gemini 沒有任何可呼叫的路由,
 * 數字只存在**已經畫出來的畫面上**,只能讀 DOM。
 *
 * 讀 DOM 比打端點脆弱得多(對方改一次版面就壞),所以刻意不讓它混進主介面:
 * 需要這條路的 connector 得自己 `as?` 轉型,轉不到就老實說做不到。
 */
interface OriginScriptRunner {

    /**
     * 在頁面裡執行 [script],回傳它的值(JSON 字串)。
     *
     * @return null 表示腳本沒跑成、或頁面已經不在了。
     */
    suspend fun evaluate(script: String): String?
}
