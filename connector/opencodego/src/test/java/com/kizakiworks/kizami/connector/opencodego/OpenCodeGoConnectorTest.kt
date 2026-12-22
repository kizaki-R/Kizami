package com.kizakiworks.kizami.connector.opencodego

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.Credentials
import java.io.IOException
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

class OpenCodeGoConnectorTest {

    private val key = Credentials.ApiKey("oc_sk_test123")
    private val body = """{"usage":{"rolling":{"status":"ok","percent":30,"resetsAt":"2026-12-11T09:00:00.000Z"}}}"""

    private class Backend(private val code: Int, private val payload: String, private val offline: Boolean = false) : Interceptor {
        val seen = mutableListOf<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            seen += chain.request()
            if (offline) throw IOException("down")
            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("stub")
                .body(payload.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private fun connector(backend: Backend) = OpenCodeGoConnector(
        client = OkHttpClient.Builder().addInterceptor(backend).build(),
        now = { Instant.parse("2026-12-11T04:00:00Z") }
    )

    @Test
    fun `sends the key as a bearer token with an honest user agent`() = runBlocking {
        val backend = Backend(200, body)
        val result = connector(backend).fetchUsage(key)
        assertTrue(result is ConnectorResult.Success)
        val request = backend.seen.single()
        assertEquals("/inference/go/v1/usage", request.url.encodedPath)
        assertEquals("Bearer oc_sk_test123", request.header("Authorization"))
        assertTrue(request.header("User-Agent")!!.startsWith("Kizami"))
    }

    @Test
    fun `a missing key is auth expired without any request`() = runBlocking {
        val backend = Backend(200, body)
        assertTrue(connector(backend).fetchUsage(Credentials.None) is ConnectorResult.AuthExpired)
        assertTrue(backend.seen.isEmpty())
    }

    @Test
    fun `a key with characters a header cannot carry is reported, not thrown`() = runBlocking {
        listOf("oc_sk_\u6e2c\u8a66", "oc_sk_a\nb", "oc_sk_a\u200b", "oc sk").forEach { bad ->
            val backend = Backend(200, body)
            val result = connector(backend).fetchUsage(Credentials.ApiKey(bad)) as ConnectorResult.AuthExpired
            // 說明會顯示在畫面上也可能被截圖,不能把 key 帶出去
            assertTrue(!result.detail.isNullOrBlank() && "oc_sk_" !in result.detail!!)
            assertTrue(backend.seen.isEmpty())
        }
    }

    @Test
    fun `403 keeps the server's wording so the user can tell a missing subscription from a weak key`() = runBlocking {
        val text = """{"type":"error","error":{"type":"EntitlementError","message":"OpenCode Go subscription required."}}"""
        val result = connector(Backend(403, text)).fetchUsage(key)
        val expired = result as ConnectorResult.AuthExpired
        assertTrue(expired.detail!!.startsWith("HTTP 403"))
        assertTrue(expired.detail!!.contains("EntitlementError"))
    }

    @Test
    fun `401 is auth expired`() = runBlocking {
        assertTrue(connector(Backend(401, "{}")).fetchUsage(key) is ConnectorResult.AuthExpired)
    }

    @Test
    fun `json it does not recognise is endpoint changed but a non json page is not`() = runBlocking {
        assertTrue(connector(Backend(200, """{"hello":1}""")).fetchUsage(key) is ConnectorResult.EndpointChanged)
        assertTrue(connector(Backend(200, "<html>login</html>")).fetchUsage(key) is ConnectorResult.AuthExpired)
    }

    @Test
    fun `network failure is not an endpoint change`() = runBlocking {
        assertTrue(connector(Backend(200, body, offline = true)).fetchUsage(key) is ConnectorResult.NetworkError)
    }

    @Test
    fun `the form asks for one secret field`() {
        val spec = connector(Backend(200, body)).credentialSpec()
        assertEquals(CredentialKind.API_KEY, spec.kind)
        assertEquals(1, spec.fields.size)
        assertEquals(Credentials.ApiKey("oc_sk_x"), spec.build(mapOf("api_key" to " oc_sk_x ")))
    }
}
