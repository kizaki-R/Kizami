package com.kizakiworks.kizami.sync

import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.oauth.OAuthResult
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * OAuth token 快過期就先換一張。
 *
 * 這是 OAuth 相對於「貼 token」最實際的好處:access token 幾小時就過期,
 * 有 refresh token 就能自己續,使用者不必每天重新連接一次。
 *
 * **同一家一次只准一個人換**:常駐服務、WorkManager、下拉刷新可能同時醒來。有些家的 refresh token
 * 用一次就作廢,兩邊拿同一張去換,晚到的那個會被當成盜用,整個登入可能被撤銷。
 */
internal class TokenRefresher(
    private val load: (ProviderId) -> Credentials?,
    private val save: (ProviderId, Credentials) -> Unit,
    private val exchange: suspend (OAuthConfig, String) -> OAuthResult
) {

    /**
     * @return 現在該用的憑證。null = 這家已經被斷開連接。
     *   換失敗**不清掉舊憑證**——可能只是暫時連不上,清掉就等於逼使用者重登。
     */
    suspend fun current(provider: ProviderId, config: OAuthConfig?, at: Instant): Credentials? {
        val stored = load(provider)
        if (config == null || !stored.isExpiring(at)) return stored

        return lockFor(provider).withLock {
            // 等鎖的期間別人可能已經換好了,所以一定要重讀,不能拿進來時那張去換
            val latest = load(provider)
            val token = (latest as? Credentials.OAuthToken)?.takeIf { it.needsRefresh(at) }
            val refreshToken = token?.refreshToken
            if (refreshToken == null) latest else renew(provider, config, token, refreshToken)
        }
    }

    /**
     * 換發與存檔是一體的,中途不能被取消:對方一收到請求舊的 refresh token 就可能作廢,
     * 新的若沒存到,下次開 app 就得重新登入。
     */
    private suspend fun renew(
        provider: ProviderId,
        config: OAuthConfig,
        old: Credentials.OAuthToken,
        refreshToken: String
    ): Credentials? = withContext(NonCancellable + Dispatchers.IO) {
        when (val result = exchange(config, refreshToken)) {
            is OAuthResult.Success -> {
                // 有些 provider 換發時不回新的 refresh token,那就沿用舊的
                val renewed = result.credentials.copy(refreshToken = result.credentials.refreshToken ?: refreshToken)
                // 換發期間使用者可能斷開連接或重新登入了,那時以他的動作為準,不能把舊帳號寫回去
                val now = load(provider)
                if (now == old) renewed.also { save(provider, it) } else now
            }

            // refresh token 被撤銷了:交給下游打端點時拿 401,UI 才會正確引導重新登入
            OAuthResult.Rejected -> old
            is OAuthResult.Unexpected -> old
            is OAuthResult.NetworkError -> old
        }
    }

    private fun Credentials?.isExpiring(at: Instant): Boolean = this is Credentials.OAuthToken && needsRefresh(at)

    private companion object {
        // 放在 companion:SyncOrchestrator 每次同步都會 new 一個,鎖跟著實例走就等於沒鎖
        val locks = ConcurrentHashMap<ProviderId, Mutex>()

        fun lockFor(provider: ProviderId): Mutex = locks.getOrPut(provider) { Mutex() }
    }
}
