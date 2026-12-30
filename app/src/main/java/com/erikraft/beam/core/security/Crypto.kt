package com.erikraft.beam.core.security
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Criptografia padrão (AES-256-GCM + HKDF-HMAC-SHA256). Nenhum algoritmo próprio. */
object BeamCrypto {
    private val random = SecureRandom()
    fun newToken(): ByteArray = ByteArray(32).also { random.nextBytes(it) }
    fun deriveKey(token: ByteArray): ByteArray {
        // HKDF-Extract+Expand (RFC 5869) com salt fixo de aplicação e info de versão.
        val salt = "ErikrafTBeam-v1".toByteArray(Charsets.UTF_8)
        val prk = hmac(salt, token)
        return hmac(prk, "beam-session-key".toByteArray(Charsets.UTF_8) + byteArrayOf(1))
    }
    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    fun proof(key: ByteArray, label: String): ByteArray = hmac(key, label.toByteArray(Charsets.UTF_8))
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
    fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return nonce + cipher.doFinal(plain)
    }
    fun decrypt(key: ByteArray, blob: ByteArray): ByteArray {
        require(blob.size > 12 + 16) { "quadro cifrado curto demais" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return cipher.doFinal(blob.copyOfRange(12, blob.size))
    }
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "hex inválido" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
