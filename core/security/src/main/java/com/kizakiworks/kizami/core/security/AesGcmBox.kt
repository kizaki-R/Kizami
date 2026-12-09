package com.kizakiworks.kizami.core.security

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM 的封裝格式:Base64(IV ‖ 密文與 tag)。
 *
 * `slot` 當作 AAD:把 A 家的密文搬到 B 家的欄位會解不開。
 * 金鑰由呼叫端給,JVM 測試才不必依賴 Android Keystore。
 */
internal object AesGcmBox {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun seal(key: SecretKey, slot: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // IV 讓 cipher 自己產:Keystore 金鑰預設拒絕呼叫端指定 IV,也避免重複使用
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(slot.toByteArray())
        val sealed = cipher.doFinal(plain.toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + sealed)
    }

    /** 解不開(被改過、金鑰換了、格式不對)回 null,使用者重新登入就好。 */
    fun open(key: SecretKey, slot: String, sealed: String): String? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(slot.toByteArray())
        String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        // 不是 Base64,或短到連 IV 都放不下
        null
    }
}
