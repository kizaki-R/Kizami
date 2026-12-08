package com.kizakiworks.kizami.core.oauth

import org.junit.Assert.assertEquals
import org.junit.Test

class OidcDiscoveryTest {

    private val config = OAuthProviders.GROK

    @Test
    fun `replaces endpoints from a discovery document`() {
        // 形狀照 auth.x.ai 的 .well-known/openid-configuration
        val body = """
            {
              "issuer": "https://auth.x.ai",
              "authorization_endpoint": "https://auth.x.ai/moved/authorize",
              "token_endpoint": "https://auth.x.ai/moved/token",
              "jwks_uri": "https://auth.x.ai/.well-known/jwks.json",
              "response_types_supported": ["code"]
            }
        """.trimIndent()

        val resolved = OidcDiscovery.applyDiscovery(body, config)
        assertEquals("https://auth.x.ai/moved/authorize", resolved.authorizeUrl)
        assertEquals("https://auth.x.ai/moved/token", resolved.tokenUrl)
        // 其餘欄位(client_id、scope、redirect)不受 discovery 影響
        assertEquals(config.clientId, resolved.clientId)
        assertEquals(config.redirectUri, resolved.redirectUri)
    }

    @Test
    fun `falls back to hardcoded endpoints on garbage`() {
        assertEquals(config, OidcDiscovery.applyDiscovery("<html>503</html>", config))
        assertEquals(config, OidcDiscovery.applyDiscovery("{}", config))
        assertEquals(config, OidcDiscovery.applyDiscovery("", config))
    }

    @Test
    fun `refuses to downgrade endpoints to http`() {
        val body = """{"authorization_endpoint":"http://evil.example.com/a","token_endpoint":"http://evil.example.com/t"}"""
        assertEquals(config, OidcDiscovery.applyDiscovery(body, config))
    }
}
