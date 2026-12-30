package com.erikraft.beam.core.protocol
import com.erikraft.beam.core.security.BeamCrypto
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/**
 * Protocolo ErikrafT Beam v1 sobre qualquer stream (RFCOMM ou socket TCP).
 * Quadros: [4 bytes tamanho][nonce 12B + AES-256-GCM]. Texto de controle em
 * linhas "chave=base64" — simples, tipado e validado, sem depender de JSON.
 */
object FrameType {
    const val HELLO: Byte = 1; const val MANIFEST: Byte = 2; const val ACCEPT: Byte = 3
    const val REJECT: Byte = 4; const val FILE_START: Byte = 5; const val DATA: Byte = 6
    const val FILE_END: Byte = 7; const val DONE: Byte = 8; const val ERROR: Byte = 9
}
class BeamChannel(input: InputStream, output: OutputStream, private val key: ByteArray) {
    private val din = DataInputStream(input); private val dout = DataOutputStream(output)
    @Synchronized fun send(type: Byte, payload: ByteArray = ByteArray(0)) {
        val blob = BeamCrypto.encrypt(key, byteArrayOf(type) + payload)
        dout.writeInt(blob.size); dout.write(blob); dout.flush()
    }
    fun receive(): Pair<Byte, ByteArray> {
        val len = din.readInt()
        require(len in 29..MAX_FRAME) { "tamanho de quadro inválido: $len" }
        val blob = ByteArray(len); din.readFully(blob)
        val plain = BeamCrypto.decrypt(key, blob)
        return plain[0] to plain.copyOfRange(1, plain.size)
    }
    companion object { const val MAX_FRAME = 1024 * 1024 }
}
object ControlCodec {
    fun encode(fields: Map<String, String>): ByteArray = fields.entries.joinToString("\n") {
        "${it.key}=${Base64.getEncoder().encodeToString(it.value.toByteArray(Charsets.UTF_8))}"
    }.toByteArray(Charsets.UTF_8)
    fun decode(bytes: ByteArray): Map<String, String> =
        bytes.toString(Charsets.UTF_8).lines().filter { it.contains('=') }.associate {
            it.substringBefore('=') to String(Base64.getDecoder().decode(it.substringAfter('=')), Charsets.UTF_8)
        }
}
