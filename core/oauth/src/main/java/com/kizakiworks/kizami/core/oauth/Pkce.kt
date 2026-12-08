package com.kizakiworks.kizami.core.oauth

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PKCE(RFC 7636)。
 *
 * 為什麼公開 client 不需要 secret 也安全:授權碼只能被「持有原始 verifier 的人」換成 token,
 * 而 verifier 從頭到尾沒有離開這台裝置。就算有人攔截到 redirect 裡的 code 也換不到東西。
 */
data class PkcePair(val verifier: String, val challenge: String)

object Pkce {

    private const val VERIFIER_BYTES = 64
    private const val FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

    fun generate(random: SecureRandom = SecureRandom()): PkcePair {
        val bytes = ByteArray(VERIFIER_BYTES).also(random::nextBytes)
        val verifier = Base64.encodeToString(bytes, FLAGS)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return PkcePair(verifier = verifier, challenge = Base64.encodeToString(digest, FLAGS))
    }

    /** CSRF 防護:授權回來的 state 必須跟送出去的一致,否則丟掉。 */
    fun state(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24).also(random::nextBytes)
        return Base64.encodeToString(bytes, FLAGS)
    }
}
