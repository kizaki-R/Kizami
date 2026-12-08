package com.kizakiworks.kizami.core.network

import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** HTTP 層的結果。connector 再把它翻成 ConnectorResult——core:network 不認識 connector 的型別。 */
sealed interface HttpOutcome {
    /**
     * [setCookies] 是回應裡的 `Set-Cookie` 原文。
     *
     * **為什麼非留不可**:claude.ai / chatgpt.com 的 session cookie 是滾動到期的——
     * 每次瀏覽器造訪,伺服器就發一份新的把到期日往後推。我們背景走 OkHttp,
     * 如果把 Set-Cookie 丟掉、永遠重播登入當下那份凍結的 cookie,
     * 那份就會在它「原本的」到期日死掉。實機:三週後只有 Claude 還活著
     * (它 cookie 基礎 TTL 最長),其餘兩家早掉了。留著這個,connector 才能把 session 滾新。
     */
    data class Ok(val body: String, val setCookies: List<String> = emptyList()) : HttpOutcome

    /**
     * 401 或 403。
     *
     * **[code] 與 [body] 一定要留著**:這兩個碼的意思差很遠——401 多半是 token 真的不能用,
     * 403 常常是「這個 API 沒啟用」或「呼叫端不被允許」,而 Google 家的 API 會把真正的理由
     * 寫在 body 裡。早期版本把兩者合併成一個沒有欄位的 object,body 直接丟掉,
     * 結果 Gemini 卡在 403 時畫面上只有「被拒絕」三個字,查不下去。
     */
    data class Unauthorized(val code: Int, val body: String) : HttpOutcome

    data class TooManyRequests(val retryAfter: Duration?) : HttpOutcome
    data class Failure(val code: Int) : HttpOutcome
    data class Offline(val detail: String) : HttpOutcome
}

/**
 * 送出請求並把所有例外收斂成 [HttpOutcome]。
 * 這是全 app 唯一允許 catch 網路例外的地方。
 */
suspend fun OkHttpClient.execute(request: Request): HttpOutcome = withContext(Dispatchers.IO) {
    try {
        newCall(request).execute().use { response ->
            when {
                response.isSuccessful ->
                    HttpOutcome.Ok(response.body?.string().orEmpty(), response.headers("Set-Cookie"))

                response.code == 401 || response.code == 403 ->
                    HttpOutcome.Unauthorized(response.code, response.body?.string().orEmpty())

                response.code == 429 ->
                    HttpOutcome.TooManyRequests(response.header("Retry-After")?.toRetryAfter())

                else -> HttpOutcome.Failure(response.code)
            }
        }
    } catch (e: IOException) {
        HttpOutcome.Offline(e.javaClass.simpleName)
    } catch (e: IllegalStateException) {
        HttpOutcome.Offline(e.javaClass.simpleName)
    }
}

private fun String.toRetryAfter(): Duration? = trim().toLongOrNull()?.let(Duration::ofSeconds)

/**
 * 「不論狀態碼,連 body 一起交出來」的結果。
 *
 * [HttpOutcome] 把 400 之類的失敗壓成只剩 `Failure(code)`,body 丟掉了——對一般 connector 無妨,
 * 但 device code flow(RFC 8628)的**正常流程**就是 HTTP 400 + `{"error":"authorization_pending"}`,
 * 狀態碼本身沒有資訊,答案全在 body 裡。OAuth token 端點被拒絕時,真因(`invalid_grant`、
 * `redirect_uri_mismatch`…)同樣只存在 body。所以 OAuth 這條路另開一個不丟 body 的出口
 * (錯誤原話是唯一的線索,不能在型別層被吃掉)。
 */
sealed interface HttpResponseOutcome {
    data class Response(val code: Int, val body: String) : HttpResponseOutcome
    data class Offline(val detail: String) : HttpResponseOutcome
}

/** [execute] 的不挑狀態碼版本。網路例外一樣只在這裡被 catch。 */
suspend fun OkHttpClient.executeAny(request: Request): HttpResponseOutcome = withContext(Dispatchers.IO) {
    try {
        newCall(request).execute().use { response ->
            HttpResponseOutcome.Response(response.code, response.body?.string().orEmpty())
        }
    } catch (e: IOException) {
        HttpResponseOutcome.Offline(e.javaClass.simpleName)
    } catch (e: IllegalStateException) {
        HttpResponseOutcome.Offline(e.javaClass.simpleName)
    }
}
