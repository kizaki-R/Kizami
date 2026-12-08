package com.kizakiworks.kizami.connector.api

/**
 * 跟 Play Services 要一把 Google OAuth access token。
 *
 * 為什麼是介面而不是直接呼叫:`GoogleAuthUtil` 需要 Android Context 與 Play Services,
 * 而 connector 模組刻意維持純 JVM 可測。實作在 `core:googleauth`,由 `:app` 注入。
 *
 * token 不由我們保存——Play Services 自己管快取與續期,每次要用現拿即可。
 * 這也是為什麼憑證只存 email([com.kizakiworks.kizami.core.model.Credentials.GoogleAccount])。
 */
interface GoogleTokenSource {

    /**
     * @param email 使用者在登入時選的 Google 帳號。
     * @param scope 完整的 scope 網址(例如 `https://www.googleapis.com/auth/cloud-platform`)。
     * @return [GoogleTokenOutcome.Denied] **包含「使用者還沒授權」這種情況**,
     *   那要靠登入流程重新走一次帳號選擇,不是背景同步能自己解決的。
     */
    suspend fun accessToken(email: String, scope: String): GoogleTokenOutcome
}

/**
 * 這條路沒有 HTTP 狀態碼可查,[Denied.detail] 是唯一的線索——
 * 之前用 `String?` 當回傳型別,拿不到 token 一律變成 null,Google 的原話在這裡就丟了,
 * 畫面上只剩「被拒絕。檢查一下憑證再試。」,查不出真因。
 */
sealed interface GoogleTokenOutcome {
    data class Success(val token: String) : GoogleTokenOutcome
    data class Denied(val detail: String) : GoogleTokenOutcome
}
