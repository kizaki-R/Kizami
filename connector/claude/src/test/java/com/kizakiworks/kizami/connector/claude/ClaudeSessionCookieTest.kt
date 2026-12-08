package com.kizakiworks.kizami.connector.claude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClaudeSessionCookieTest {

    @Test
    fun `pulls sessionKey out of a full cookie jar`() {
        val raw = "ajs_anonymous_id=abc; sessionKey=sk-ant-sid01-xyz; lastActiveOrg=7f4d"
        assertEquals("sk-ant-sid01-xyz", ClaudeSessionCookie.extract(raw))
    }

    @Test
    fun `keeps a value that contains equals signs`() {
        // base64 尾巴的 '=' 是真的會出現的,切太多刀等於送出一個壞掉的 token
        val raw = "a=1; sessionKey=sk-ant-sid01-AA==; b=2"
        assertEquals("sk-ant-sid01-AA==", ClaudeSessionCookie.extract(raw))
    }

    @Test
    fun `tolerates stray whitespace around name and value`() {
        val raw = "  a=1 ;   sessionKey =  sk-ant-sid01-xyz  ; b=2"
        assertEquals("sk-ant-sid01-xyz", ClaudeSessionCookie.extract(raw))
    }

    @Test
    fun `returns null when sessionKey is absent`() {
        assertNull(ClaudeSessionCookie.extract("a=1; b=2"))
        assertNull(ClaudeSessionCookie.extract(""))
    }

    @Test
    fun `does not match a cookie whose name merely contains sessionKey`() {
        assertNull(ClaudeSessionCookie.extract("notsessionKey=zzz; sessionKeyBackup=yyy"))
    }

    @Test
    fun `picks the real sessionKey even when a look-alike comes first`() {
        val raw = "notsessionKey=zzz; sessionKey=sk-ant-sid01-xyz"
        assertEquals("sk-ant-sid01-xyz", ClaudeSessionCookie.extract(raw))
    }

    @Test
    fun `treats an empty value as not connected`() {
        assertNull(ClaudeSessionCookie.extract("sessionKey=; b=2"))
    }
}
