package com.kizakiworks.kizami.connector.codex

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexSessionParserTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private fun accountIdOf(body: String): String? = checkNotNull(CodexSessionParser.parse(body)).accountId

    private fun base64Url(raw: String, padded: Boolean = false): String =
        (if (padded) Base64.getUrlEncoder() else Base64.getUrlEncoder().withoutPadding())
            .encodeToString(raw.toByteArray(Charsets.UTF_8))

    /** 手工造一顆 JWT。真的 access token 不帶 padding,所以預設也不帶。 */
    private fun jwt(payload: String, padded: Boolean = false): String =
        "eyJhbGciOiJSUzI1NiJ9.${base64Url(payload, padded)}.signature"

    private fun sessionWith(token: String, extra: String = ""): String =
        """{"accessToken":"$token"$extra}"""

    @Test
    fun `reads the token and the account id out of a real session payload`() {
        val session = checkNotNull(CodexSessionParser.parse(fixture("codex_session.json")))
        assertEquals("eyJhbGciOiJSUzI1NiJ9.fake-token-for-tests", session.accessToken)
        // 同時有 accountId 與 user.id 時,前者優先
        assertEquals("acc_01JQZ8", session.accountId)
    }

    @Test
    fun `finds the account id in every shape it has been seen in`() {
        assertEquals("a-dot-id", accountIdOf("""{"accessToken":"t","account":{"id":"a-dot-id"}}"""))
        assertEquals("a-user-acc", accountIdOf("""{"accessToken":"t","user":{"account_id":"a-user-acc"}}"""))
        assertEquals("a-camel", accountIdOf("""{"accessToken":"t","accountId":"a-camel"}"""))
        assertEquals("a-snake", accountIdOf("""{"accessToken":"t","account_id":"a-snake"}"""))
        assertEquals("a-user", accountIdOf("""{"accessToken":"t","user":{"id":"a-user"}}"""))
        assertEquals("a-account", accountIdOf("""{"accessToken":"t","account":{"account_id":"a-account"}}"""))
        assertEquals("a-array", accountIdOf("""{"accessToken":"t","accounts":[{"account_id":"a-array"}]}"""))
        assertEquals("a-array-id", accountIdOf("""{"accessToken":"t","accounts":[{"id":"a-array-id"}]}"""))
        assertEquals("a-map", accountIdOf("""{"accessToken":"t","accounts":{"acc_1":{"account_id":"a-map"}}}"""))
    }

    @Test
    fun `digs the account id out of the access token when the session does not carry one`() {
        val token = jwt("""{"https://api.openai.com/auth":{"chatgpt_account_id":"acc-from-jwt"}}""")

        assertEquals("acc-from-jwt", accountIdOf(sessionWith(token)))
    }

    @Test
    fun `takes the first entry of the plural claim when the singular one is missing`() {
        val token = jwt("""{"https://api.openai.com/auth":{"chatgpt_account_ids":["acc-first","acc-second"]}}""")

        assertEquals("acc-first", accountIdOf(sessionWith(token)))
    }

    @Test
    fun `decodes a payload that needs the url-safe alphabet, padded or not`() {
        // 這份 payload 的 base64 一定用得到 - 與 _,漏處理任何一個都解不出帳號 id
        val payload = """{"https://api.openai.com/auth":{"chatgpt_account_id":"acc-from-jwt"},"nonce":"?????~"}"""
        val segment = base64Url(payload)
        assertTrue("fixture 沒有 url-safe 字元就測不到這件事", segment.contains('-') && segment.contains('_'))

        assertEquals("acc-from-jwt", accountIdOf(sessionWith(jwt(payload))))
        // JWT 一律不帶 padding,但別人補了我們也要讀得出來
        assertEquals("acc-from-jwt", accountIdOf(sessionWith(jwt(payload, padded = true))))
    }

    /**
     * `user.id` 是**使用者** id,只是長得像帳號 id。拿它去填 ChatGPT-Account-ID 會被打回票,
     * 所以 token 裡伺服器自己簽的那個必須贏過它。
     */
    @Test
    fun `the token's claim beats our look-alike aliases, but loses to an explicit account field`() {
        val token = jwt("""{"https://api.openai.com/auth":{"chatgpt_account_id":"acc-from-jwt"}}""")

        assertEquals("acc-from-jwt", accountIdOf(sessionWith(token, ""","user":{"id":"user-8f2c1d"}""")))
        assertEquals("acc-explicit", accountIdOf(sessionWith(token, ""","account":{"id":"acc-explicit"}""")))
        assertEquals("acc-explicit", accountIdOf(sessionWith(token, ""","user":{"account_id":"acc-explicit"}""")))
    }

    @Test
    fun `a token that is not a usable jwt just means no account id`() {
        assertNull(accountIdOf(sessionWith("no-dots-at-all")))
        assertNull(accountIdOf("""{"accessToken":"header.!!not-base64!!.signature"}"""))
        assertNull(accountIdOf(sessionWith(jwt("not json at all"))))
        assertNull(accountIdOf(sessionWith(jwt("""{"sub":"user-8f2c1d"}"""))))
        assertNull(accountIdOf(sessionWith(jwt("""{"https://api.openai.com/auth":{"chatgpt_account_ids":[]}}"""))))
    }

    @Test
    fun `snake_case access token is accepted too`() {
        val session = checkNotNull(CodexSessionParser.parse("""{"access_token":"t-snake"}"""))
        assertEquals("t-snake", session.accessToken)
    }

    @Test
    fun `a session without any account id still parses`() {
        // 個人帳號就是這樣,少了 id 不代表這條管道壞了
        val session = checkNotNull(CodexSessionParser.parse("""{"accessToken":"t","expires":"2026-08-13T09:00:00Z"}"""))
        assertEquals("t", session.accessToken)
        assertNull(session.accountId)
    }

    @Test
    fun `an empty object is a logged-out session, and it parses to null`() {
        assertNull(CodexSessionParser.parse("{}"))
    }

    @Test
    fun `no usable access token yields null`() {
        assertNull(CodexSessionParser.parse("""{"user":{"id":"u"},"expires":"2026-08-13T09:00:00Z"}"""))
        assertNull(CodexSessionParser.parse("""{"accessToken":"   "}"""))
        assertNull(CodexSessionParser.parse("""{"accessToken":null}"""))
        assertNull(CodexSessionParser.parse("""{"accessToken":{"value":"nested"}}"""))
    }

    @Test
    fun `returns null when the payload stops looking like itself`() {
        assertNull(CodexSessionParser.parse(fixture("codex_session_renamed.json")))
        assertNull(CodexSessionParser.parse(""))
        assertNull(CodexSessionParser.parse("<html><body>Log in to continue</body></html>"))
        assertNull(CodexSessionParser.parse("""["accessToken","t"]"""))
    }
}
