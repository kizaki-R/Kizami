package com.kizakiworks.kizami.core.oauth

import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.network.GaugeHttp
import com.kizakiworks.kizami.core.network.HttpOutcome
import com.kizakiworks.kizami.core.network.execute
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OIDC discovery(RFC 8414 / OpenID Connect Discovery)。
 *
 * 有 discovery 的家(目前只有 xAI),登入前先抓一次
 * `.well-known/openid-configuration`,用它宣告的 authorize / token 端點
 * 取代我們寫死的值——對方搬端點時這家就不會斷。
 *
 * **任何失敗都退回寫死的值**:discovery 是加分項,不能變成單點故障。
 */
object OidcDiscovery {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun resolve(config: OAuthConfig, client: OkHttpClient = GaugeHttp.client): OAuthConfig {
        val url = config.discoveryUrl ?: return config
        val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
        return when (val outcome = client.execute(request)) {
            is HttpOutcome.Ok -> applyDiscovery(outcome.body, config)
            else -> config
        }
    }

    /** 解析 discovery 文件,把端點換上去。看不懂就原封不動退回。 */
    internal fun applyDiscovery(body: String, config: OAuthConfig): OAuthConfig {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return config
        val authorize = root["authorization_endpoint"]?.let {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        }?.takeIf { it.startsWith("https://") }
        val token = root["token_endpoint"]?.let {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        }?.takeIf { it.startsWith("https://") }

        // device code 端點(xAI 文件:`/oauth2/device/code`)。
        // 只在這家本來就設了 device code 時才換,沒設的家不因為文件有列就憑空多出這條路
        val device = root["device_authorization_endpoint"]?.let {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        }?.takeIf { it.startsWith("https://") }

        return config.copy(
            authorizeUrl = authorize ?: config.authorizeUrl,
            tokenUrl = token ?: config.tokenUrl,
            deviceCode = config.deviceCode?.let { d ->
                if (device != null) d.copy(deviceAuthorizationUrl = device) else d
            }
        )
    }
}
