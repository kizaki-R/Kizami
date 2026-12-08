package com.kizakiworks.kizami.core.webfetch

import com.kizakiworks.kizami.connector.api.OriginRequest

/**
 * 組出「在網頁裡跑一次 `fetch()`,把結果交回 Kotlin」的那段 JS。
 *
 * 抽成純字串函式的理由:這段是整條 usage bridge 最容易寫錯、也最難在裝置上除錯的
 * 一塊(引號、跳脫、二進位編碼),抽出來就能用純 JVM 測試把它釘住。
 *
 * 設計上的幾個要點:
 * - `credentials: 'include'` — 讓瀏覽器自己帶該來源的 cookie。我們從頭到尾不碰
 *   cookie 字串,也因此不會漏帶 `HttpOnly` 的那些(那才是真正的 session)。
 * - 二進位回應走 **base64**:`@JavascriptInterface` 只能傳字串,gRPC-Web 的位元組
 *   直接塞進字串會被 UTF-8 轉換弄壞。
 * - 整段包在 `try/catch`,連 `fetch` 本身丟例外(離線、被 CSP 擋)都會回報成
 *   status 0,而不是讓 Kotlin 那端無限等待。
 * - 用 IIFE 包起來,不在頁面的全域留下任何東西。
 */
internal object FetchScript {

    fun build(requestId: String, request: OriginRequest, bridgeName: String): String {
        val init = buildString {
            append("{method:")
            append(jsString(request.method))
            append(",credentials:'include',headers:")
            append(headersLiteral(request.headers))
            if (request.body != null) {
                // 位元組先在 Kotlin 這端轉 base64,JS 再還原成 Uint8Array——
                // 中間完全不經過字元編碼,gRPC-Web 的位元組才不會被改掉
                append(",body:__b64ToBytes(")
                append(jsString(Base64.encode(request.body!!)))
                append(")")
            }
            append("}")
        }

        val readBody = if (request.binaryResponse) {
            "r.arrayBuffer().then(function(b){return __bytesToB64(new Uint8Array(b));})"
        } else {
            "r.text()"
        }

        return """
            (function(){
              function __b64ToBytes(s){
                var raw = atob(s), out = new Uint8Array(raw.length);
                for (var i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
                return out;
              }
              function __bytesToB64(bytes){
                var s = '';
                for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
                return btoa(s);
              }
              try {
                fetch(${jsString(request.path)}, $init)
                  .then(function(r){
                    return $readBody.then(function(body){
                      $bridgeName.onResult(${jsString(requestId)}, r.status, body, '');
                    });
                  })
                  .catch(function(e){
                    $bridgeName.onResult(${jsString(requestId)}, 0, '', String(e));
                  });
              } catch (e) {
                $bridgeName.onResult(${jsString(requestId)}, 0, '', String(e));
              }
            })();
        """.trimIndent()
    }

    private fun headersLiteral(headers: Map<String, String>): String =
        headers.entries.joinToString(prefix = "{", postfix = "}") { (k, v) ->
            "${jsString(k)}:${jsString(v)}"
        }

    /**
     * 把任意字串包成安全的 JS 字面值。
     *
     * 逐字元跳脫而不是只換引號:`</script>`、U+2028/2029(JS 裡是換行符)、
     * 控制字元都會讓注入的腳本語法爆掉——而這些字元真的會出現在 header 值裡。
     */
    internal fun jsString(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c == '<' -> append("\\u003c") // 擋掉 </script>
                c == '>' -> append("\\u003e")
                c == '&' -> append("\\u0026")
                c.code < 0x20 || c.code == 0x2028 || c.code == 0x2029 || c.code > 0x7E ->
                    append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}

/**
 * base64(RFC 4648)。
 *
 * 不用 `android.util.Base64` 是為了讓這個檔在純 JVM 測試裡跑得起來——
 * 這段的正確性(位元組不被改動)正是 gRPC-Web 能不能解開的前提。
 */
internal object Base64 {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val SIX_BITS = 0x3F
    private const val BYTE_MASK = 0xFF

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < bytes.size) {
            val n = ((bytes[i].toInt() and BYTE_MASK) shl 16) or
                ((bytes[i + 1].toInt() and BYTE_MASK) shl 8) or
                (bytes[i + 2].toInt() and BYTE_MASK)
            out.append(ALPHABET[(n ushr 18) and SIX_BITS])
            out.append(ALPHABET[(n ushr 12) and SIX_BITS])
            out.append(ALPHABET[(n ushr 6) and SIX_BITS])
            out.append(ALPHABET[n and SIX_BITS])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val n = (bytes[i].toInt() and BYTE_MASK) shl 16
                out.append(ALPHABET[(n ushr 18) and SIX_BITS])
                out.append(ALPHABET[(n ushr 12) and SIX_BITS])
                out.append("==")
            }

            2 -> {
                val n = ((bytes[i].toInt() and BYTE_MASK) shl 16) or
                    ((bytes[i + 1].toInt() and BYTE_MASK) shl 8)
                out.append(ALPHABET[(n ushr 18) and SIX_BITS])
                out.append(ALPHABET[(n ushr 12) and SIX_BITS])
                out.append(ALPHABET[(n ushr 6) and SIX_BITS])
                out.append('=')
            }
        }
        return out.toString()
    }

    /** 壞掉的輸入回空陣列,不丟例外——呼叫端會因為解不出欄位而回報 EndpointChanged。 */
    fun decode(text: String): ByteArray {
        val clean = text.filter { it != '\n' && it != '\r' && it != '=' && it != ' ' }
        val out = ByteArray(clean.length * 3 / 4)
        var buffer = 0
        var bits = 0
        var index = 0
        clean.forEach { c ->
            val value = ALPHABET.indexOf(c)
            if (value < 0) return ByteArray(0)
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[index++] = ((buffer ushr bits) and BYTE_MASK).toByte()
            }
        }
        return if (index == out.size) out else out.copyOf(index)
    }
}
