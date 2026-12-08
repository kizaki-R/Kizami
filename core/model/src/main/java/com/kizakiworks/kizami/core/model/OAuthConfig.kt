package com.kizakiworks.kizami.core.model

/**
 * token 端點吃哪種請求格式。標準是表單(RFC 6749),但 Anthropic 的端點
 * 走 JSON body——這不是我們的偏好問題,是各家端點實際接受的格式。
 */
enum class TokenRequestStyle {
    FORM_URLENCODED,
    JSON
}

/**
 * 一家 provider 的 OAuth 2.0 + PKCE 設定。
 *
 * 這些參數全部來自各家 **CLI 工具的公開流程**(Claude Code / Codex CLI / Grok Build)。
 * PKCE 公開 client 本來就沒有 secret,所以參數是公開資訊——但也因此
 * **provider 隨時可以改掉**。改了就整家失聯,所以每一筆都帶 [verified] 標記,
 * 而且全部集中在 `core:oauth/OAuthProviders.kt` 一個檔案裡,壞掉只要改那裡。
 *
 * @param redirectPrefix 授權完成後會被導向的網址開頭。app 攔到這個開頭就把 `code` 取出來。
 *   有兩種形態:Claude 導到自家的 callback 頁面(把碼顯示給使用者貼回來),
 *   OpenAI / xAI 導到 loopback 位址(app 內起一個本機 server 去接)。
 * @param verified 這組參數有沒有用真帳號實際跑通過。false = 照公開資料寫的,可能是錯的。
 */
data class OAuthConfig(
    val clientId: String,
    val authorizeUrl: String,
    val tokenUrl: String,
    val redirectUri: String,
    val redirectPrefix: String = redirectUri,
    val scopes: List<String> = emptyList(),
    val extraAuthParams: Map<String, String> = emptyMap(),
    /** OIDC discovery 端點。有的話會在執行期取代寫死的 authorize / token URL。 */
    val discoveryUrl: String? = null,
    val tokenStyle: TokenRequestStyle = TokenRequestStyle.FORM_URLENCODED,
    /**
     * 同一個 client 的「貼碼」備援參數(redirect 改成託管 callback 頁)。
     * loopback 自動流程若被對方拒絕,使用者可一鍵切到這組手動接碼。
     */
    val pasteFallback: OAuthConfig? = null,
    /**
     * 直接走貼碼、不起 loopback server。
     *
     * 給 xAI 這種**在手機上不自動跳轉 loopback、而是把授權碼顯示出來要使用者貼回 app** 的家
     * (auth.x.ai 的授權頁顯示「將此代碼複製到 Grok Build」,loopback 永遠等不到)。
     * redirect_uri 仍照舊帶在 authorize 請求裡(token 交換要對得上),只是改由使用者手動把碼帶回來。
     */
    val preferPaste: Boolean = false,
    val verified: Boolean = false,
    /**
     * 有值 = 這家優先走 **device code flow**(app 顯示短碼、使用者在任何瀏覽器確認、app 自己輪詢)。
     * 手機上 loopback 要靠「瀏覽器把使用者導回本機 server」,實機證明靠不住(xAI 給碼頁、
     * OpenAI 在 MIUI 背景收不到),device code 完全不依賴任何傳入連線。
     * 原本的 loopback / 貼碼設定仍留著,當 device code 起不來時的退路。
     */
    val deviceCode: DeviceCodeConfig? = null,
    /**
     * true = 先走瀏覽器一鍵授權,[deviceCode] 降為退路。給 OpenAI:它的 device code 要使用者
     * 先去帳號安全性設定打開開關、再手動輸入代碼,比瀏覽器授權麻煩得多。
     */
    val browserFirst: Boolean = false,
    /**
     * token 端點要求的 client_secret。**只有 Google 的 Antigravity client 需要**(其他家是純 PKCE 公開 client)。
     * 這是桌面 / installed-app 類型 client 內嵌在每份發行版裡的值,Google 自己的文件明說
     * 「in this context, the client secret is obviously not treated as a secret」,不是使用者憑證。
     * 仍然**不進 log、不進畫面**。
     */
    val clientSecret: String? = null
) {
    val scopeString: String get() = scopes.joinToString(" ")
}

/** device code 這家講哪一種協定。 */
enum class DeviceCodeStyle {
    /** 標準 RFC 8628(xAI)。 */
    RFC8628,

    /** OpenAI 的自訂 deviceauth(Codex CLI `--device-auth` 的實際做法,見 core:oauth 的 DeviceCodeFlow)。 */
    OPENAI_DEVICEAUTH
}

/**
 * device code 的端點設定。
 *
 * @param deviceAuthorizationUrl 要碼的端點(RFC 8628 的 `device_authorization_endpoint`)。
 *   xAI 有 OIDC discovery,執行期會被官方文件上的值取代。
 * @param verificationUrl 對方沒回 `verification_uri` 時,使用者該去的頁面(OpenAI 的回應不含網址,寫死在這)。
 * @param tokenRedirectUri 換 token 時要帶的 redirect_uri(OpenAI 是固定的 `deviceauth/callback`)。
 */
data class DeviceCodeConfig(
    val style: DeviceCodeStyle,
    val deviceAuthorizationUrl: String,
    val verificationUrl: String? = null,
    val tokenRedirectUri: String? = null
)
