package com.kizakiworks.kizami.core.oauth

import com.kizakiworks.kizami.core.model.DeviceCodeConfig
import com.kizakiworks.kizami.core.model.DeviceCodeStyle
import com.kizakiworks.kizami.core.model.OAuthConfig
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 依序吐預先排好的回應(code, body),或丟 IOException;同時記下每個收到的請求。 */
internal class Script(vararg replies: Reply) : Interceptor {
    data class Reply(val code: Int = 200, val body: String = "", val fail: Boolean = false)

    private val queue = ArrayDeque(replies.toList())
    val requests = mutableListOf<Pair<Request, String>>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        requests += req to (req.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty())
        val reply = queue.removeFirstOrNull() ?: error("script exhausted at ${req.url}")
        if (reply.fail) throw IOException("boom")
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(reply.code)
            .message("stub")
            .body(reply.body.toResponseBody("application/json".toMediaType()))
            .build()
    }
}

internal abstract class DeviceCodeTestBase {

    internal fun client(script: Script) = OkHttpClient.Builder().addInterceptor(script).build()

    internal val now: () -> Instant = { Instant.parse("2026-10-21T12:00:00Z") }

    internal val rfcConfig = OAuthConfig(
        clientId = "client-x",
        authorizeUrl = "https://auth.example/authorize",
        tokenUrl = "https://auth.example/token",
        redirectUri = "http://127.0.0.1:1/cb",
        scopes = listOf("openid", "offline_access"),
        deviceCode = DeviceCodeConfig(DeviceCodeStyle.RFC8628, "https://auth.example/device/code")
    )

    internal val openAiConfig = OAuthConfig(
        clientId = "app_fake",
        authorizeUrl = "https://auth.example/oauth/authorize",
        tokenUrl = "https://auth.example/oauth/token",
        redirectUri = "http://localhost:1455/auth/callback",
        deviceCode = DeviceCodeConfig(
            style = DeviceCodeStyle.OPENAI_DEVICEAUTH,
            deviceAuthorizationUrl = "https://auth.example/api/accounts/deviceauth/usercode",
            verificationUrl = "https://auth.example/codex/device",
            tokenRedirectUri = "https://auth.example/deviceauth/callback"
        )
    )

    internal val rfcDeviceReply = Script.Reply(
        body = """{"device_code":"dc-1","user_code":"ABCD-1234","verification_uri":"https://auth.example/device",
            |"verification_uri_complete":"https://auth.example/device?user_code=ABCD-1234","expires_in":600,"interval":5}"""
            .trimMargin()
    )

    internal val pending = Script.Reply(400, """{"error":"authorization_pending"}""")
    internal val tokenOk = Script.Reply(body = """{"access_token":"at-fake","refresh_token":"rt-fake","expires_in":3600}""")

    internal fun protocol(script: Script, config: OAuthConfig, clock: () -> Long): DeviceCodeProtocol =
        if (config.deviceCode!!.style == DeviceCodeStyle.RFC8628) {
            Rfc8628Protocol(config, client(script), clock, now)
        } else {
            OpenAiDeviceAuthProtocol(config, client(script), clock, now)
        }
}

/**
 * Device code 的輪詢狀態機。全部用假的 HTTP 後端 + 假的時鐘,不碰網路、不真的睡。
 * token / code 全是捏的假值。
 */
internal class DeviceCodeFlowTest : DeviceCodeTestBase() {
    // ---- RFC 8628 ------------------------------------------------------

    @Test
    fun `rfc8628 start reads code, urls, expiry and interval`() = runTest {
        val script = Script(rfcDeviceReply)
        val result = DeviceCodeFlow.start(rfcConfig, client(script), nowMillis = { 1_000L })

        val session = (result as DeviceCodeStart.Ready).session
        assertEquals("ABCD-1234", session.userCode)
        assertEquals("https://auth.example/device", session.verificationUrl)
        assertEquals("https://auth.example/device?user_code=ABCD-1234", session.openUrl)
        assertEquals(1_000L + 600_000L, session.expiresAtMillis)
        assertEquals(5, session.intervalSeconds)

        val (request, body) = script.requests.single()
        assertEquals("https://auth.example/device/code", request.url.toString())
        assertTrue(body.contains("client_id=client-x"))
        assertTrue(body, body.contains("scope=openid+offline_access") || body.contains("scope=openid%20offline_access"))
    }

    @Test
    fun `rfc8628 start falls back to the plain verification uri`() = runTest {
        val script = Script(
            Script.Reply(body = """{"device_code":"d","user_code":"U","verification_uri":"https://v.example/x"}""")
        )
        val session = (DeviceCodeFlow.start(rfcConfig, client(script)) as DeviceCodeStart.Ready).session
        assertEquals("https://v.example/x", session.openUrl)
        // 沒給 expires_in / interval 時用預設,不能是 0(0 會變成狂打)
        assertEquals(DeviceCodeFlow.DEFAULT_INTERVAL_SECONDS, session.intervalSeconds)
    }

    @Test
    fun `start failure carries the provider's own words`() = runTest {
        val script = Script(Script.Reply(400, """{"error":"unauthorized_client","error_description":"device grant not allowed"}"""))
        val failed = DeviceCodeFlow.start(rfcConfig, client(script)) as DeviceCodeStart.Failed
        assertTrue(failed.detail, failed.detail.contains("unauthorized_client"))
        assertTrue(failed.detail, failed.detail.contains("device grant not allowed"))
    }

    @Test
    fun `start with a response missing fields does not echo the body`() = runTest {
        val script = Script(Script.Reply(body = """{"device_code":"secret-dc"}"""))
        val failed = DeviceCodeFlow.start(rfcConfig, client(script)) as DeviceCodeStart.Failed
        assertTrue(failed.detail.contains("user_code"))
        assertFalse(failed.detail.contains("secret-dc"))
    }

    @Test
    fun `start offline reports it instead of throwing`() = runTest {
        val failed = DeviceCodeFlow.start(rfcConfig, client(Script(Script.Reply(fail = true)))) as DeviceCodeStart.Failed
        assertTrue(failed.detail.contains("IOException"))
    }

    @Test
    fun `pending then slow_down then success, honouring and growing the interval`() = runTest {
        val script = Script(
            rfcDeviceReply,
            pending,
            Script.Reply(400, """{"error":"slow_down"}"""),
            pending,
            tokenOk
        )
        var clock = 0L
        val sleeps = mutableListOf<Long>()
        val p = protocol(script, rfcConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session

        val result = DeviceCodeFlow.awaitWith(p, session, { clock }) { ms ->
            sleeps += ms
            clock += ms
        }

        val ok = result as DeviceCodeResult.Success
        assertEquals("at-fake", ok.credentials.accessToken)
        assertEquals("rt-fake", ok.credentials.refreshToken)
        // 先等 5s 才問第一次;第二次回 slow_down,之後間隔 +5s 變 10s 並維持
        assertEquals(listOf(5_000L, 5_000L, 10_000L, 10_000L), sleeps)

        // 輪詢請求帶的是 device_code grant 與 device_code,不是別的
        val pollBody = script.requests.last().second
        assertTrue(pollBody.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
        assertTrue(pollBody.contains("device_code=dc-1"))
        assertTrue(pollBody.contains("client_id=client-x"))
    }

    @Test
    fun `expired_token ends as Expired without more polling`() = runTest {
        val script = Script(rfcDeviceReply, pending, Script.Reply(400, """{"error":"expired_token"}"""))
        var clock = 0L
        val p = protocol(script, rfcConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val result = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it }
        assertEquals(DeviceCodeResult.Expired, result)
        assertEquals(3, script.requests.size)
    }

    @Test
    fun `access_denied ends as Denied`() = runTest {
        val script = Script(rfcDeviceReply, Script.Reply(400, """{"error":"access_denied"}"""))
        var clock = 0L
        val p = protocol(script, rfcConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        assertEquals(DeviceCodeResult.Denied, DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it })
    }

    @Test
    fun `local deadline passing counts as Expired even if the server keeps saying pending`() = runTest {
        // expires_in 600、interval 5:第 120 次睡眠後超過期限。腳本只備好 119 個 pending 之後就不該再被問
        val script = Script(rfcDeviceReply, *Array(200) { pending })
        var clock = 0L
        val p = protocol(script, rfcConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val result = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it }
        assertEquals(DeviceCodeResult.Expired, result)
        assertTrue(script.requests.size <= 121)
    }

    @Test
    fun `unknown error is fatal and keeps the provider's words`() = runTest {
        val script = Script(rfcDeviceReply, Script.Reply(400, """{"error":"invalid_client","error_description":"nope"}"""))
        var clock = 0L
        val p = protocol(script, rfcConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val failed = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it } as DeviceCodeResult.Failed
        assertTrue(failed.detail, failed.detail.contains("invalid_client"))
        assertTrue(failed.detail, failed.detail.contains("nope"))
    }

    @Test
    fun `a few network hiccups are tolerated, a persistent one is reported`() = runTest {
        val tolerated = Script(rfcDeviceReply, Script.Reply(fail = true), Script.Reply(fail = true), tokenOk)
        var clock = 0L
        val p1 = protocol(tolerated, rfcConfig, { clock })
        val s1 = (p1.requestCode() as DeviceCodeStart.Ready).session
        assertTrue(DeviceCodeFlow.awaitWith(p1, s1, { clock }) { clock += it } is DeviceCodeResult.Success)

        val dead = Script(rfcDeviceReply, *Array(DeviceCodeFlow.MAX_TRANSIENT) { Script.Reply(fail = true) })
        clock = 0L
        val p2 = protocol(dead, rfcConfig, { clock })
        val s2 = (p2.requestCode() as DeviceCodeStart.Ready).session
        val failed = DeviceCodeFlow.awaitWith(p2, s2, { clock }) { clock += it } as DeviceCodeResult.Failed
        assertTrue(failed.detail, failed.detail.contains("IOException"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `cancelling stops polling for good`() = runTest {
        // 這題不碰真的 IO(IO 執行緒的完成時間跟虛擬時間對不上,計數會抖),用假協定數次數
        var polls = 0
        val fake = object : DeviceCodeProtocol {
            override suspend fun requestCode(): DeviceCodeStart = DeviceCodeStart.Failed("unused")
            override suspend fun pollOnce(session: DeviceCodeSession): PollStep {
                polls++
                return PollStep.Pending
            }
        }
        val session = DeviceCodeSession("C", "https://v.example", null, expiresAtMillis = 3_600_000L, intervalSeconds = 5, handle = "h")

        var result: DeviceCodeResult? = null
        val job = launch { result = DeviceCodeFlow.awaitWith(fake, session, { testScheduler.currentTime }) }
        advanceTimeBy(11_000) // 第 5、10 秒各問一次
        assertEquals(2, polls)

        job.cancel()
        advanceTimeBy(600_000)
        assertEquals("取消之後不該再有請求", 2, polls)
        assertEquals(null, result)
        assertTrue(job.isCancelled)
    }

    @Test
    fun `client_secret is sent on the device poll when the config has one`() = runTest {
        val script = Script(rfcDeviceReply, tokenOk)
        val config = rfcConfig.copy(clientSecret = "fake-secret")
        var clock = 0L
        val p = protocol(script, config, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it }
        assertTrue(script.requests.last().second.contains("client_secret=fake-secret"))
    }
}

/** OpenAI 的 deviceauth 方言(Codex CLI `--device-auth`)與 discovery 的 device 端點。 */
internal class OpenAiDeviceAuthTest : DeviceCodeTestBase() {

    // ---- OpenAI deviceauth ----------------------------------------------

    private val openAiUserCode = Script.Reply(body = """{"device_auth_id":"da-1","user_code":"WXYZ-9999","interval":"3"}""")

    @Test
    fun `openai start reads a string interval and uses the fixed verification page`() = runTest {
        val script = Script(openAiUserCode)
        val session = (DeviceCodeFlow.start(openAiConfig, client(script), nowMillis = { 0L }) as DeviceCodeStart.Ready).session
        assertEquals("WXYZ-9999", session.userCode)
        assertEquals("https://auth.example/codex/device", session.openUrl)
        assertEquals(3, session.intervalSeconds)
        assertEquals(DeviceCodeFlow.DEFAULT_EXPIRES_SECONDS * 1_000L, session.expiresAtMillis)
        val (request, body) = script.requests.single()
        assertEquals("https://auth.example/api/accounts/deviceauth/usercode", request.url.toString())
        assertEquals("""{"client_id":"app_fake"}""", body)
    }

    @Test
    fun `openai start also accepts the usercode spelling`() = runTest {
        val script = Script(Script.Reply(body = """{"device_auth_id":"da","usercode":"Q-1","interval":5}"""))
        val session = (DeviceCodeFlow.start(openAiConfig, client(script)) as DeviceCodeStart.Ready).session
        assertEquals("Q-1", session.userCode)
    }

    @Test
    fun `openai 404 on usercode says device login is unavailable`() = runTest {
        val failed = DeviceCodeFlow.start(openAiConfig, client(Script(Script.Reply(404)))) as DeviceCodeStart.Failed
        assertTrue(failed.detail, failed.detail.contains("404"))
    }

    @Test
    fun `openai 403 and 404 mean not yet approved, then the code is exchanged with the given verifier`() = runTest {
        val script = Script(
            openAiUserCode,
            Script.Reply(403),
            Script.Reply(404),
            Script.Reply(body = """{"authorization_code":"ac-1","code_challenge":"cc","code_verifier":"cv-1"}"""),
            tokenOk
        )
        var clock = 0L
        val p = protocol(script, openAiConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val result = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it }

        assertEquals("at-fake", (result as DeviceCodeResult.Success).credentials.accessToken)

        val polls = script.requests.drop(1)
        assertEquals("https://auth.example/api/accounts/deviceauth/token", polls[0].first.url.toString())
        assertEquals("""{"device_auth_id":"da-1","user_code":"WXYZ-9999"}""", polls[0].second)

        val (exchangeRequest, exchangeBody) = polls.last()
        assertEquals("https://auth.example/oauth/token", exchangeRequest.url.toString())
        assertTrue(exchangeBody.contains("grant_type=authorization_code"))
        assertTrue(exchangeBody.contains("code=ac-1"))
        assertTrue(exchangeBody.contains("code_verifier=cv-1"))
        assertTrue(exchangeBody.contains("client_id=app_fake"))
        assertTrue(exchangeBody.contains("redirect_uri=https%3A%2F%2Fauth.example%2Fdeviceauth%2Fcallback"))
    }

    @Test
    fun `openai exchange rejection surfaces the body and is not retried`() = runTest {
        val script = Script(
            openAiUserCode,
            Script.Reply(body = """{"authorization_code":"ac-1","code_challenge":"cc","code_verifier":"cv-1"}"""),
            Script.Reply(400, """{"error":"invalid_grant","error_description":"code already used"}""")
        )
        var clock = 0L
        val p = protocol(script, openAiConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val failed = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it } as DeviceCodeResult.Failed
        assertTrue(failed.detail, failed.detail.contains("invalid_grant"))
        assertTrue(failed.detail, failed.detail.contains("code already used"))
        assertEquals(3, script.requests.size)
    }

    @Test
    fun `openai unexpected poll status is fatal with the status shown`() = runTest {
        val script = Script(openAiUserCode, Script.Reply(418, "teapot"))
        var clock = 0L
        val p = protocol(script, openAiConfig, { clock })
        val session = (p.requestCode() as DeviceCodeStart.Ready).session
        val failed = DeviceCodeFlow.awaitWith(p, session, { clock }) { clock += it } as DeviceCodeResult.Failed
        assertTrue(failed.detail, failed.detail.contains("418"))
    }

    @Test
    fun `discovery replaces the device endpoint only for providers that have device code`() {
        val doc = """{"authorization_endpoint":"https://a.example/auth","token_endpoint":"https://a.example/tok",
            |"device_authorization_endpoint":"https://a.example/device/code"}
        """.trimMargin()
        val withDevice = OidcDiscovery.applyDiscovery(doc, rfcConfig)
        assertEquals("https://a.example/device/code", withDevice.deviceCode!!.deviceAuthorizationUrl)

        val without = OidcDiscovery.applyDiscovery(doc, rfcConfig.copy(deviceCode = null))
        assertEquals(null, without.deviceCode)
        assertNotNull(withDevice.tokenUrl)
    }
}
