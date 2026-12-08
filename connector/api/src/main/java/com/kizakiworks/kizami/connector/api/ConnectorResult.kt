package com.kizakiworks.kizami.connector.api

import java.time.Duration

/**
 * connector 的唯一回傳型別。網路例外一律在 connector 內被吃掉轉成這裡的分支,
 * ViewModel 層不做 try-catch。
 */
sealed interface ConnectorResult<out T> {

    data class Success<T>(val value: T) : ConnectorResult<T>

    /**
     * 憑證過期或被撤銷 → UI 引導重新連接。
     *
     * [detail] 給 Google 那條路用:那裡沒有 HTTP 狀態碼可查,拒絕的原因只存在
     * 例外訊息裡([com.kizakiworks.kizami.core.googleauth.GoogleAuth] 的 KDoc 有解釋)。
     * 其餘三家的「未登入」自己就是完整答案,不需要也不填這欄。
     */
    data class AuthExpired(val detail: String? = null) : ConnectorResult<Nothing>

    /** 被限流。[retryAfter] 為 null 表示對方沒給,orchestrator 用預設 backoff。 */
    data class RateLimited(val retryAfter: Duration?) : ConnectorResult<Nothing>

    /**
     * 回應結構不是我們認得的樣子 → 這條半官方管道八成改版了。
     * 觸發 UI 的「此管道可能已失效」+ 引導手動模式。
     */
    data class EndpointChanged(val detail: String) : ConnectorResult<Nothing>

    data class NetworkError(val detail: String) : ConnectorResult<Nothing>

    /** 伺服器回了非 2xx 且不屬於上面任何一類。 */
    data class ServerError(val code: Int) : ConnectorResult<Nothing>
}

/** UI 字串查表用的穩定代號(不是給人看的字串)。 */
val ConnectorResult<*>.errorKey: String?
    get() = when (this) {
        is ConnectorResult.Success -> null
        is ConnectorResult.AuthExpired -> "auth_expired"
        is ConnectorResult.RateLimited -> "rate_limited"
        is ConnectorResult.EndpointChanged -> "endpoint_changed"
        is ConnectorResult.NetworkError -> "network_error"
        is ConnectorResult.ServerError -> "server_error"
    }

/**
 * 有機會說出真正原因的失敗分支,detail 統一從這裡拿。
 * 不要吞掉錯誤:UI 只要是 Failed 狀態就該把這個顯示出來,不用逐一挑 errorKey。
 */
val ConnectorResult<*>.detail: String?
    get() = when (this) {
        is ConnectorResult.AuthExpired -> detail
        is ConnectorResult.EndpointChanged -> detail
        is ConnectorResult.NetworkError -> detail
        else -> null
    }

inline fun <T, R> ConnectorResult<T>.map(transform: (T) -> R): ConnectorResult<R> = when (this) {
    is ConnectorResult.Success -> ConnectorResult.Success(transform(value))
    is ConnectorResult.AuthExpired -> this
    is ConnectorResult.RateLimited -> this
    is ConnectorResult.EndpointChanged -> this
    is ConnectorResult.NetworkError -> this
    is ConnectorResult.ServerError -> this
}
