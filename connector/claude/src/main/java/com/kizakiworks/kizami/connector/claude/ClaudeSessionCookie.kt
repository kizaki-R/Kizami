package com.kizakiworks.kizami.connector.claude

/**
 * 從 `CookieManager` 抓下來的整串 cookie 裡挑出 claude.ai 的 session。
 *
 * 為什麼只留 `sessionKey` 一個、而不是把整串原樣送出去:那串裡還有分析與實驗用的
 * cookie(裝置識別、A/B 分組),背景同步沒有理由把它們一起帶上去。
 */
object ClaudeSessionCookie {

    /** claude.ai 的 session cookie 名稱。 */
    const val NAME = "sessionKey"

    /**
     * @param rawCookies `CookieManager.getCookie()` 給的那種 `"a=1; sessionKey=sk-ant-…; b=2"`。
     * @return sessionKey 的值;找不到或值是空的回 null,呼叫端據此視為尚未連接。
     */
    fun extract(rawCookies: String): String? = rawCookies.splitToSequence(';')
        .mapNotNull { pair ->
            val separator = pair.indexOf('=')
            if (separator < 0) return@mapNotNull null
            // 名字要整個相等:notsessionKey 不是 sessionKey。
            // 只切第一個 '=':token 本身可以含 '=',切多了會把值截斷
            if (pair.take(separator).trim() != NAME) return@mapNotNull null
            pair.substring(separator + 1).trim().takeIf(String::isNotEmpty)
        }
        .firstOrNull()
}
