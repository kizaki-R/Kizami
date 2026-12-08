package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.ProviderId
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
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用假的 OkHttp 後端驗 connector 的分流。token 與回應全是假的。 */
class GeminiOAuthConnectorTest {

    private val fetchedAt: Instant = Instant.parse("2026-10-21T10:00:00Z")
    private val token = Credentials.OAuthToken("tok-fake")
    private val config = OAuthConfig(
        clientId = "cid",
        authorizeUrl = "https://a.example/auth",
        tokenUrl = "https://a.example/token",
        redirectUri = "http://127.0.0.1:1/cb"
    )

    private val completeSummary = """{"groups":[{"buckets":[
        {"bucketId":"gemini-5h","remainingFraction":0.75,"resetTime":"2026-10-21T16:00:00Z"},
        {"bucketId":"gemini-weekly","remainingFraction":0.9},
        {"bucketId":"3p-5h","remainingFraction":0.4},
        {"bucketId":"3p-weekly","remainingFraction":1}]}]}"""

    /** 依「host + path」決定回什麼;沒登記的路徑回 404。可丟 IOException。 */
    private class Backend(private val routes: Map<String, () -> Pair<Int, String>>) : Interceptor {
        val seen = mutableListOf<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            seen += req
            val key = req.url.host + req.url.encodedPath
            val (code, body) = routes[key]?.invoke() ?: (404 to "")
            return Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("stub")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private val prodSummary = "cloudcode-pa.googleapis.com/v1internal:retrieveUserQuotaSummary"
    private val dailySummary = "daily-cloudcode-pa.googleapis.com/v1internal:retrieveUserQuotaSummary"
    private val prodLoad = "cloudcode-pa.googleapis.com/v1internal:loadCodeAssist"

    private fun connector(backend: Backend) =
        GeminiOAuthConnector(config, OkHttpClient.Builder().addInterceptor(backend).build(), now = { fetchedAt })

    @Test
    fun `success reads the quota, sends the bearer token, and picks up the plan`() = runBlocking {
        val backend = Backend(
            mapOf(
                prodSummary to { 200 to completeSummary },
                prodLoad to { 200 to """{"paidTier":{"name":"Google AI Pro"}}""" }
            )
        )
        val result = connector(backend).fetchUsage(token) as ConnectorResult.Success

        assertEquals(4, result.value.size)
        assertEquals("Pro", result.value.first().planName)
        val summaryReq = backend.seen.single { it.url.encodedPath.endsWith("retrieveUserQuotaSummary") }
        assertEquals("Bearer tok-fake", summaryReq.header("Authorization"))
        assertEquals("POST", summaryReq.method)
        // 帶齊四池就不再問 daily
        assertTrue(backend.seen.none { it.url.host.startsWith("daily") })
    }

    private fun Backend.summaryBodies(): List<String> = seen
        .filter { it.url.encodedPath.endsWith("retrieveUserQuotaSummary") }
        .map { request -> Buffer().also { checkNotNull(request.body).writeTo(it) }.readUtf8() }

    @Test
    fun `the project from loadCodeAssist is sent with the quota request`() = runBlocking {
        listOf(""""proj-fake"""", """{"id":"proj-fake"}""").forEach { project ->
            val backend = Backend(
                mapOf(
                    prodSummary to { 200 to completeSummary },
                    prodLoad to { 200 to """{"cloudaicompanionProject":$project}""" }
                )
            )
            val c = connector(backend)
            c.fetchUsage(token)

            assertEquals(listOf("""{"project":"proj-fake"}"""), backend.summaryBodies())
            // project 是帳號識別,不能出現在診斷裡
            assertTrue(!c.diagnostics.value.toString().contains("proj-fake"))
        }
    }

    @Test
    fun `without a project the quota body stays empty`() = runBlocking {
        val backend = Backend(mapOf(prodSummary to { 200 to completeSummary }, prodLoad to { 200 to "{}" }))
        connector(backend).fetchUsage(token)
        assertEquals(listOf("{}"), backend.summaryBodies())
    }

    @Test
    fun `a rejected project falls back to the empty body instead of reporting a dead login`() = runBlocking {
        var calls = 0
        val backend = Backend(
            mapOf(
                prodSummary to { if (calls++ == 0) 403 to "nope" else 200 to completeSummary },
                prodLoad to { 200 to """{"cloudaicompanionProject":"proj-fake"}""" }
            )
        )
        val result = connector(backend).fetchUsage(token) as ConnectorResult.Success

        assertEquals(4, result.value.size)
        assertEquals(listOf("""{"project":"proj-fake"}""", "{}"), backend.summaryBodies())
    }

    @Test
    fun `an incomplete prod answer is merged with daily`() = runBlocking {
        val backend = Backend(
            mapOf(
                prodSummary to { 200 to """{"groups":[{"buckets":[{"bucketId":"3p-5h","remainingFraction":0.4}]}]}""" },
                dailySummary to { 200 to """{"groups":[{"buckets":[{"bucketId":"gemini-5h","remainingFraction":0.5}]}]}""" }
            )
        )
        val result = connector(backend).fetchUsage(token) as ConnectorResult.Success
        assertEquals(2, result.value.size)
    }

    @Test
    fun `plan lookup failing does not hurt usage`() = runBlocking {
        val backend = Backend(mapOf(prodSummary to { 200 to completeSummary }, prodLoad to { 500 to "x" }))
        val result = connector(backend).fetchUsage(token) as ConnectorResult.Success
        assertEquals(null, result.value.first().planName)
    }

    @Test
    fun `unrecognised 200 body is EndpointChanged carrying status and the first 600 chars`() = runBlocking {
        val long = """{"somethingNew":"${"x".repeat(2_000)}"}"""
        val backend = Backend(mapOf(prodSummary to { 200 to long }))
        val result = connector(backend).fetchUsage(token) as ConnectorResult.EndpointChanged

        assertTrue(result.detail, result.detail.startsWith("HTTP 200"))
        assertTrue(result.detail.contains("somethingNew"))
        // 600 字樣本 + 前綴 + 省略號,絕不是整份 2000 字
        assertTrue(result.detail.length < 700)
    }

    @Test
    fun `auth failures are AuthExpired with the provider's words, never EndpointChanged`() = runBlocking {
        val body = """{"error":{"code":403,"message":"Cloud Code Private API has not been used in project 1 before"}}"""
        val result = connector(Backend(mapOf(prodSummary to { 403 to body }))).fetchUsage(token)

        val expired = result as ConnectorResult.AuthExpired
        assertTrue(expired.detail!!, expired.detail!!.contains("403"))
        assertTrue(expired.detail!!, expired.detail!!.contains("has not been used"))

        assertTrue(connector(Backend(mapOf(prodSummary to { 401 to "" }))).fetchUsage(token) is ConnectorResult.AuthExpired)
    }

    @Test
    fun `no network is NetworkError`() = runBlocking {
        val backend = Backend(mapOf(prodSummary to { throw IOException("down") }, dailySummary to { throw IOException("down") }))
        assertTrue(connector(backend).fetchUsage(token) is ConnectorResult.NetworkError)
    }

    @Test
    fun `429 is RateLimited and 5xx is ServerError`() = runBlocking {
        assertTrue(
            connector(
                Backend(
                    mapOf(
                        prodSummary to {
                            429 to ""
                        },
                        dailySummary to { 429 to "" }
                    )
                )
            ).fetchUsage(token) is ConnectorResult.RateLimited
        )
        val server = connector(Backend(mapOf(prodSummary to { 503 to "" }, dailySummary to { 503 to "" }))).fetchUsage(token)
        assertEquals(503, (server as ConnectorResult.ServerError).code)
    }

    @Test
    fun `credentials that are not an oauth token need a reconnect`() = runBlocking {
        val result = connector(Backend(emptyMap())).fetchUsage(Credentials.SessionCookie("c", "gemini.google.com"))
        assertTrue(result is ConnectorResult.AuthExpired)
    }

    @Test
    fun `first connect with a recognised but empty summary shows the raw body instead of a silent blank`() = runBlocking {
        val backend = Backend(mapOf(prodSummary to { 200 to """{"groups":[]}""" }, dailySummary to { 200 to """{"groups":[]}""" }))
        val c = connector(backend)

        val test = c.testConnection(token) as ConnectorResult.EndpointChanged
        assertTrue(test.detail, test.detail.contains("groups"))
        // 背景同步時同樣的回應只是空的 Success,不 kill switch
        assertEquals(emptyList<Any>(), (c.fetchUsage(token) as ConnectorResult.Success).value)
    }

    @Test
    fun `diagnostics start empty, fill after a fetch with the hosts that answered, and never carry the token`() = runBlocking {
        val backend = Backend(
            mapOf(
                prodSummary to {
                    200 to
                        """{"groups":[{"displayName":"Claude and GPT models","buckets":[{"bucketId":"3p-5h","remainingFraction":0.4}]}]}"""
                },
                dailySummary to {
                    200 to """{"groups":[{"displayName":"Gemini models","buckets":[{"bucketId":"gemini-5h","remainingFraction":0.5}]}]}"""
                }
            )
        )
        val c = connector(backend)
        assertEquals(null, c.diagnostics.value)

        c.fetchUsage(token)

        val diag = c.diagnostics.value!!
        assertEquals(fetchedAt, diag.fetchedAt)
        assertEquals(listOf("prod", "daily"), diag.hosts)
        assertEquals(listOf("3p-5h" to "prod", "gemini-5h" to "daily"), diag.buckets.map { it.bucketId to it.host })
        assertTrue(diag.buckets.all { it.stored })
        // 診斷只放 bucket 的數字與名稱:整個物件的文字化裡不該出現 token
        assertTrue(!diag.toString().contains("tok-fake"))
    }

    @Test
    fun `a failed fetch keeps the previous diagnostics with their own timestamp instead of inventing new ones`() = runBlocking {
        var code = 200
        val backend = Backend(mapOf(prodSummary to { code to completeSummary }, dailySummary to { code to "" }))
        val c = connector(backend)
        c.fetchUsage(token)
        val before = c.diagnostics.value
        assertEquals(4, before!!.buckets.size)

        code = 503
        assertTrue(c.fetchUsage(token) is ConnectorResult.ServerError)
        assertEquals(before, c.diagnostics.value)
    }

    @Test
    fun `the registry hands out the diagnostics flow only for connectors that have one`() {
        val gemini = GeminiOAuthConnector(config)
        val registry = ConnectorRegistry(automatic = listOf(gemini), manual = emptyList())
        assertEquals(gemini.diagnostics, registry.diagnostics(ProviderId.GEMINI))
        assertEquals(null, registry.diagnostics(ProviderId.CLAUDE))
    }

    @Test
    fun `spec is oauth with the injected config`() {
        val spec = GeminiOAuthConnector(config).credentialSpec()
        assertEquals(CredentialKind.OAUTH_PKCE, spec.kind)
        assertEquals(config, spec.oauth)
    }
}
