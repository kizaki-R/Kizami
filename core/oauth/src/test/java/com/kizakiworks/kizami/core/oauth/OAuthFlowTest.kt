package com.kizakiworks.kizami.core.oauth

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * token 回應的解析。
 *
 * 註:`Pkce` 與 `extractCode` 用到 `android.util.Base64` / `android.net.Uri`,
 * 在純 JVM 測試裡是空殼,所以那兩塊要靠實機驗。這裡只測不碰 Android API 的部分——
 * 而那也剛好是最容易在 provider 改版時默默壞掉的一塊。
 */
class OAuthFlowTest {

    private val now: Instant = Instant.parse("2026-07-28T12:00:00Z")

    @Test
    fun `reads access, refresh and expiry`() {
        val body = """
            {"access_token":"at-123","refresh_token":"rt-456","expires_in":3600,"token_type":"Bearer"}
        """.trimIndent()

        val result = OAuthFlow.parseToken(body, now)
        assertNotNull(result)
        val credentials = result!!.credentials

        assertEquals("at-123", credentials.accessToken)
        assertEquals("rt-456", credentials.refreshToken)
        assertEquals(now.plusSeconds(3600), credentials.expiresAt)
    }

    @Test
    fun `tolerates a response with no refresh token`() {
        val result = OAuthFlow.parseToken("""{"access_token":"at-only","expires_in":900}""", now)
        assertEquals("at-only", result?.credentials?.accessToken)
        assertNull(result?.credentials?.refreshToken)
    }

    @Test
    fun `tolerates a response with no expiry`() {
        val result = OAuthFlow.parseToken("""{"access_token":"at-forever"}""", now)
        assertEquals("at-forever", result?.credentials?.accessToken)
        // 沒給到期時間就永遠不會主動 refresh,交給 401 處理
        assertNull(result?.credentials?.expiresAt)
    }

    @Test
    fun `rejects anything without an access token`() {
        assertNull(OAuthFlow.parseToken("""{"error":"invalid_grant"}""", now))
        assertNull(OAuthFlow.parseToken("""{"access_token":""}""", now))
        assertNull(OAuthFlow.parseToken("<html>502</html>", now))
        assertNull(OAuthFlow.parseToken("", now))
    }
}

class ManualCodeTest {

    private val state = "state-abc"

    @Test
    fun `accepts the code-hash-state format anthropic displays`() {
        assertEquals("the-code", OAuthFlow.extractManualCode("the-code#state-abc", state))
    }

    @Test
    fun `accepts a bare code and trims whitespace`() {
        assertEquals("the-code", OAuthFlow.extractManualCode("  the-code  ", state))
    }

    @Test
    fun `accepts a pasted callback url`() {
        val url = "https://platform.claude.com/oauth/code/callback?code=the-code&state=state-abc"
        assertEquals("the-code", OAuthFlow.extractManualCode(url, state))
    }

    @Test
    fun `rejects a mismatched state in any format`() {
        // state 對不上 = 可能是別人騙來的碼,一律丟掉
        assertNull(OAuthFlow.extractManualCode("the-code#wrong", state))
        assertNull(
            OAuthFlow.extractManualCode(
                "https://platform.claude.com/oauth/code/callback?code=x&state=wrong",
                state
            )
        )
    }

    @Test
    fun `rejects empty input`() {
        assertNull(OAuthFlow.extractManualCode("", state))
        assertNull(OAuthFlow.extractManualCode("   ", state))
        assertNull(OAuthFlow.extractManualCode("#state-abc", state))
    }
}

class ClaudeLoginConfigTest {

    @Test
    fun `claude primary flow is loopback on the claude code cli port`() {
        assertEquals(
            LoopbackEndpoint(54545, "/callback"),
            LoopbackRedirectServer.parseEndpoint(OAuthProviders.CLAUDE.redirectUri)
        )
        // 自動流程不帶 code=true——那是叫託管頁「把碼顯示出來」的參數
        assertNull(OAuthProviders.CLAUDE.extraAuthParams["code"])
    }

    @Test
    fun `claude keeps a hosted paste fallback on the same client`() {
        val fallback = OAuthProviders.CLAUDE.pasteFallback
        assertNotNull(fallback)
        // 備援是託管 callback 頁(非 loopback),code=true 讓頁面顯示 code#state
        assertNull(LoopbackRedirectServer.parseEndpoint(fallback!!.redirectUri))
        assertEquals("true", fallback.extraAuthParams["code"])
        assertEquals(OAuthProviders.CLAUDE.clientId, fallback.clientId)
        assertEquals(OAuthProviders.CLAUDE.tokenUrl, fallback.tokenUrl)
    }

    @Test
    fun `只要求讀用量需要的權限`() {
        assertEquals(listOf("user:profile"), OAuthProviders.CLAUDE.scopes)
        assertEquals(listOf("user:profile"), OAuthProviders.CLAUDE.pasteFallback!!.scopes)
        // 能代發請求或建 API key 的權限一律不要
        assertFalse("api:access" in OAuthProviders.GROK.scopes)
        assertNull(OAuthProviders.GROK.extraAuthParams["referrer"])
    }
}

class TokenRequestBodyTest {

    @Test
    fun `codex exchanges with a standard form body`() {
        val body = OAuthFlow.tokenRequestBody(
            OAuthProviders.CODEX,
            mapOf("grant_type" to "authorization_code", "code" to "c1")
        )
        val text = okio.Buffer().also(body::writeTo).readUtf8()
        assertEquals("application/x-www-form-urlencoded", body.contentType().toString())
        assertEquals("grant_type=authorization_code&code=c1", text)
    }

    @Test
    fun `claude exchanges with a json body`() {
        val body = OAuthFlow.tokenRequestBody(
            OAuthProviders.CLAUDE,
            mapOf("grant_type" to "authorization_code", "code" to "c1", "state" to "s1")
        )
        val text = okio.Buffer().also(body::writeTo).readUtf8()
        assertEquals("application/json; charset=utf-8", body.contentType().toString())
        assertEquals("""{"grant_type":"authorization_code","code":"c1","state":"s1"}""", text)
    }
}

class OAuthTokenExpiryTest {

    private val now: Instant = Instant.parse("2026-07-28T12:00:00Z")

    private fun token(expiresInSeconds: Long?, refresh: String? = "rt") =
        com.kizakiworks.kizami.core.model.Credentials.OAuthToken(
            accessToken = "at",
            refreshToken = refresh,
            expiresAt = expiresInSeconds?.let(now::plusSeconds)
        )

    @Test
    fun `refreshes five minutes before expiry, not at expiry`() {
        // 還有 10 分鐘 → 不用換
        org.junit.Assert.assertFalse(token(600).needsRefresh(now))
        // 只剩 4 分鐘 → 該換了
        org.junit.Assert.assertTrue(token(240).needsRefresh(now))
    }

    @Test
    fun `never refreshes without a refresh token`() {
        org.junit.Assert.assertFalse(token(60, refresh = null).needsRefresh(now))
        org.junit.Assert.assertFalse(token(60, refresh = "").needsRefresh(now))
    }

    @Test
    fun `never refreshes when the provider gave no expiry`() {
        org.junit.Assert.assertFalse(token(null).needsRefresh(now))
    }
}
