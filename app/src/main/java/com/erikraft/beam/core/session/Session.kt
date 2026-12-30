package com.erikraft.beam.core.session
import com.erikraft.beam.core.model.BeamMode
import com.erikraft.beam.core.model.TransportKind
import com.erikraft.beam.core.security.BeamCrypto
import com.erikraft.beam.core.security.hexToBytes
import com.erikraft.beam.core.security.toHex
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Payload de sessão trocado por NFC (HCE) ou QR Code. Contém apenas o token
 * temporário de uso único, o modo e o nome do aparelho — nenhum dado pessoal.
 */
data class SessionPayload(
    val mode: BeamMode, val tokenHex: String, val deviceName: String,
    val port: Int, val expiresAtMillis: Long,
    val transport: TransportKind = TransportKind.QR_BLUETOOTH
) {
    val pairingCode: String get() = tokenHex.take(8).uppercase().chunked(4).joinToString("-")
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean = now > expiresAtMillis
    fun encode(): String {
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        return "erikraft-beam://v1?mode=${mode.name}&token=$tokenHex&name=${e(deviceName)}&port=$port&exp=$expiresAtMillis&tr=${transport.name}"
    }
    companion object {
        const val DEFAULT_PORT = 47821
        const val TTL_MILLIS = 5 * 60 * 1000L
        fun create(mode: BeamMode, deviceName: String, port: Int = DEFAULT_PORT,
                   transport: TransportKind = TransportKind.QR_BLUETOOTH): SessionPayload =
            SessionPayload(mode, BeamCrypto.newToken().toHex(), deviceName.take(48), port,
                System.currentTimeMillis() + TTL_MILLIS, transport)
        fun decode(raw: String): SessionPayload? = runCatching {
            require(raw.startsWith("erikraft-beam://v1?"))
            val params = raw.substringAfter('?').split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
            val token = params.getValue("token"); token.hexToBytes()
            require(token.length == 64)
            SessionPayload(
                BeamMode.valueOf(params.getValue("mode")), token,
                params["name"]?.take(48) ?: "Aparelho Beam",
                params["port"]?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT,
                params["exp"]?.toLongOrNull() ?: 0L,
                runCatching { TransportKind.valueOf(params["tr"] ?: "") }.getOrDefault(TransportKind.QR_BLUETOOTH)
            )
        }.getOrNull()
    }
}
class SessionManager {
    @Volatile var current: SessionPayload? = null; private set
    fun start(mode: BeamMode, deviceName: String, transport: TransportKind): SessionPayload =
        SessionPayload.create(mode, deviceName, transport = transport).also { current = it }
    fun adopt(payload: SessionPayload) { current = payload }
    fun clear() { current = null }
    fun valid(): SessionPayload? = current?.takeUnless { it.isExpired() }
}
