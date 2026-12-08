package com.kizakiworks.kizami.feature.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kizakiworks.kizami.core.googleauth.GoogleAuth
import kotlinx.coroutines.launch

/**
 * 系統的 Google 登入,**兩段式**。
 *
 * 這個 composable 不畫任何東西——畫面全由 Play Services 接管。
 * 它存在的意義是把兩個 Activity result 串起來:
 *
 * 1. **選帳號** — 使用者挑一個 Google 帳號。
 * 2. **取 token** — 這一步才會遇到授權同意。第一次一定要點頭,而那個同意畫面
 *    是夾在 `UserRecoverableAuthException` 裡送回來的。第一版把那個例外
 *    當成一般錯誤吃掉,結果就是「帳號選完什麼都沒發生」。
 *    現在把它的 intent 叫出來,使用者點完頭再重試一次。
 *
 * 只有真的拿到 token 才算成功——跟另外三家「抓到用量才算連上」是同一個標準:
 * 選了帳號不代表授權過,更不代表那個帳號有訂閱。
 */
@Composable
internal fun GoogleAccountPicker(
    onResult: (String?) -> Unit,
    onFailed: (String) -> Unit,
    onUnavailable: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auth = remember(context) { GoogleAuth(context) }

    // 選擇器只該開一次;少了這個旗標,轉螢幕的重組會再彈一次帳號清單
    var launched by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf<String?>(null) }

    // 同意畫面關掉之後重試一次。刻意只重試一次:使用者按了「拒絕」的話,
    // 再開一次只是同一個畫面反覆彈,那比失敗更煩人
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val account = email
        if (account == null) {
            onResult(null)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            when (val retry = auth.request(account, GoogleAuth.SCOPE_CLOUD_PLATFORM)) {
                is GoogleAuth.TokenResult.Success -> onResult(account)
                is GoogleAuth.TokenResult.NeedsConsent -> onFailed("consent declined")
                is GoogleAuth.TokenResult.Failed -> onFailed(retry.detail)
            }
        }
    }

    val signInLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val account = GoogleAuth.emailFrom(result.data)
        email = account
        if (account == null) {
            // 取消(RESULT_CANCELED)跟「選了但拿不到名字」是兩件事:
            // 前者是使用者的決定,後者代表選擇器本身出了問題,要說出來
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                onFailed("picker returned no account name")
            } else {
                onResult(null)
            }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            when (val first = auth.request(account, GoogleAuth.SCOPE_CLOUD_PLATFORM)) {
                is GoogleAuth.TokenResult.Success -> onResult(account)
                is GoogleAuth.TokenResult.NeedsConsent ->
                    runCatching { consentLauncher.launch(first.intent) }
                        .onFailure { onFailed("could not show consent") }

                is GoogleAuth.TokenResult.Failed -> onFailed(first.detail)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (launched) return@LaunchedEffect
        launched = true
        // 裝置沒有 Play Services(或被停用)時 intent 開不起來。
        // 那不是使用者做錯什麼,走跟「沒有瀏覽器」同一條錯誤路徑
        runCatching { signInLauncher.launch(GoogleAuth.chooseAccountIntent()) }
            .onFailure { onUnavailable() }
    }
}
