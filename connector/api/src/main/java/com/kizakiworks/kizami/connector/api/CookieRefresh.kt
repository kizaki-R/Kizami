package com.kizakiworks.kizami.connector.api

import com.kizakiworks.kizami.core.model.ProviderId

/**
 * 背景同步時,把伺服器滾動更新的 cookie 存回去。
 *
 * **為什麼需要它**:claude.ai / chatgpt.com 的 session cookie 是滾動到期的,
 * 每次造訪伺服器都會用 `Set-Cookie` 把到期日往後推。我們登入時抓一次就凍結、
 * 之後背景 OkHttp 永遠重播那一份,於是它會在「原本的」到期日死掉
 * (實機:三週後只有基礎 TTL 最長的 Claude 還活著)。
 *
 * connector 是純 JVM、不認識 CredentialStore,所以持久化這件事注進來:
 * connector 只負責「發現有新 cookie」,存去哪由 `:app` 接。
 */
fun interface CookieRefresh {
    /** [cookies] 是已經跟舊 cookie 合併好的完整字串,直接覆蓋存檔即可。 */
    fun onFreshCookies(provider: ProviderId, cookies: String)
}

/**
 * 把回應的 `Set-Cookie` 併回目前送出去的那份 cookie。
 *
 * 語意跟瀏覽器一致:同名的覆蓋、新名的追加、其餘保留。
 * 刻意只看 `name=value`(第一個分號前),忽略 `Path` / `Domain` / `Expires` 那些屬性——
 * 我們是單一來源、整份重播,那些屬性用不上,留著只會把 Cookie header 弄髒。
 *
 * 純函式:給同樣的輸入永遠回同樣的輸出,所以在 JVM 測得到,不必等實機。
 */
object CookieMerge {

    /** @return 併好的 cookie 字串;若沒有任何實質變化,回傳的內容等價於 [current]。 */
    fun merge(current: String, setCookies: List<String>): String {
        // 用有序 map 保留原本的順序,讓輸出穩定(測試才好斷言,log 也好讀)
        val jar = LinkedHashMap<String, String>()
        parsePairs(current).forEach { (k, v) -> jar[k] = v }

        setCookies.forEach { raw ->
            val pair = firstPair(raw) ?: return@forEach
            val (name, value) = pair
            // 伺服器用空值 + 過去的 Expires 來刪 cookie;value 為空就當作刪除
            if (value.isEmpty()) jar.remove(name) else jar[name] = value
        }

        return jar.entries.joinToString("; ") { (k, v) -> "$k=$v" }
    }

    /** 有沒有任何一個 Set-Cookie 真的改動了現有的 cookie(避免沒事也寫一次檔)。 */
    fun changes(current: String, setCookies: List<String>): Boolean =
        setCookies.isNotEmpty() && merge(current, setCookies) != current

    private fun parsePairs(cookieHeader: String): List<Pair<String, String>> =
        cookieHeader.split(';').mapNotNull { segment ->
            val eq = segment.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val name = segment.substring(0, eq).trim()
            val value = segment.substring(eq + 1).trim()
            if (name.isEmpty()) null else name to value
        }

    /** 一條 Set-Cookie 的第一個 `name=value`,屬性一律不要。 */
    private fun firstPair(setCookie: String): Pair<String, String>? {
        val head = setCookie.substringBefore(';')
        val eq = head.indexOf('=')
        if (eq <= 0) return null
        val name = head.substring(0, eq).trim()
        val value = head.substring(eq + 1).trim()
        return if (name.isEmpty()) null else name to value
    }
}
