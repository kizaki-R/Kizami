package com.kizakiworks.kizami.connector.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * cookie 合併的語意。這是「三週後 session 不死」的核心——
 * 把它釘死在 JVM 測試裡,因為實機要等三週才驗得出對錯。
 */
class CookieMergeTest {

    @Test
    fun `a rolled session token overwrites the old one, order preserved`() {
        val current = "cf_clearance=abc; sessionKey=OLD; ajs_id=xyz"
        val setCookies = listOf("sessionKey=NEW; Path=/; Expires=Wed, 09 Sep 2026 10:18:14 GMT; HttpOnly; Secure")

        val merged = CookieMerge.merge(current, setCookies)

        assertEquals("cf_clearance=abc; sessionKey=NEW; ajs_id=xyz", merged)
    }

    @Test
    fun `a brand-new cookie is appended`() {
        val merged = CookieMerge.merge("sessionKey=A", listOf("__cf_bm=fresh; Path=/; Secure"))
        assertEquals("sessionKey=A; __cf_bm=fresh", merged)
    }

    @Test
    fun `attributes on the Set-Cookie are dropped, only name=value survives`() {
        val merged = CookieMerge.merge("a=1", listOf("b=2; Domain=.claude.ai; Path=/; Max-Age=999; SameSite=Lax"))
        assertEquals("a=1; b=2", merged)
    }

    @Test
    fun `an empty value deletes the cookie (server logout signal)`() {
        val merged = CookieMerge.merge("sessionKey=A; junk=1", listOf("junk=; Expires=Thu, 01 Jan 1970 00:00:00 GMT"))
        assertEquals("sessionKey=A", merged)
    }

    @Test
    fun `no Set-Cookie means no change, so we never write the store for nothing`() {
        val current = "sessionKey=A; cf_clearance=b"
        assertFalse(CookieMerge.changes(current, emptyList()))
        assertEquals(current, CookieMerge.merge(current, emptyList()))
    }

    @Test
    fun `re-sending the identical cookie is not a change`() {
        val current = "sessionKey=A"
        assertFalse(CookieMerge.changes(current, listOf("sessionKey=A; Path=/")))
    }

    @Test
    fun `a genuinely rolled token is detected as a change`() {
        assertTrue(CookieMerge.changes("sessionKey=OLD", listOf("sessionKey=NEW; Path=/")))
    }

    @Test
    fun `malformed Set-Cookie lines are ignored, not crashed on`() {
        val merged = CookieMerge.merge("a=1", listOf("", "   ", "=nonsense", "b=2"))
        assertEquals("a=1; b=2", merged)
    }
}
