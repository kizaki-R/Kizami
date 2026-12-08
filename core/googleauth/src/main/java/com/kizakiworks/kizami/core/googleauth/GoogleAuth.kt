package com.kizakiworks.kizami.core.googleauth

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthException
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.kizakiworks.kizami.connector.api.GoogleTokenOutcome
import com.kizakiworks.kizami.connector.api.GoogleTokenSource
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 用系統的 Google 帳號取 access token。
 *
 * **為什麼是這條路**:Google 從 2021 年起封鎖在內嵌 WebView 裡登入,而 Custom Tabs
 * 登得進去卻讀不到頁面內容。Play Services 的原生流程兩個問題都沒有。
 *
 * **為什麼帳號選擇不用 `GoogleSignIn`**:那套要求 app 先在 Google Cloud 專案裡註冊
 * OAuth client(套件名 + 簽章指紋)。沒註冊的話,一要 `cloud-platform` 這種受限 scope
 * 就會被打回 `DEVELOPER_ERROR`,而且是**靜默**的——畫面彈出來、關掉,什麼都沒發生。
 * framework 的 [AccountManager.newChooseAccountIntent]
 * 只是「挑一個系統帳號」,不牽涉 OAuth 註冊,穩得多;真正的授權留給 [request] 去要。
 */
class GoogleAuth(private val context: Context) : GoogleTokenSource {

    /**
     * 背景同步用:沒有畫面可以彈同意視窗,拿不到就是拿不到——但**原因不能跟著丟掉**。
     * 之前這裡回傳 `String?`,任何失敗都攤平成 null,onboarding 畫面因此只看得到
     * 「auth_expired」這個代號,查不出 Google 實際拒絕的理由。
     */
    override suspend fun accessToken(email: String, scope: String): GoogleTokenOutcome =
        when (val result = request(email, scope)) {
            is TokenResult.Success -> GoogleTokenOutcome.Success(result.token)
            // 背景/驗證這條路沒有畫面可以叫出同意畫面,只能當拒絕處理;
            // 真正的同意流程走 GoogleAccountPicker 那條前景路徑
            is TokenResult.NeedsConsent -> GoogleTokenOutcome.Denied("needs consent")
            is TokenResult.Failed -> GoogleTokenOutcome.Denied(result.detail)
        }

    /**
     * 取 token,**把三種結局分開**。
     *
     * 特別是 [TokenResult.NeedsConsent]:`GoogleAuthUtil` 在使用者還沒授權這個 scope 時
     * 丟的 [UserRecoverableAuthException] **身上帶著要顯示的同意畫面**。把它當成一般錯誤
     * 吃掉的話,帳號選完就再也沒有下一步——使用者只會看到流程無聲無息地結束。
     *
     * 失敗時把 Google 的原話帶出去。這條路沒有 HTTP 狀態碼可查,被拒的理由只存在
     * 例外訊息裡(`UNREGISTERED_ON_API_CONSOLE`、`INVALID_SCOPE`…),那是唯一的線索。
     */
    suspend fun request(email: String, scope: String): TokenResult = withContext(Dispatchers.IO) {
        val account = Account(email, GOOGLE_ACCOUNT_TYPE)
        try {
            TokenResult.Success(GoogleAuthUtil.getToken(context, account, "oauth2:$scope"))
        } catch (recoverable: UserRecoverableAuthException) {
            // 這不是錯誤,是流程還沒走完
            recoverable.intent?.let { TokenResult.NeedsConsent(it) }
                ?: TokenResult.Failed("consent required (no intent)")
        } catch (offline: IOException) {
            // 網路問題,下次再試就好,不是憑證失效
            TokenResult.Failed("offline: ${offline.message.orEmpty().take(DETAIL_CHARS)}")
        } catch (denied: GoogleAuthException) {
            TokenResult.Failed(denied.describe())
        }
    }

    /** 取 token 的三種結局。 */
    sealed interface TokenResult {
        data class Success(val token: String) : TokenResult

        /** 要先讓使用者看到這個畫面並點頭,才拿得到 token。 */
        data class NeedsConsent(val intent: Intent) : TokenResult

        data class Failed(val detail: String) : TokenResult
    }

    companion object {

        /** Android 帳號系統裡 Google 帳號的型別字串。 */
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"

        private const val DETAIL_CHARS = 180

        /**
         * Gemini / Antigravity 的用量查詢需要的 scope。
         *
         * 來自實測那支 app 的 OAuth 設定(APK 內字串)。`cloud-platform` 是 Code Assist
         * 那一組 API 的 scope——Gemini CLI 與 Antigravity 都用它。
         */
        const val SCOPE_CLOUD_PLATFORM = "https://www.googleapis.com/auth/cloud-platform"

        /**
         * 帳號選擇畫面。用 framework 的版本而不是 Play Services 的——
         * 它只做「挑一個系統上的 Google 帳號」,不牽涉任何 OAuth 註冊,
         * 所以不會因為我們沒在 Google Cloud 註冊就靜默失敗。
         */
        @Suppress("DEPRECATION")
        fun chooseAccountIntent(): Intent =
            AccountManager.newChooseAccountIntent(
                null,
                null,
                arrayOf(GOOGLE_ACCOUNT_TYPE),
                null,
                null,
                null,
                null
            )

        /** 從帳號選擇的結果取出 email;取不到就是使用者取消了。 */
        fun emailFrom(data: Intent?): String? =
            data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.takeIf { it.isNotBlank() }
    }
}

/**
 * 把 Google 的拒絕理由整理成一行。
 *
 * `GoogleAuthException` 的 message 常常就是一個代號(`UNREGISTERED_ON_API_CONSOLE`、
 * `INVALID_SCOPE`、`NeedPermission`…),那個代號才是判斷「該往哪個方向改」的關鍵,
 * 所以原樣帶出去,順便附上類別名——有些子類的 message 是空的。
 */
private fun GoogleAuthException.describe(): String {
    val code = message.orEmpty().trim()
    val name = this::class.simpleName.orEmpty()
    return listOf(name, code).filter { it.isNotEmpty() }.joinToString(": ").take(180)
}
