package com.kizakiworks.kizami.connector.claude

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Claude 走 **OAuth + Bearer**。
 * 用量端點是 `api.anthropic.com/api/oauth/usage`(帶 anthropic-version / anthropic-beta),
 * 解析用 `ClaudeUsageParser`。這裡用假 OkHttp client 驗那條路。
 */
class ClaudeConnectorTest {

    private val fetchedAt: Instant = Instant.parse("2026-07-27T15:00:00Z")

    private val config = OAuthConfig(
        clientId = "9d1c250a-e61b-44d9-88ed-5944d1962f5e",
        authorizeUrl = "https://claude.ai/oauth/authorize",
        tokenUrl = "https://console.anthropic.com/v1/oauth/token",
        redirectUri = "http://localhost:54545/callback"
    )

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private fun connector(client: OkHttpClient) = ClaudeConnector(config, client, now = { fetchedAt })

    private fun fetch(
        backend: RecordingBackend,
        token: Credentials = Credentials.OAuthToken("tok-abc")
    ): ConnectorResult<List<UsageSnapshot>> {
        val client = OkHttpClient.Builder().addInterceptor(backend).build()
        return runBlocking { connector(client).fetchUsage(token) }
    }

    @Test
    fun `spends an OAuth Bearer on the anthropic oauth usage endpoint`() {
        val backend = RecordingBackend(200, fixture("claude_usage.json"))

        val result = fetch(backend)

        assertTrue(result is ConnectorResult.Success)
        val req = backend.requests.single()
        assertEquals("https://api.anthropic.com/api/oauth/usage", req.url.toString())
        assertEquals("Bearer tok-abc", req.header("Authorization"))
        assertEquals("2023-06-01", req.header("anthropic-version"))
        assertEquals("oauth-2025-04-20", req.header("anthropic-beta"))
    }

    @Test
    fun `parses windows and plan from the usage response`() {
        val snapshots = (fetch(RecordingBackend(200, fixture("claude_usage.json"))) as ConnectorResult.Success).value
        assertTrue("expected some windows", snapshots.isNotEmpty())
        // subscriptionType 在 fixture 裡 → 應被翻成方案名蓋在每一筆上
        assertTrue("plan should be filled", snapshots.all { it.planName != null })
    }

    @Test
    fun `401 and 403 map to AuthExpired and keep the server's own words`() {
        listOf(401, 403).forEach { code ->
            val result = fetch(RecordingBackend(code, """{"error":"why"}"""))
            assertEquals(ConnectorResult.AuthExpired("""HTTP $code {"error":"why"}"""), result)
        }
    }

    @Test
    fun `a page that is not JSON asks to reconnect instead of disabling the provider`() {
        val result = fetch(RecordingBackend(200, "<html>Just a moment...</html>"))
        assertEquals(ConnectorResult.AuthExpired("response was not JSON"), result)
    }

    @Test
    fun `429 maps to RateLimited and keeps Retry-After`() {
        val result = fetch(RecordingBackend(429).apply { retryAfter = "1800" })
        assertEquals(ConnectorResult.RateLimited(Duration.ofMinutes(30)), result)
    }

    @Test
    fun `500 maps to ServerError`() {
        assertEquals(ConnectorResult.ServerError(500), fetch(RecordingBackend(500)))
    }

    @Test
    fun `a request that never completed maps to NetworkError`() {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("no route") }).build()
        val result = runBlocking { connector(client).fetchUsage(Credentials.OAuthToken("t")) }
        assertTrue(result is ConnectorResult.NetworkError)
    }

    @Test
    fun `an unrecognised body maps to EndpointChanged`() {
        assertTrue(fetch(RecordingBackend(200, """{"nope":1}""")) is ConnectorResult.EndpointChanged)
    }

    @Test
    fun `without an OAuth token it reports AuthExpired and sends nothing`() {
        val backend = RecordingBackend(200, fixture("claude_usage.json"))
        assertEquals(ConnectorResult.AuthExpired(), fetch(backend, Credentials.None))
        assertEquals(ConnectorResult.AuthExpired(), fetch(backend, Credentials.OAuthToken("  ")))
        assertTrue("must not hit the network without a token", backend.requests.isEmpty())
    }

    @Test
    fun `credentialSpec now drives an OAuth login`() {
        val spec = ClaudeConnector(config).credentialSpec()
        assertEquals(CredentialKind.OAUTH_PKCE, spec.kind)
        assertEquals(config, spec.oauth)
        assertTrue(spec.fields.isEmpty())
    }
}

/** OkHttp 的替身:灌一份回應,記下每次請求。 */
private class RecordingBackend(private val code: Int, private val body: String = "") : Interceptor {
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
