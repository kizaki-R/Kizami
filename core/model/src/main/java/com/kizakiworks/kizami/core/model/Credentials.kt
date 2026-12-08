package com.kizakiworks.kizami.core.model

import java.time.Instant

/**
 * 使用者自備的憑證。**永不進 Room、永不進 log、永不離開裝置**——
 * 只存在 core:security 的 EncryptedSharedPreferences 裡。
 */
sealed interface Credentials {

    data class OAuthToken(val accessToken: String, val refreshToken: String? = null, val expiresAt: Instant? = null) : Credentials {
        /**
         * 提早 5 分鐘就換新的。剛好卡在到期邊緣送出去的請求會拿到 401,
         * 而 401 在我們的流程裡等於「請使用者重新登入」——為了 5 分鐘讓人重登很蠢。
         */
        fun needsRefresh(now: Instant): Boolean {
            val expiry = expiresAt ?: return false
            return !refreshToken.isNullOrBlank() &&
                now.isAfter(expiry.minusSeconds(REFRESH_MARGIN_SECONDS))
        }

        private companion object {
            const val REFRESH_MARGIN_SECONDS = 300L
        }
    }

    data class ApiKey(val key: String) : Credentials

    /** grok.com 的網頁 session。由 app 內登入擷取,使用者不接觸字串。 */
    data class SessionCookie(val cookies: String, val domain: String) : Credentials

    /**
     * Google 帳號。**只存 email,不存 token。**
     *
     * Play Services 本來就替每個帳號管著 token 的取得與續期,我們自己存一份
     * 只會多一份會過期、要照顧、而且外洩了很麻煩的東西。要用的時候現跟它要就好。
     */
    data class GoogleAccount(val email: String) : Credentials

    /** 手動 connector 用,沒有憑證。 */
    data object None : Credentials
}

/** 憑證欄位的輸入型別,onboarding UI 照這個長出表單。 */
enum class CredentialFieldType {
    SECRET,
    TEXT,

    /** 在 app 內登入該網域後擷取 session,沒有輸入框。 */
    COOKIE_CAPTURE
}

data class CredentialField(
    val key: String,
    /** i18n 用的 label 代號,不是給人看的字串。 */
    val labelKey: String,
    val type: CredentialFieldType,
    val hint: String? = null,
    val required: Boolean = true
)

/** 這家的憑證最後要包成哪一種 [Credentials]。 */
enum class CredentialKind {
    /** 在 app 內走 OAuth 2.0 + PKCE 登入。使用者不接觸任何字串。 */
    OAUTH_PKCE,

    /**
     * app 內登入該家網站、擷取 session cookie。
     *
     * 為什麼還留著這條:xAI 的 OAuth client_id 沒有任何公開來源,
     * 而 cookie 擷取是**實機驗證過可行**的。對使用者來說兩者的操作完全一樣——
     * 都是按「登入」然後在對方的頁面登入,差別只在底層存的是什麼。
     */
    SESSION_COOKIE,

    /**
     * 用系統的 Google 帳號登入(Play Services 原生流程,不經過瀏覽器也不經過 WebView)。
     *
     * Google 從 2021 年起封鎖在內嵌 WebView 裡登入,所以這是唯一走得通的路——
     * 而且它反而比另外三家乾淨:帳號選擇與授權同意都由系統畫,token 由系統續期。
     */
    GOOGLE_ACCOUNT,
    API_KEY,
    NONE
}

/**
 * connector 告訴 onboarding「我需要什麼」。
 *
 * @param instructionsKey 取得憑證的步驟說明(i18n 代號)。
 * @param riskNoticeKey 風險揭露文案代號;Tier 2 一定要有。
 */
data class CredentialSpec(
    val kind: CredentialKind,
    val fields: List<CredentialField>,
    val instructionsKey: String,
    val riskNoticeKey: String? = null,
    val helpUrl: String? = null,
    /** kind == OAUTH_PKCE 時必填。 */
    val oauth: OAuthConfig? = null
) {
    /** 把表單值包成憑證。欄位不齊就回 null,呼叫端據此停用「連接」按鈕。 */
    fun build(values: Map<String, String>): Credentials? {
        val required = fields.filter { it.required }
        if (required.any { values[it.key].isNullOrBlank() }) return null
        val first = values[fields.firstOrNull()?.key].orEmpty().trim()
        return when (kind) {
            CredentialKind.API_KEY -> Credentials.ApiKey(first)
            CredentialKind.SESSION_COOKIE ->
                Credentials.SessionCookie(first, fields.firstOrNull()?.hint.orEmpty())
            // OAuth 與 Google 帳號的憑證由登入流程直接產生,不經過表單
            CredentialKind.OAUTH_PKCE -> null
            CredentialKind.GOOGLE_ACCOUNT -> null
            CredentialKind.NONE -> Credentials.None
        }
    }
}
