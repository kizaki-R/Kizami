package com.kizakiworks.kizami.feature.onboarding

import com.kizakiworks.kizami.core.model.ProviderId

/**
 * 每家「該把使用者送去哪一頁登入」。
 *
 * 為什麼不是直接開 `https://<網域>`:那個首頁多半是行銷頁或聊天介面,
 * 使用者得自己找登入入口,而且登完不一定會停在我們抓得到 session 的地方。
 * 這裡的網址都是**登入流程的正式入口**,對照的是已知可運作的實作:
 *
 * - **Claude** → 設定裡的用量頁。登入後直接停在用量頁,cookie 也就是我們要的那份
 * - **ChatGPT** → 正規登入端點(`next=%2F` 讓它登完回首頁);直接開 chatgpt.com
 *   有時會停在不需要登入的公開頁,使用者不知道要按哪裡
 * - **Grok** → xAI 的帳號中心。grok.com 首頁的登入鈕會嘗試跳去原生 app,
 *   從帳號中心進去才會留在網頁裡(跳轉也已在 WebView 攔掉)
 *
 * [usageOrigin] 才是之後發同源請求的地方——登入入口可能在別的網域
 * (Grok 就是 accounts.x.ai → grok.com),所以兩者必須分開記。
 */
internal data class WebLoginTarget(val loginUrl: String, val usageOrigin: String) {

    /** 同源請求只有在 WebView 真的停在這個主機時才有意義。 */
    val usageHost: String get() = usageOrigin.removePrefix("https://").trimEnd('/')
}

internal object WebLoginTargets {

    fun of(provider: ProviderId, domain: String): WebLoginTarget {
        val origin = "https://$domain"
        return when (provider) {
            ProviderId.CLAUDE -> WebLoginTarget("https://claude.ai/settings/usage", origin)
            ProviderId.CHATGPT -> WebLoginTarget("https://chatgpt.com/auth/login?next=%2F", origin)
            ProviderId.GROK -> WebLoginTarget("https://accounts.x.ai/sign-in?redirect=grok-com", origin)
            // Gemini 走 /signin(登入完會自己導到 /app)。
            // ⚠ 別猜「用量頁」的網址:/app/settings/usage 是 404,
            // Google 的設定是前端路由不是獨立網址,所以由腳本在頁面裡找
            ProviderId.GEMINI -> WebLoginTarget("$origin/signin", origin)
        }
    }
}
