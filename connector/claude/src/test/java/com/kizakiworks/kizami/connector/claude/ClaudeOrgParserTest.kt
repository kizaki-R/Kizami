package com.kizakiworks.kizami.connector.claude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClaudeOrgPlanTest {

    @Test
    fun `a payment method is never mistaken for a plan tier`() {
        // 實機踩過:org 上的 billing_type = "stripe_subscription" 被寬鬆比對
        // 轉成「stripe subscription」顯示在卡片上,看起來就像一個方案名
        assertNull(ClaudeUsageParser.knownPlanName("stripe_subscription"))
        assertNull(ClaudeUsageParser.knownPlanName("invoice"))
        assertNull(ClaudeUsageParser.knownPlanName("manual"))
        assertNull(ClaudeUsageParser.knownPlanName(""))
        assertNull(ClaudeUsageParser.knownPlanName(null))
    }

    @Test
    fun `known tiers still come through`() {
        assertEquals("Pro", ClaudeUsageParser.knownPlanName("pro"))
        assertEquals("Max 5x", ClaudeUsageParser.knownPlanName("max_5x"))
        assertEquals("Max 20x", ClaudeUsageParser.knownPlanName("MAX_20X"))
        assertEquals("Team", ClaudeUsageParser.knownPlanName("team"))
    }

    @Test
    fun `billing_type is no longer even read off the org`() {
        val body = """[{"uuid":"7f4d2e10-88ab-4c6f-9e33-5c1b0a7d9f42","billing_type":"stripe_subscription"}]"""
        assertNull(ClaudeOrgParser.select(body)!!.plan)
    }
}

class ClaudeOrgParserTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    @Test
    fun `picks the chat-capable org even when it is not the first one`() {
        // 排第一的是 API org,它的 usage 跟訂閱額度完全無關
        assertEquals(
            "7f4d2e10-88ab-4c6f-9e33-5c1b0a7d9f42",
            ClaudeOrgParser.parse(fixture("claude_organizations.json"))
        )
    }

    @Test
    fun `falls back to the first org when nobody declares chat`() {
        val body = """
            [
              {"uuid":"11111111-2222-3333-4444-555555555555","capabilities":["api"]},
              {"uuid":"66666666-7777-8888-9999-000000000000","capabilities":["api"]}
            ]
        """.trimIndent()
        assertEquals("11111111-2222-3333-4444-555555555555", ClaudeOrgParser.parse(body))
    }

    @Test
    fun `falls back to the first org carrying a usable uuid`() {
        // 已知能在真帳號上跑起來的實作就是無條件拿第一個 org,所以「沒人宣告 chat」時
        // 我們必須退回同一個選擇——先跳過沒有 uuid、uuid 不成形的那些,再取第一個
        val body = """
            [
              {"name":"no uuid at all","capabilities":["api"]},
              {"uuid":"","capabilities":["api"]},
              {"uuid":"../../admin","capabilities":["api"]},
              {"uuid":"11111111-2222-3333-4444-555555555555","capabilities":["api"]},
              {"uuid":"66666666-7777-8888-9999-000000000000","capabilities":["api"]}
            ]
        """.trimIndent()
        assertEquals("11111111-2222-3333-4444-555555555555", ClaudeOrgParser.parse(body))
    }

    @Test
    fun `falls back when capabilities is missing or not a string array`() {
        val body = """
            [
              {"uuid":"11111111-2222-3333-4444-555555555555"},
              {"uuid":"66666666-7777-8888-9999-000000000000","capabilities":{"chat":true}}
            ]
        """.trimIndent()
        assertEquals("11111111-2222-3333-4444-555555555555", ClaudeOrgParser.parse(body))
    }

    @Test
    fun `returns null when the account has no orgs`() {
        assertNull(ClaudeOrgParser.parse("[]"))
    }

    @Test
    fun `returns null when no entry carries a uuid`() {
        assertNull(ClaudeOrgParser.parse("""[{"name":"nameless"},{"capabilities":["chat"]}]"""))
    }

    @Test
    fun `returns null when the endpoint changes shape`() {
        assertNull(ClaudeOrgParser.parse(fixture("claude_organizations_renamed.json")))
    }

    @Test
    fun `returns null for garbage instead of throwing`() {
        assertNull(ClaudeOrgParser.parse("<html>502 Bad Gateway</html>"))
        assertNull(ClaudeOrgParser.parse(""))
    }

    @Test
    fun `skips a uuid that would escape the usage path`() {
        // uuid 直接被拼進 URL,所以像這樣的值必須在解析階段就被丟掉
        val body = """
            [
              {"uuid":"../../admin","capabilities":["chat"]},
              {"uuid":"66666666-7777-8888-9999-000000000000","capabilities":["api"]}
            ]
        """.trimIndent()
        assertEquals("66666666-7777-8888-9999-000000000000", ClaudeOrgParser.parse(body))
    }
}
