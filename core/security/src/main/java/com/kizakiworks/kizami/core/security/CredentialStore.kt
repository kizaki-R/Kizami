package com.kizakiworks.kizami.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.ProviderId
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 憑證的唯一出入口。Keystore master key + EncryptedSharedPreferences,
 * key = providerId。**這裡的東西不進 Room、不進 log、不進 git、不出裝置。**
 */
class CredentialStore(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun save(provider: ProviderId, credentials: Credentials) {
        val encoded = json.encodeToString(CredentialDto.serializer(), credentials.toDto())
        prefs.edit().putString(provider.key, encoded).apply()
    }

    fun load(provider: ProviderId): Credentials? {
        val raw = prefs.getString(provider.key, null) ?: return null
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
