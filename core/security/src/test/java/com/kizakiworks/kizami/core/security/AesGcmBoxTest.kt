package com.kizakiworks.kizami.core.security

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AesGcmBoxTest {

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val key = newKey()
    private val plain = """{"kind":"oauth","a":"at-fake","b":"rt-fake"}"""

    @Test
    fun `封起來再打開是原文`() {
        val sealed = AesGcmBox.seal(key, "claude", plain)

        assertEquals(plain, AesGcmBox.open(key, "claude", sealed))
    }

    @Test
    fun `同樣的內容每次密文都不同`() {
        assertNotEquals(AesGcmBox.seal(key, "claude", plain), AesGcmBox.seal(key, "claude", plain))
    }

    @Test
    fun `搬到別家的欄位打不開`() {
        val sealed = AesGcmBox.seal(key, "claude", plain)

        assertNull(AesGcmBox.open(key, "codex", sealed))
    }

    @Test
    fun `換了金鑰打不開`() {
        val sealed = AesGcmBox.seal(key, "claude", plain)

        assertNull(AesGcmBox.open(newKey(), "claude", sealed))
    }

    @Test
    fun `被改過的密文打不開`() {
        val sealed = AesGcmBox.seal(key, "claude", plain)
        val last = sealed.length - 5
        val tampered = sealed.replaceRange(last, last + 1, if (sealed[last] == 'A') "B" else "A")

        assertNull(AesGcmBox.open(key, "claude", tampered))
    }

    @Test
    fun `垃圾輸入回 null 而不是丟例外`() {
        assertNull(AesGcmBox.open(key, "claude", "不是 base64"))
        assertNull(AesGcmBox.open(key, "claude", ""))
        assertNull(AesGcmBox.open(key, "claude", "AAAA"))
    }
}
