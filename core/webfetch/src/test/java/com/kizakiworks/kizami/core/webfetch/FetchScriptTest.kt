package com.kizakiworks.kizami.core.webfetch

import com.kizakiworks.kizami.connector.api.OriginRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Base64Test {

    @Test
    fun `round-trips arbitrary bytes including the awkward lengths`() {
        // 0/1/2 個尾位元組是 base64 補位邏輯的三條分支
        listOf(0, 1, 2, 3, 4, 5, 255).forEach { size ->
            val bytes = ByteArray(size) { (it * 7 - 128).toByte() }
            assertArrayEquals(bytes, Base64.decode(Base64.encode(bytes)))
        }
    }

    @Test
    fun `round-trips the byte values that utf-8 would corrupt`() {
        // 0x80..0xFF 經過 UTF-8 轉換會變成 U+FFFD;gRPC-Web 的位元組必須原樣回來
        val bytes = ByteArray(256) { it.toByte() }
        assertArrayEquals(bytes, Base64.decode(Base64.encode(bytes)))
    }

    @Test
    fun `matches the rfc 4648 reference vectors`() {
        assertEquals("", Base64.encode(ByteArray(0)))
        assertEquals("Zg==", Base64.encode("f".toByteArray()))
        assertEquals("Zm8=", Base64.encode("fo".toByteArray()))
        assertEquals("Zm9v", Base64.encode("foo".toByteArray()))
        assertEquals("Zm9vYmFy", Base64.encode("foobar".toByteArray()))
    }

    @Test
    fun `decodes garbage to empty instead of throwing`() {
        assertArrayEquals(ByteArray(0), Base64.decode("!!!not base64!!!"))
        assertArrayEquals(ByteArray(0), Base64.decode("<html>502</html>"))
    }
}

class JsStringTest {

    @Test
    fun `escapes quotes and backslashes`() {
        assertEquals("\"a\\\"b\"", FetchScript.jsString("a\"b"))
        assertEquals("\"a\\\\b\"", FetchScript.jsString("a\\b"))
        assertEquals("\"a\\nb\"", FetchScript.jsString("a\nb"))
    }

    @Test
    fun `neutralises the characters that break out of an injected script`() {
        // 關閉標籤與 U+2028/2029(JS 裡算換行)是注入腳本最典型的兩種爆法
        assertFalse(FetchScript.jsString("</script>").contains("<"))
        assertFalse(FetchScript.jsString("</script>").contains(">"))
        assertFalse(FetchScript.jsString("a\u2028b").contains("\u2028"))
        assertFalse(FetchScript.jsString("a\u2029b").contains("\u2029"))
    }

    @Test
    fun `escapes non-ascii so the script survives any transport encoding`() {
        assertEquals("\"\\u4e2d\"", FetchScript.jsString("中"))
    }
}

class FetchScriptBuildTest {

    private fun script(request: OriginRequest) = FetchScript.build("req-1", request, "__bridge")

    @Test
    fun `sends cookies and reports back through the bridge`() {
        val out = script(OriginRequest(path = "/api/organizations"))
        assertTrue(out.contains("credentials:'include'"))
        assertTrue(out.contains("fetch(\"/api/organizations\""))
        assertTrue(out.contains("__bridge.onResult(\"req-1\""))
        // 文字回應走 text(),不做 base64
        assertTrue(out.contains("r.text()"))
        assertFalse(out.contains("arrayBuffer"))
    }

    @Test
    fun `reads binary responses as base64`() {
        val out = script(OriginRequest(path = "/rpc", binaryResponse = true))
        assertTrue(out.contains("r.arrayBuffer()"))
        assertTrue(out.contains("__bytesToB64"))
    }

    @Test
    fun `carries a binary request body through base64, not text`() {
        val body = byteArrayOf(0, 0, 0, 0, 0, 0xFF.toByte(), 0x80.toByte())
        val out = script(OriginRequest(path = "/rpc", method = "POST", body = body))
        assertTrue(out.contains("__b64ToBytes(${FetchScript.jsString(Base64.encode(body))})"))
        assertTrue(out.contains("method:\"POST\""))
    }

    @Test
    fun `always reports a failure path so the caller cannot hang`() {
        val out = script(OriginRequest(path = "/x"))
        // .catch 與外層 try/catch 兩條路都要回報 status 0,否則 Kotlin 那端只能等到逾時
        assertEquals(2, out.split(", 0, '', String(e))").size - 1)
    }

    @Test
    fun `header values cannot break out of the object literal`() {
        val out = script(
            OriginRequest(
                path = "/x",
                headers = mapOf("X-Evil" to "\" , evil:1, x:\"")
            )
        )
        // 內容原樣保留是對的,重點是那兩個引號被跳脫了 —— 跳不出這個字面值,
        // 就不可能在 headers 物件裡多長出一個鍵
        assertTrue(out.contains("{\"X-Evil\":\"\\\" , evil:1, x:\\\"\"}"))
    }
}
