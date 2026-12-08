package com.kizakiworks.kizami.core.oauth

import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Google 的 Antigravity client 在 token 端點要求 client_secret(其他家是純 PKCE 公開 client,不能多帶)。
 * 這裡釘住兩件事:有設才帶、沒設不帶;換 token 與 refresh 兩條路都要帶。
 * 值全是假的。
 */
class ClientSecretTest {

    private class Capture(private val code: Int = 200, private val body: String) : Interceptor {
        var url: String? = null
        var sent: String = ""

        override fun intercept(chain: Interceptor.Chain): Response {
            val req: Request = chain.request()
            url = req.url.toString()
            sent = req.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
            return Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("stub")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private val now = { Instant.parse("2026-10-21T12:00:00Z") }
    private val ok = """{"access_token":"at-fake","refresh_token":"rt-fake","expires_in":3599}"""
    private val withSecret = OAuthProviders.GEMINI.copy(clientSecret = "fake-secret")

    @Test
    fun `authorization code exchange sends client_secret when configured`() = runBlocking {
        val capture = Capture(body = ok)
        val client = OkHttpClient.Builder().addInterceptor(capture).build()

        val result = OAuthFlow.exchangeCodeDetailed(withSecret, "code-1", "verifier-1", client = client, now = now)

        assertTrue(result is TokenOutcome.Success)
        assertEquals("https://oauth2.googleapis.com/token", capture.url)
        assertTrue(capture.sent, capture.sent.contains("client_secret=fake-secret"))
        assertTrue(capture.sent.contains("grant_type=authorization_code"))
        assertTrue(capture.sent.contains("code_verifier=verifier-1"))
        assertTrue(capture.sent.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A51121%2Foauth-callback"))
    }

    @Test
    fun `refresh sends client_secret when configured`() = runBlocking {
        val capture = Capture(body = ok)
        val client = OkHttpClient.Builder().addInterceptor(capture).build()

        val result = OAuthFlow.refresh(withSecret, "rt-old", client, now)

        assertTrue(result is OAuthResult.Success)
        assertTrue(capture.sent, capture.sent.contains("client_secret=fake-secret"))
        assertTrue(capture.sent.contains("grant_type=refresh_token"))
        assertTrue(capture.sent.contains("refresh_token=rt-old"))
    }

    @Test
    fun `providers without a secret never send the field`() = runBlocking {
        val capture = Capture(body = ok)
        val client = OkHttpClient.Builder().addInterceptor(capture).build()

        OAuthFlow.exchangeCodeDetailed(OAuthProviders.CODEX, "c", "v", client = client, now = now)
        assertFalse(capture.sent, capture.sent.contains("client_secret"))
        OAuthFlow.refresh(OAuthProviders.GROK, "r", client, now)
        assertFalse(capture.sent, capture.sent.contains("client_secret"))

        assertNull(OAuthProviders.CLAUDE.clientSecret)
        assertNull(OAuthProviders.CODEX.clientSecret)
        assertNull(OAuthProviders.GROK.clientSecret)
    }

    @Test
    fun `a rejected exchange keeps the provider's explanation`() = runBlocking {
        val capture = Capture(code = 400, body = """{"error":"redirect_uri_mismatch","error_description":"Bad Request"}""")
        val client = OkHttpClient.Builder().addInterceptor(capture).build()

        val result = OAuthFlow.exchangeCodeDetailed(withSecret, "c", "v", client = client, now = now) as TokenOutcome.Rejected

        assertEquals(400, result.code)
        assertTrue(result.body.contains("redirect_uri_mismatch"))
        // 舊 API 的行為不變:仍然是 Rejected
        val legacy = OAuthFlow.exchangeCode(withSecret, "c", "v", client = client, now = now)
        assertEquals(OAuthResult.Rejected, legacy)
    }

    @Test
    fun `a success status without an access token does not echo the body`() = runBlocking {
        val capture = Capture(body = """{"id_token":"secret-looking","refresh_token":"x"}""")
        val client = OkHttpClient.Builder().addInterceptor(capture).build()

        val result = OAuthFlow.exchangeCodeDetailed(withSecret, "c", "v", client = client, now = now) as TokenOutcome.Unexpected

        assertFalse(result.detail, result.detail.contains("secret-looking"))
    }

    @Test
    fun `gemini config asks for offline access with a forced consent screen on a loopback redirect`() {
        val g = OAuthProviders.GEMINI
        assertEquals("offline", g.extraAuthParams["access_type"])
        assertEquals("consent", g.extraAuthParams["prompt"])
        assertEquals(LoopbackEndpoint(51121, "/oauth-callback"), LoopbackRedirectServer.parseEndpoint(g.redirectUri))
        assertTrue(g.scopes.contains("https://www.googleapis.com/auth/cloud-platform"))
        // Google 的 device flow 不收 cloud-platform,所以這家不能設 deviceCode
        assertNull(g.deviceCode)
        assertFalse(g.verified)
    }

    @Test
    fun `grok prefers device code, with the old flow kept as the fallback`() {
        assertTrue(OAuthProviders.GROK.deviceCode != null)
        assertFalse(OAuthProviders.GROK.browserFirst)
        assertTrue(OAuthProviders.GROK.preferPaste)
        // Claude 實機正常,不能被動到
        assertNull(OAuthProviders.CLAUDE.deviceCode)
    }

    @Test
    fun `codex signs in through the browser first on the 127 loopback, with device code behind it`() {
        val codex = OAuthProviders.CODEX
        assertTrue(codex.browserFirst)
        assertFalse(codex.preferPaste)
        assertTrue(codex.deviceCode != null)
        assertEquals(LoopbackEndpoint(1455, "/auth/callback"), LoopbackRedirectServer.parseEndpoint(codex.redirectUri))
        assertEquals("true", codex.extraAuthParams["codex_cli_simplified_flow"])
    }
}
