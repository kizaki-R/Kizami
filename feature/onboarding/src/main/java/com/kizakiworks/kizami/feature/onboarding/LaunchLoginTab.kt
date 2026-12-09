package com.kizakiworks.kizami.feature.onboarding

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

/**
 * 用 Custom Tabs 開登入頁。
 *
 * 為什麼是 Custom Tabs 而不是 WebView:
 * Google 從 2021 年起封鎖 WebView 登入(`disallowed_useragent`),而使用者的
 * ChatGPT / Anthropic 帳號多半就是 Google 帳號——WebView 這條路本質上走不通。
 * Custom Tabs 是真正的瀏覽器(對應 iOS 的 ASWebAuthenticationSession),
 * 跟使用者平常的瀏覽器共用 session,Google 願意在裡面放行。
 *
 * 裝置上沒有支援 Custom Tabs 的瀏覽器時退回普通的 VIEW intent——
 * 對流程沒有影響,只是少了跟 app 銜接的外觀。
 *
 * @return false = 連瀏覽器都沒有,呼叫端要把登入流程收掉並提示。
 */
internal fun launchLoginTab(context: Context, url: String): Boolean {
    val uri = Uri.parse(url)
    val viaCustomTab = runCatching {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
            .launchUrl(context, uri)
    }
    if (viaCustomTab.isSuccess) return true
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }.isSuccess
}

/**
 * device code 授權完成後,自己把 app 拉回前景。
 *
 * Claude / Codex 走 loopback,瀏覽器會在成功頁問「要不要回到 Kizami」;device code 沒有
 * redirect,使用者在 xAI 頁面按完確認後就停在瀏覽器,得自己切回來。app 這時已經輪詢到 token,
 * 直接把既有畫面帶到前景(singleTask,登入狀態不動)補上同樣的銜接。
 *
 * 系統可能因為背景啟動限制而不放行,那時什麼也不會發生,使用者自己切回來就好,
 * 所以失敗不當成錯誤。
 */
internal fun bringAppToFront(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    runCatching { context.startActivity(intent) }
}
