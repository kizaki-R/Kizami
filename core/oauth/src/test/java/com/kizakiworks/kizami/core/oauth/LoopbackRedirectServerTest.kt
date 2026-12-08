package com.kizakiworks.kizami.core.oauth

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 這裡不是 mock:真的綁一個 loopback port、真的用 socket 打 HTTP 請求。
 * server 本體只用 `java.net`,所以純 JVM 測試就能涵蓋到跟裝置上一樣的路徑。
 *
 * 注意:JVM 上 `InetAddress.getLoopbackAddress()` 是 127.0.0.1,Android 上是 ::1。
 * 所以這裡的測試明確同時打 IPv4 與 IPv6,不依賴 getLoopbackAddress()。
 */
class LoopbackRedirectServerTest {

    @Test
    fun `hands back the redirect url and ignores noise requests`() {
        val server = LoopbackRedirectServer(port = 0, callbackPath = "/auth/callback")
        val port = server.bind()

        val received = AtomicReference<String?>()
        val listener = Thread { received.set(server.awaitRedirect()) }.apply { start() }

        // 瀏覽器常會順手要 favicon——server 要回 404 然後繼續等,不能拿它當結果
        val noise = request(port, "/favicon.ico")
        assertTrue(noise.startsWith("HTTP/1.1 404"))

        val callback = request(port, "/auth/callback?code=abc123&state=xyz")
        assertTrue(callback.startsWith("HTTP/1.1 200"))

        listener.join(5_000)
        assertEquals("http://localhost:$port/auth/callback?code=abc123&state=xyz", received.get())
    }

    @Test
    fun `close unblocks the listener with null`() {
        val server = LoopbackRedirectServer(port = 0, callbackPath = "/auth/callback")
        server.bind()

        val received = AtomicReference<String?>("sentinel")
        val listener = Thread { received.set(server.awaitRedirect()) }.apply { start() }

        server.close()
        listener.join(5_000)
        assertNull(received.get())
    }

    @Test
    fun `success page carries the app return link when provided`() {
        val server = LoopbackRedirectServer(
            port = 0,
            callbackPath = "/cb",
            returnLink = "kizami://oauth/return"
        )
        val port = server.bind()
        val listener = Thread { server.awaitRedirect() }.apply { start() }

        val response = request(port, "/cb?code=x&state=y")
        listener.join(5_000)

        // JS 自動導向與退路按鈕都指向同一個深連結
        assertTrue(response.contains("""location.replace("kizami://oauth/return")"""))
        assertTrue(response.contains("""href="kizami://oauth/return""""))
    }

    @Test
    fun `parses loopback redirect uris and rejects hosted ones`() {
        assertEquals(
            LoopbackEndpoint(1455, "/auth/callback"),
            LoopbackRedirectServer.parseEndpoint("http://localhost:1455/auth/callback")
        )
        assertEquals(
            LoopbackEndpoint(56121, "/callback"),
            LoopbackRedirectServer.parseEndpoint("http://127.0.0.1:56121/callback")
        )
        // 沒寫 port 就是 80
        assertEquals(
            LoopbackEndpoint(80, "/cb"),
            LoopbackRedirectServer.parseEndpoint("http://localhost/cb")
        )
        // Claude 託管的 callback 頁不是 loopback
        assertNull(LoopbackRedirectServer.parseEndpoint("https://platform.claude.com/oauth/code/callback"))
        assertNull(LoopbackRedirectServer.parseEndpoint("http://evil.example.com/callback"))
    }

    @Test
    fun `ipv4 literal redirect reaches the callback with the query intact`() {
        // Gemini / Grok 的 redirect 寫死 127.0.0.1——Android 上舊版只聽 ::1,這條會被拒
        LoopbackRedirectServer(port = 0, callbackPath = "/oauth-callback").use { server ->
            val port = server.bind()
            val await = awaitInBackground(server)

            val response = request(IPV4_LOOPBACK, port, "/oauth-callback?code=abc&state=xyz")

            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertEquals("http://localhost:$port/oauth-callback?code=abc&state=xyz", await())
        }
    }

    @Test
    fun `ipv6 loopback redirect reaches the callback too`() {
        assumeTrue("this machine has no IPv6 loopback", ipv6LoopbackAvailable())
        LoopbackRedirectServer(port = 0, callbackPath = "/oauth-callback").use { server ->
            val port = server.bind()
            val await = awaitInBackground(server)

            val response = request(IPV6_LOOPBACK, port, "/oauth-callback?code=v6&state=s")

            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertEquals("http://localhost:$port/oauth-callback?code=v6&state=s", await())
        }
    }

    @Test
    fun `non-callback paths get 404 and the wait keeps going`() {
        LoopbackRedirectServer(port = 0, callbackPath = "/cb").use { server ->
            val port = server.bind()
            val await = awaitInBackground(server)

            assertTrue(request(IPV4_LOOPBACK, port, "/favicon.ico").startsWith("HTTP/1.1 404"))
            assertTrue(request(IPV4_LOOPBACK, port, "/cb-other?x=1").startsWith("HTTP/1.1 404"))
            assertTrue(request(IPV4_LOOPBACK, port, "/cb?code=c&state=s").startsWith("HTTP/1.1 200"))

            assertEquals("http://localhost:$port/cb?code=c&state=s", await())
        }
    }

    @Test
    fun `close before awaiting returns null without blocking`() {
        val server = LoopbackRedirectServer(port = 0, callbackPath = "/cb")
        server.bind()
        server.close()

        val await = awaitInBackground(server)
        assertNull(await())
    }

    @Test
    fun `binding a fixed port that is already taken fails with IOException`() {
        LoopbackRedirectServer(port = 0, callbackPath = "/cb").use { first ->
            val taken = first.bind()

            // 第二個 server 綁同一個 port 必須失敗,上層才會顯示 port_busy
            assertThrows(IOException::class.java) {
                LoopbackRedirectServer(port = taken, callbackPath = "/cb").bind()
            }
        }
    }

    @Test
    fun `success page names the app Kizami`() {
        LoopbackRedirectServer(port = 0, callbackPath = "/cb").use { server ->
            val port = server.bind()
            val await = awaitInBackground(server)

            val response = request(IPV4_LOOPBACK, port, "/cb?code=x&state=y")
            await()

            assertTrue(response.contains("<title>Kizami</title>"))
            assertFalse(response.contains("Gauge"))
        }
    }

    /**
     * 在背景執行緒跑 [LoopbackRedirectServer.awaitRedirect],回傳一個取結果的函式。
     * 取結果時 join 有上限,超時會直接斷言失敗,免得測試卡死。
     */
    private fun awaitInBackground(server: LoopbackRedirectServer): () -> String? {
        val received = AtomicReference<String?>("sentinel")
        val listener = Thread { received.set(server.awaitRedirect()) }.apply { start() }
        return {
            listener.join(5_000)
            assertFalse("awaitRedirect did not return", listener.isAlive)
            received.get()
        }
    }

    private fun ipv6LoopbackAvailable(): Boolean = try {
        ServerSocket().use { it.bind(InetSocketAddress(IPV6_LOOPBACK, 0)) }
        true
    } catch (_: IOException) {
        false
    }

    private fun request(port: Int, path: String): String = request(IPV4_LOOPBACK, port, path)

    private fun request(host: InetAddress, port: Int, path: String): String =
        Socket(host, port).use { socket ->
            socket.getOutputStream().apply {
                write("GET $path HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }

    private companion object {
        val IPV4_LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val IPV6_LOOPBACK: InetAddress = InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })
    }
}
