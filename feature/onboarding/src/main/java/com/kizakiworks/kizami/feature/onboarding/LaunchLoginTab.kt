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
