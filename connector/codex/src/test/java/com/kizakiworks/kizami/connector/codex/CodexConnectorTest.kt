package com.kizakiworks.kizami.connector.codex

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.WindowType
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Codex 走 **OAuth + Bearer**:用量端點是 `chatgpt.com/backend-api/wham/usage`,
 * account-id 從 token 的 JWT 取。這裡用假 OkHttp client 驗那條路。
 */
class CodexConnectorTest {

    private val fetchedAt: Instant = Instant.parse("2026-08-06T10:00:00Z")

    private val config = OAuthConfig(
        clientId = "app_EMoamEEZ73f0CkXaXp7hrann",
        authorizeUrl = "https://auth.openai.com/oauth/authorize",
        tokenUrl = "https://auth.openai.com/oauth/token",
        redirectUri = "http://localhost:1455/auth/callback"
    )

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    /** 造一個 JWT:middle segment 解出來含 chatgpt_account_id,好驗 account-id header。 */
    private fun tokenWithAccount(accountId: String): String {
        val payload = """{"https://api.openai.com/auth":{"chatgpt_account_id":"$accountId"}}"""
        val mid = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        return "header.$mid.sig"
    }

    private fun connector(client: OkHttpClient) = CodexConnector(config, client, now = { fetchedAt })

    private fun backend(code: Int, body: String = "") = RecordingBackend(code, body)

    private fun fetch(
        backend: RecordingBackend,
        token: Credentials = Credentials.OAuthToken(tokenWithAccount("acc_01JQZ8"))
    ): ConnectorResult<List<com.kizakiworks.kizami.core.model.UsageSnapshot>> {
        val client = OkHttpClient.Builder().addInterceptor(backend).build()
        return runBlocking { connector(client).fetchUsage(token) }
    }

    @Test
    fun `spends an OAuth Bearer on wham usage and parses the windows`() {
        val backend = backend(200, fixture("codex_usage.json"))

        val result = fetch(backend)

        val snapshots = (result as ConnectorResult.Success).value
        assertEquals(43.2f, snapshots.single { it.windowType == WindowType.FIVE_HOUR }.utilizationPct!!, 0.01f)
        val req = backend.requests.single()
        assertEquals("/backend-api/wham/usage", req.url.encodedPath)
        assertEquals("Bearer ${tokenWithAccount("acc_01JQZ8")}", req.header("Authorization"))
        assertEquals("codex-1", req.header("OpenAI-Beta"))
        assertEquals(null, req.header("originator"))
        assertEquals(false, req.header("User-Agent")!!.startsWith("Mozilla"))
    }

    @Test
    fun `account id is pulled from the token JWT and sent as the header`() {
        val backend = backend(200, fixture("codex_usage.json"))
        fetch(backend, Credentials.OAuthToken(tokenWithAccount("acc_XYZ")))
        assertEquals("acc_XYZ", backend.requests.single().header("ChatGPT-Account-ID"))
    }

    @Test
    fun `a personal token with no account claim simply omits the header`() {
        val backend = backend(200, fixture("codex_usage.json"))
        val result = fetch(backend, Credentials.OAuthToken("plain-token-no-jwt"))
        assertTrue(result is ConnectorResult.Success)
        assertNull(backend.requests.single().header("ChatGPT-Account-ID"))
    }

    @Test
    fun `401 and 403 map to AuthExpired and keep the server's own words`() {
        listOf(401, 403).forEach { code ->
            val result = fetch(backend(code, """{"error":"why"}"""))
            assertEquals(ConnectorResult.AuthExpired("""HTTP $code {"error":"why"}"""), result)
        }
    }

    @Test
    fun `a page that is not JSON asks to reconnect instead of disabling the provider`() {
        val result = fetch(backend(200, "<html>Just a moment...</html>"))
        assertEquals(ConnectorResult.AuthExpired("response was not JSON"), result)
    }

    @Test
    fun `429 maps to RateLimited and keeps Retry-After`() {
        val result = fetch(backend(429).apply { retryAfter = "1800" })
        assertEquals(ConnectorResult.RateLimited(Duration.ofMinutes(30)), result)
    }

    @Test
    fun `500 maps to ServerError`() {
        assertEquals(ConnectorResult.ServerError(500), fetch(backend(500)))
    }

    @Test
    fun `a request that never completed maps to NetworkError`() {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("no route") }).build()
        val result = runBlocking { connector(client).fetchUsage(Credentials.OAuthToken(tokenWithAccount("a"))) }
        assertTrue(result is ConnectorResult.NetworkError)
    }

    @Test
    fun `an unrecognised body maps to EndpointChanged`() {
        assertTrue(fetch(backend(200, """{"hello":"world"}""")) is ConnectorResult.EndpointChanged)
    }

    @Test
    fun `without an OAuth token it reports AuthExpired and sends nothing`() {
        val backend = backend(200, fixture("codex_usage.json"))
        assertEquals(ConnectorResult.AuthExpired(), fetch(backend, Credentials.None))
        assertEquals(ConnectorResult.AuthExpired(), fetch(backend, Credentials.OAuthToken("  ")))
        assertTrue("must not hit the network without a token", backend.requests.isEmpty())
    }

    @Test
    fun `credentialSpec now drives an OAuth login`() {
        val spec = CodexConnector(config).credentialSpec()
        assertEquals(CredentialKind.OAUTH_PKCE, spec.kind)
        assertEquals(config, spec.oauth)
        assertTrue(spec.fields.isEmpty())
    }
}

/** OkHttp 的替身:灌一份回應,記下每次請求(驗 header 用)。 */
private class RecordingBackend(private val code: Int, private val body: String) : Interceptor {
    var retryAfter: String? = null
    val requests = mutableListOf<Request>()

    override fun intercept(chain: Interceptor.Chain): Response {
        requests += chain.request()
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("stub")
            .body(body.toResponseBody("application/json".toMediaType()))
            .apply { retryAfter?.let { header("Retry-After", it) } }
            .build()
    }
}
