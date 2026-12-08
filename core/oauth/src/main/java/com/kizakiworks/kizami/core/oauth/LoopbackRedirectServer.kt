package com.kizakiworks.kizami.core.oauth

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** loopback redirect 的目的地(port + 路徑),從 redirect_uri 解析出來。 */
data class LoopbackEndpoint(val port: Int, val path: String)

/**
 * OAuth loopback redirect 用的一次性本機 HTTP server。
 *
 * Codex 的 redirect_uri 是 `http://127.0.0.1:1455/auth/callback`——跟桌機 CLI 一樣,
 * 我們真的在裝置上聽這個 port。瀏覽器(Custom Tabs)授權完成後導向它,
 * 就落在這裡;使用者不需要碰任何字串。
 *
 * **同時聽 IPv4 與 IPv6 loopback**(`127.0.0.1` 與 `::1`,同一個 port)。原因:
 * Android 上 `InetAddress.getLoopbackAddress()` 永遠回 `::1`,舊版只綁 IPv6,
 * 所以 redirect 寫死 `http://127.0.0.1:…` 的 Gemini / Grok 會被瀏覽器拒絕連線。
 * `localhost` 的 redirect(Claude)兩個家族都試,碰巧能用,掩蓋了這個問題。
 * JVM 上 `getLoopbackAddress()` 回的是 127.0.0.1,所以單元測試看不到這件事。
 *
 * 刻意只用 `java.net`(不碰 Android API),讓純 JVM 測試可以真的起一個 server 打它。
 *
 * 安全性:兩個 socket 都**只綁 loopback 位址**(明確寫死 127.0.0.1 / ::1,不用萬用位址
 * `0.0.0.0` / `::`),外部網路連不進來;只回應約定路徑、拿到一次 redirect 就關閉。
 * 授權碼本身沒有 PKCE verifier 也換不到 token。
 */
class LoopbackRedirectServer(
    private val port: Int,
    private val callbackPath: String,
    /** 成功頁用來把使用者彈回 app 的深連結(例如 `kizami://oauth/return`)。null = 純顯示。 */
    private val returnLink: String? = null
) : Closeable {

    @Volatile
    private var sockets: List<ServerSocket>? = null

    @Volatile
    private var boundPort: Int = 0

    /**
     * 唯一的結果出口:第一個有效 callback 的完整網址,或 null(被 [close]、或所有 accept 迴圈都停了)。
     * 兩條 accept 迴圈可能同時收到 callback,`complete` 只有第一次會生效,所以只會回傳一次。
     */
    private val result = CompletableFuture<String?>()
    private val acceptStarted = AtomicBoolean(false)
    private val liveAcceptLoops = AtomicInteger(0)

    /**
     * 綁定成功後才回傳實際 port(測試用 0 讓系統配)。
     *
     * - **IPv4 必須綁成功**,否則丟 IOException——上層靠這個顯示 `port_busy`。
     * - **IPv6 綁不上就只用 IPv4 繼續**,不丟例外。理由:IPv6 關閉的裝置上 `::1` 本來就不存在;
     *   固定 port 時 v6 那邊若被別的程式占了,也不該讓 Gemini / Grok 這些只用 127.0.0.1 的登入一起失敗。
     *   代價是 `localhost` 的 redirect 在那種情況下會連不上——但 Chrome 在 `::1` 失敗後仍會退到
     *   `127.0.0.1`,只有 v6 被占、v4 正常的組合才會受影響。
     * - port 為 0 時先綁 IPv4 拿到系統配的 port,再拿同一個 port 去綁 IPv6。
     */
    fun bind(): Int {
        val v4 = openLoopback(LOOPBACK_V4, port)
        boundPort = v4.localPort
        val v6 = try {
            openLoopback(LOOPBACK_V6, boundPort)
        } catch (_: IOException) {
            null
        }
        sockets = listOfNotNull(v4, v6)
        return boundPort
    }

    /**
     * 阻塞等待 redirect。**要在 IO dispatcher 上呼叫**,先呼叫 [bind]。
     *
     * 第一次呼叫時才開始接受連線(跟舊版一樣,不是 bind 完就開始收)。
     * 每條 socket 各跑一條 accept 執行緒,所有結果都收進 [result],這裡只是等它。
     *
     * @return 完整的 redirect 網址(交給 `OAuthFlow.extractCode`),
     *   或 null 表示 server 被 [close] 收掉了(使用者取消)。
     */
    fun awaitRedirect(): String? {
        val servers = sockets ?: error("bind() first")
        if (acceptStarted.compareAndSet(false, true) && !result.isDone) {
            liveAcceptLoops.set(servers.size)
            servers.forEach { server ->
                thread(isDaemon = true, name = "kizami-loopback-accept") { acceptLoop(server) }
            }
        }
        return try {
            result.get()
        } catch (_: InterruptedException) {
            // 等待的協程被取消(執行緒被中斷):收掉 server,並把中斷旗標還給呼叫端
            close()
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun acceptLoop(server: ServerSocket) {
        try {
            while (!result.isDone) {
                val client = server.accept()
                val target = serve(client) ?: continue
                result.complete("http://localhost:$boundPort$target")
                close()
                return
            }
        } catch (_: IOException) {
            // close() 會讓 accept 丟 IOException——這是正常的取消路徑。
            // 其他 accept 失敗(極少見)也走到這裡:這條 socket 就此停止;
            // 兩條都停了才把結果收成 null,免得使用者面對一個永遠轉圈的畫面。
        } finally {
            if (liveAcceptLoops.decrementAndGet() == 0) result.complete(null)
        }
    }

    /**
     * 處理一個連線。對方中途斷線或逾時只影響這一條連線,server 照常接下一條,
     * 所以這裡吃掉 IOException 是刻意的,不是漏接。
     */
    private fun serve(client: Socket): String? = try {
        client.use { socket ->
            // 瀏覽器有時會先開一條不送任何資料的連線。沒有逾時的話,這一條就會卡住整條 accept 迴圈
            socket.soTimeout = READ_TIMEOUT_MS
            readCallbackTarget(socket)
        }
    } catch (_: IOException) {
        null
    }

    /** 讀一個連線的請求;是約定路徑就回 200 並交回 target,否則回 404 給 null。 */
    private fun readCallbackTarget(client: Socket): String? {
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return null
        // 把 header 讀完再回應,免得瀏覽器那端收到 connection reset
        var header = reader.readLine()
        while (!header.isNullOrEmpty()) {
            header = reader.readLine()
        }
        val target = requestLine.split(" ").getOrNull(1) ?: return null
        val isCallback = target.substringBefore('?') == callbackPath
        respond(client.getOutputStream(), isCallback)
        return target.takeIf { isCallback }
    }

    private fun respond(out: java.io.OutputStream, ok: Boolean) {
        val body = (if (ok) successHtml() else NOT_FOUND_HTML).toByteArray(Charsets.UTF_8)
        val status = if (ok) "200 OK" else "404 Not Found"
        runCatching {
            out.write(
                (
                    "HTTP/1.1 $status\r\n" +
                        "Content-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(Charsets.ISO_8859_1)
            )
            out.write(body)
            out.flush()
        }
    }

    override fun close() {
        // 先把結果定成 null:若已經有 callback 拿到網址,complete 是無效的,不會被蓋掉
        result.complete(null)
        sockets?.forEach { runCatching { it.close() } }
    }

    /**
     * 使用者在瀏覽器裡看到的最後一頁。深色是配 app 的 Obsidian 主題。
     *
     * 有 [returnLink] 時做**自動彈回 app**:JS 直接導向深連結(這個導航屬於
     * 使用者按「授權」啟動的手勢鏈,Chrome 會放行);萬一被擋,頁面上有
     * 同一個連結的按鈕當退路,點一下也回得去。
     */
    private fun successHtml(): String {
        val bounce = returnLink?.let {
            """<script>location.replace("$it");</script>""" +
                """<div style="margin-top:20px"><a href="$it" style="display:inline-block;""" +
                """padding:12px 28px;border-radius:24px;background:#2a2f36;color:#e8eaed;""" +
                """text-decoration:none;font-size:15px">Back to Kizami / 回到 Kizami</a></div>"""
        }.orEmpty()
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>Kizami</title></head>
            <body style="margin:0;display:flex;align-items:center;justify-content:center;
            min-height:100vh;background:#0d0f12;color:#e8eaed;
            font-family:system-ui,sans-serif;text-align:center">
            <div><div style="font-size:40px;margin-bottom:12px">&#10003;</div>
            <div style="font-size:17px">Signed in / 登入完成</div>
            <div style="font-size:13px;color:#9aa0a6;margin-top:8px">
            Returning to Kizami&hellip;<br>正在回到 Kizami&hellip;</div>$bounce
            </div></body></html>
        """.trimIndent()
    }

    companion object {
        /**
         * 判斷這個 redirect_uri 是不是 loopback 形態。是的話回 port + 路徑,
         * 不是(例如 Claude 託管的 callback 頁)就回 null。純字串解析,JVM 可測。
         */
        fun parseEndpoint(redirectUri: String): LoopbackEndpoint? {
            val afterScheme = redirectUri.substringAfter("http://", "")
            if (afterScheme.isEmpty()) return null
            val authority = afterScheme.substringBefore('/')
            val host = authority.substringBefore(':')
            if (host != "localhost" && host != "127.0.0.1") return null
            val port = authority.substringAfter(':', "").toIntOrNull() ?: DEFAULT_HTTP_PORT
            val path = "/" + afterScheme.substringAfter('/', "")
            return LoopbackEndpoint(port, path.substringBefore('?'))
        }

        /** 明確寫死的 loopback 位址。不用 `InetAddress.getLoopbackAddress()`——Android 上它只回 `::1`。 */
        private val LOOPBACK_V4: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val LOOPBACK_V6: InetAddress = InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })

        private const val READ_TIMEOUT_MS = 10_000
        private const val DEFAULT_HTTP_PORT = 80

        private const val NOT_FOUND_HTML = "<!doctype html><html><body>Not found</body></html>"

        /**
         * 綁一個 loopback socket。失敗時把自己開的 socket 關掉再往上拋,不留下沒綁上的 fd。
         * `SO_REUSEADDR` 讓上一輪登入留下的 TIME_WAIT 不擋住重新登入。
         */
        private fun openLoopback(address: InetAddress, port: Int): ServerSocket {
            val server = ServerSocket()
            try {
                server.reuseAddress = true
                server.bind(InetSocketAddress(address, port))
                return server
            } catch (e: IOException) {
                try {
                    server.close()
                } catch (closeError: IOException) {
                    e.addSuppressed(closeError)
                }
                throw e
            }
        }
    }
}
