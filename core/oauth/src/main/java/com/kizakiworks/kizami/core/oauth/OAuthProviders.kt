package com.kizakiworks.kizami.core.oauth

import com.kizakiworks.kizami.core.model.DeviceCodeConfig
import com.kizakiworks.kizami.core.model.DeviceCodeStyle
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.TokenRequestStyle

/**
 * **三家 OAuth 參數的唯一存放處。**
 *
 * 這些全部來自各家 CLI 的公開流程(PKCE 公開 client,本來就沒有 secret)。
 * 但那也表示 provider 隨時可以改掉,改掉就整家失聯——所以集中在這裡,
 * 壞掉只要改這一個檔案,不必動 connector、UI 或同步邏輯。
 *
 * `verified = false` 表示**沒有用真帳號跑通過**,只是照公開資料寫的。
 * 驗過一家就把那家改成 true。
 */
object OAuthProviders {

    /**
     * 只讀用量,所以只要 `user:profile`(用量端點要的那一個)。CLI 另外要的
     * `user:inference`、`org:create_api_key` 能代發請求、建 API key,這個 app 不該拿到。
     */
    private val CLAUDE_SCOPES = listOf("user:profile")

    /**
     * Claude Code 的 OAuth client。**主流程 = loopback 全自動**,跟 Codex 同一套:
     * Claude Code CLI 桌機版登入時就是起本機 server 聽 `localhost:54545/callback`,
     * 我們在裝置上重現同一件事——瀏覽器授權完直接彈回 app,使用者不碰任何字串。
     *
     * [pasteFallback] = 同一個 client 的「貼碼」備援:redirect 改成 Anthropic
     * 託管的 callback 頁(`code=true` 讓頁面把 `code#state` 顯示出來),
     * 使用者複製貼回 app——CLI 在 headless 環境下的同款流程。
     * loopback 若被拒(redirect_uri 不合),等待視窗有「改用貼碼」一鍵切換。
     *
     * 另一個特別之處:token 端點吃的是 **JSON body**(不是標準表單),
     * 而且要帶 `state`。這是 Claude Code CLI 實際送出的格式。
     *
     * 來源:Claude Code CLI 的公開 OAuth 流程(多份公開分析一致)。
     */
    val CLAUDE = OAuthConfig(
        clientId = "9d1c250a-e61b-44d9-88ed-5944d1962f5e",
        authorizeUrl = "https://claude.ai/oauth/authorize",
        tokenUrl = "https://console.anthropic.com/v1/oauth/token",
        redirectUri = "http://localhost:54545/callback",
        redirectPrefix = "http://localhost:54545/callback",
        scopes = CLAUDE_SCOPES,
        tokenStyle = TokenRequestStyle.JSON,
        pasteFallback = OAuthConfig(
            clientId = "9d1c250a-e61b-44d9-88ed-5944d1962f5e",
            authorizeUrl = "https://claude.ai/oauth/authorize",
            tokenUrl = "https://console.anthropic.com/v1/oauth/token",
            redirectUri = "https://platform.claude.com/oauth/code/callback",
            redirectPrefix = "https://platform.claude.com/oauth/code/callback",
            scopes = CLAUDE_SCOPES,
            extraAuthParams = mapOf("code" to "true"),
            tokenStyle = TokenRequestStyle.JSON,
            verified = false
        ),
        // 手機上同時開 loopback + 貼碼框;同意頁顯示的是
        // 「Claude Code would like to connect to your Claude chat account」
        preferPaste = true,
        // 真帳號跑通:同意後 claude.ai 導回 localhost:54545/callback,loopback 接到,不用貼碼。
        // pasteFallback 沒跑過,仍 false
        verified = true
    )

    /**
     * Codex CLI(ChatGPT)的 OAuth client。
     *
     * redirect 是 loopback:`http://127.0.0.1:1455/auth/callback`。
     * 跟桌機 CLI 一樣,app 會真的開一個本機 server 去接([LoopbackRedirectServer]),
     * 瀏覽器(Custom Tabs)導向它時就落在我們手上——全自動,不用貼任何東西。
     *
     * 來源:github.com/openai/codex `codex-rs/login/src/server.rs`:
     * redirect 主機是 `127.0.0.1`,並帶下面兩個 [OAuthConfig.extraAuthParams]。
     * CLI 另外送 `originator` 與 connectors 的 scope,我們刻意不帶:讀用量用不到。
     */
    val CODEX = OAuthConfig(
        clientId = "app_EMoamEEZ73f0CkXaXp7hrann",
        authorizeUrl = "https://auth.openai.com/oauth/authorize",
        tokenUrl = "https://auth.openai.com/oauth/token",
        redirectUri = "http://127.0.0.1:1455/auth/callback",
        redirectPrefix = "http://127.0.0.1:1455/auth/callback",
        scopes = listOf("openid", "profile", "email", "offline_access"),
        extraAuthParams = mapOf("id_token_add_organizations" to "true", "codex_cli_simplified_flow" to "true"),
        // 瀏覽器一鍵放第一順位,device code 退到後面:device code 要先去 ChatGPT
        // 安全性設定開啟(官方標為 beta)再手動輸入代碼。
        // app 在背景被凍結時 loopback 可能收不到,所以登入期間掛前景服務(LoginKeepAliveService)
        browserFirst = true,
        // device code 端點與欄位對照 `codex-rs/login/src/device_code_auth.rs`
        deviceCode = DeviceCodeConfig(
            style = DeviceCodeStyle.OPENAI_DEVICEAUTH,
            deviceAuthorizationUrl = "https://auth.openai.com/api/accounts/deviceauth/usercode",
            verificationUrl = "https://auth.openai.com/codex/device",
            tokenRedirectUri = "https://auth.openai.com/deviceauth/callback"
        ),
        // 瀏覽器一鍵登入已用真帳號跑通。device code 這條退路尚未驗證
        verified = true
    )

    /**
     * Grok Build(xAI)的 OAuth client。
     *
     * client_id 交叉驗證自兩個獨立開源實作(`ysnock404/opencode-grok-auth` 的 `constants.ts`、
     * `Moore-developers/grok-cli` 的 `login.rs`),兩者**一字不差**且都註明
     * 「public desktop OAuth client ID, not a secret」,又對得上 xAI 官方 OIDC 文件。
     *
     * xAI 有 **OIDC discovery**,authorize / token 端點會在執行期從 `.well-known` 取,
     * 寫死的值只是退路——這家因此比另外兩家耐改版。
     *
     * token 之後打哪裡取用量:見 `GrokConnector`(Grok CLI 的計費端點)。
     */
    val GROK = OAuthConfig(
        clientId = "b1a00492-073a-47ea-816f-4c329264a828",
        authorizeUrl = "https://auth.x.ai/oauth2/authorize",
        tokenUrl = "https://auth.x.ai/oauth2/token",
        redirectUri = "http://127.0.0.1:56121/callback",
        redirectPrefix = "http://127.0.0.1:56121/callback",
        // `api:access` 是呼叫模型 API 的權限,讀用量不需要,刻意不要
        scopes = listOf("openid", "profile", "email", "offline_access", "grok-cli:access"),
        // 開源實作另外帶 `referrer=hermes-agent`,那是自稱別的軟體,不帶
        extraAuthParams = mapOf("plan" to "generic"),
        discoveryUrl = "https://auth.x.ai/.well-known/openid-configuration",
        // 手機上 auth.x.ai 不自動跳 loopback,而是顯示授權碼要使用者貼回來。
        // 所以直接走貼碼框,不要卡在空等 loopback 的對話框
        preferPaste = true,
        // 手機上優先走 device code(app 顯示短碼 → xAI 頁面確認 → app 自己輪詢),
        // 不必再把網頁上的碼複製貼回來。端點取自 xAI 官方 discovery 文件
        // (`device_authorization_endpoint`,grant_types_supported 也明列 device_code)。
        // ⚠ 未在真帳號上跑過:不確定 Grok Build 這個 client 是否被允許用 device grant。
        //   不被允許的話 UI 會顯示 xAI 的錯誤原文,並提供退回上面 loopback / 貼碼的按鈕
        deviceCode = DeviceCodeConfig(
            style = DeviceCodeStyle.RFC8628,
            deviceAuthorizationUrl = "https://auth.x.ai/oauth2/device/code"
        ),
        // 貼碼這條路已用真帳號跑通;device code 這條還沒
        verified = true
    )

    /**
     * Gemini —— **Google Antigravity 的 OAuth client**(取代 WebView 走訪)。
     *
     * client_id 是 Antigravity(Google 自家 AI IDE)內嵌的 installed-app 值。
     * 兩個獨立的開源專案(`robinebers/openusage`、`NoeFabris/opencode-antigravity-auth`)
     * 逐字相同。client_secret 刻意不放進原始碼:這一家目前依 Google 條款停用
     * (`ProviderCatalog.isPolicyBlocked()`),要恢復時得另外提供,否則換 token 會被拒。scope 清單取自後者的 `constants.ts`
     * (openusage 只做 refresh、沒有 authorize,所以 scope 無法從它交叉驗證)。
     *
     * **為什麼是 loopback,不是 device code**:Google 的 device flow 只允許一份很短的 scope 清單,
     * `cloud-platform` 不在 Google 文件列的清單裡(**沒實際打過 device 端點驗證**)。所以 Gemini 是這三家裡唯一仍靠 loopback 的:redirect 用
     * `127.0.0.1`(Google 對 installed-app client 接受任意 loopback port)。
     *
     * `access_type=offline` + `prompt=consent` 缺一不可:沒有前者拿不到 refresh token,
     * 沒有後者在使用者「之前授權過」時 Google 不會再發 refresh token。
     *
     * ⚠ 完全沒用真帳號跑過(`verified = false`)。
     */
    val GEMINI = OAuthConfig(
        clientId = "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com",
        authorizeUrl = "https://accounts.google.com/o/oauth2/v2/auth",
        tokenUrl = "https://oauth2.googleapis.com/token",
        redirectUri = "http://127.0.0.1:51121/oauth-callback",
        redirectPrefix = "http://127.0.0.1:51121/oauth-callback",
        scopes = listOf(
            "https://www.googleapis.com/auth/cloud-platform",
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/userinfo.profile",
            "https://www.googleapis.com/auth/cclog",
            "https://www.googleapis.com/auth/experimentsandconfigs"
        ),
        extraAuthParams = mapOf("access_type" to "offline", "prompt" to "consent"),
        verified = false
    )
}
