package com.kizakiworks.kizami.core.security

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import java.security.KeyStore
import java.time.Instant
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 憑證的唯一出入口。值用 Android Keystore 裡的 AES-256-GCM 金鑰加密後存 SharedPreferences,
 * key = providerId。**這裡的東西不進 Room、不進 log、不進 git、不出裝置。**
 */
class CredentialStore(context: Context) {

    private val prefs: SharedPreferences by lazy {
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    }

    private val secretKey: SecretKey by lazy { loadOrCreateKey() }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 會等到寫進磁碟才返回,請在 IO 執行緒呼叫。不用 `apply()`:換發後舊的 refresh token 可能已經作廢,
     * 新的還沒落地行程就被砍的話,使用者得重新登入。
     */
    @SuppressLint("ApplySharedPref")
    fun save(provider: ProviderId, credentials: Credentials) {
        val encoded = json.encodeToString(CredentialDto.serializer(), credentials.toDto())
        prefs.edit().putString(provider.key, AesGcmBox.seal(secretKey, provider.key, encoded)).commit()
    }

    fun load(provider: ProviderId): Credentials? {
        val sealed = prefs.getString(provider.key, null) ?: return null
        val raw = AesGcmBox.open(secretKey, provider.key, sealed) ?: return null
        return runCatching { json.decodeFromString(CredentialDto.serializer(), raw).toModel() }.getOrNull()
    }

    fun clear(provider: ProviderId) {
        prefs.edit().remove(provider.key).apply()
    }

    fun connectedProviders(): Set<ProviderId> =
        prefs.all.keys.mapNotNull(ProviderId::fromKey).toSet()

    fun isConnected(provider: ProviderId): Boolean = prefs.contains(provider.key)

    private companion object {
        const val FILE_NAME = "gauge_credentials"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "kizami_credentials"
        const val KEY_BITS = 256

        // 鎖放在 companion:兩個實例同時第一次存取時,後產的金鑰會蓋掉前一把
        fun loadOrCreateKey(): SecretKey = synchronized(this) {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            store.getKey(KEY_ALIAS, null) as? SecretKey ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                .apply {
                    init(
                        KeyGenParameterSpec
                            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(KEY_BITS)
                            .build()
                    )
                }
                .generateKey()
        }
    }
}

@Serializable
internal data class CredentialDto(val kind: String, val a: String? = null, val b: String? = null, val expiresAtEpochSec: Long? = null)

private fun Credentials.toDto(): CredentialDto = when (this) {
    is Credentials.OAuthToken -> CredentialDto("oauth", accessToken, refreshToken, expiresAt?.epochSecond)
    is Credentials.ApiKey -> CredentialDto("api_key", key)
    is Credentials.SessionCookie -> CredentialDto("cookie", cookies, domain)
    // 只存 email。token 由 Play Services 管快取與續期,我們多存一份只是多一個會過期的祕密
    is Credentials.GoogleAccount -> CredentialDto("google", email)
    Credentials.None -> CredentialDto("none")
}

private fun CredentialDto.toModel(): Credentials = when (kind) {
    "oauth" -> Credentials.OAuthToken(
        accessToken = a.orEmpty(),
        refreshToken = b,
        expiresAt = expiresAtEpochSec?.let(Instant::ofEpochSecond)
    )
    "api_key" -> Credentials.ApiKey(a.orEmpty())
    "cookie" -> Credentials.SessionCookie(a.orEmpty(), b.orEmpty())
    "google" -> Credentials.GoogleAccount(a.orEmpty())
    else -> Credentials.None
}
