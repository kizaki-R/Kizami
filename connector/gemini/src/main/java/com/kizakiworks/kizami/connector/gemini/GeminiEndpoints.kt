package com.kizakiworks.kizami.connector.gemini

/**
 * 要跟哪個端點要 Gemini 的用量。
 *
 * **這裡是沒有官方文件的一段。** token 走 Play Services 原生登入取得,
 * 拿到之後打哪裡則沒有公開說明。
 *
 * 已知的線索:scope 是 `cloud-platform`,而那正是 Code Assist 那一組 API 的 scope
 * (Gemini CLI 與 Antigravity 都用它),它的配額模型也剛好是「工作階段 + 週限」,
 * 跟畫面上那兩張卡對得起來。
 *
 * 所以做法是**依序試候選端點**,而不是賭一個寫死。試到第一個回 2xx 且解得出用量的就採用;
 * 全部試完都不行,就把每一個的狀態碼與回應開頭帶回 UI——下一輪就能對著真實回應收斂,
 * 不必再猜。跟 Gemini 讀 DOM 那版是同一套「先看見再動手」的原則。
 */
internal object GeminiEndpoints {

    /**
     * 候選清單,依把握度排序。
     *
     * 實際打過的結果:
     * - `v1internal:loadCodeAssist` → **401/403**,端點存在、看得懂請求,只是拒絕我們
     * - `v1internal:getCodeAssistGlobalUserSetting` → **401/403**,同上
     * - `v1:loadCodeAssist` → 404(路徑不存在)**已刪**
     * - `v1internal:fetchUserQuota` → 404(路徑不存在)**已刪**
     *
     * 留下來的兩支是唯一「真的存在」的,所以問題不在找不到路,而在對方不放行。
     * 別再往清單裡塞猜出來的路徑——404 那兩支已經證明亂猜只是多繞路。
     */
    val CANDIDATES = listOf(
        Candidate("https://cloudcode-pa.googleapis.com/v1internal:loadCodeAssist", "POST", "{}"),
        Candidate("https://cloudcode-pa.googleapis.com/v1internal:getCodeAssistGlobalUserSetting", "GET", null)
    )

    data class Candidate(val url: String, val method: String, val body: String?)
}
