package com.erikraft.beam.core.storage
import com.erikraft.beam.core.model.BeamFile
import com.erikraft.beam.core.model.TransferProgress
import com.erikraft.beam.core.protocol.BeamChannel
import com.erikraft.beam.core.protocol.ControlCodec
import com.erikraft.beam.core.protocol.FrameType
import com.erikraft.beam.core.security.BeamCrypto
import com.erikraft.beam.core.security.hexToBytes
import com.erikraft.beam.core.security.toHex
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

class TransferRejected(message: String) : Exception(message)
data class SendItem(val file: BeamFile, val openStream: () -> InputStream)
data class ReceivedFile(val file: BeamFile, val partial: File)

/**
 * Motor de transferência: streams em blocos de 64 KiB, progresso, velocidade,
 * SHA-256 de ponta a ponta, confirmação explícita e retomada por offset
 * (o receptor informa quantos bytes íntegros já tem de cada arquivo).
 */
class TransferEngine(private val tokenHex: String) {
    @Volatile var cancelled = false; private set
    fun cancel() { cancelled = true }
    private val key get() = BeamCrypto.deriveKey(tokenHex.hexToBytes())

    fun send(input: InputStream, output: OutputStream, senderName: String,
             items: List<SendItem>, onProgress: (TransferProgress) -> Unit) {
        require(items.isNotEmpty()) { "nenhum arquivo selecionado" }
        val ch = BeamChannel(input, output, key)
        ch.send(FrameType.HELLO, ControlCodec.encode(mapOf(
            "name" to senderName.take(48),
            "proof" to BeamCrypto.proof(key, "beam-hello-v1").toHex())))
        val manifest = items.mapIndexed { i, it ->
            "f$i" to listOf(it.file.name, it.file.size.toString(), it.file.mimeType, it.file.sha256)
                .joinToString("\u0001")
        }.toMap() + ("count" to items.size.toString())
        ch.send(FrameType.MANIFEST, ControlCodec.encode(manifest))
        val (type, payload) = ch.receive()
        if (type == FrameType.REJECT) throw TransferRejected(
            ControlCodec.decode(payload)["reason"] ?: "O destinatário recusou a transferência.")
        require(type == FrameType.ACCEPT) { "resposta inesperada do destinatário" }
        val offsets = ControlCodec.decode(payload)
        val total = items.sumOf { it.file.size }; var done = 0L
        val started = System.nanoTime()
        items.forEachIndexed { index, item ->
            val offset = (offsets["o$index"]?.toLongOrNull() ?: 0L).coerceIn(0, item.file.size)
            done += offset
            ch.send(FrameType.FILE_START, ControlCodec.encode(mapOf(
                "index" to index.toString(), "offset" to offset.toString())))
            item.openStream().use { stream ->
                skipFully(stream, offset)
                val buffer = ByteArray(64 * 1024); var remaining = item.file.size - offset
                while (remaining > 0) {
                    if (cancelled) throw TransferRejected("Transferência cancelada.")
                    val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw IllegalStateException("arquivo terminou antes do tamanho anunciado")
                    ch.send(FrameType.DATA, buffer.copyOf(read)); remaining -= read; done += read
                    val elapsed = (System.nanoTime() - started) / 1e9
                    onProgress(TransferProgress(item.file.name, index, items.size, done, total,
                        if (elapsed > 0.2) (done / elapsed).toLong() else 0, "Enviando"))
                }
            }
            ch.send(FrameType.FILE_END, ControlCodec.encode(mapOf("index" to index.toString())))
        }
        ch.send(FrameType.DONE)
        val (doneType, donePayload) = ch.receive()
        require(doneType == FrameType.DONE) {
            ControlCodec.decode(donePayload)["reason"] ?: "o destinatário não confirmou a integridade"
        }
        onProgress(TransferProgress(items.last().file.name, items.size - 1, items.size, total, total, 0, "Concluído"))
    }

    fun receive(input: InputStream, output: OutputStream, partialDir: File,
                confirm: (senderName: String, files: List<BeamFile>) -> Boolean,
                onProgress: (TransferProgress) -> Unit): List<ReceivedFile> {
        partialDir.mkdirs()
        val ch = BeamChannel(input, output, key)
        val (helloType, helloPayload) = ch.receive()
        require(helloType == FrameType.HELLO) { "handshake inválido" }
        val hello = ControlCodec.decode(helloPayload)
        val expected = BeamCrypto.proof(key, "beam-hello-v1")
        val given = runCatching { (hello["proof"] ?: "").hexToBytes() }.getOrDefault(ByteArray(0))
        require(BeamCrypto.constantTimeEquals(expected, given)) { "token de sessão inválido ou expirado" }
        val senderName = (hello["name"] ?: "Aparelho Beam").take(48)
        val (manType, manPayload) = ch.receive()
        require(manType == FrameType.MANIFEST) { "manifesto inválido" }
        val man = ControlCodec.decode(manPayload)
        val count = man["count"]?.toIntOrNull()?.takeIf { it in 1..512 }
            ?: throw IllegalArgumentException("quantidade de arquivos inválida")
        val files = (0 until count).map { i ->
            val parts = (man["f$i"] ?: throw IllegalArgumentException("manifesto incompleto")).split("\u0001")
            require(parts.size == 4)
            val size = parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("tamanho inválido")
            require(parts[3].length == 64)
            BeamFile(sanitizeFileName(parts[0]), size, parts[2].take(128), parts[3].lowercase())
        }
        if (!confirm(senderName, files)) {
            ch.send(FrameType.REJECT, ControlCodec.encode(mapOf("reason" to "Transferência recusada pelo destinatário.")))
            throw TransferRejected("Você recusou a transferência.")
        }
        fun partialFor(f: BeamFile) = File(partialDir, f.sha256 + ".part")
        val offsets = files.mapIndexed { i, f ->
            val p = partialFor(f); val off = if (p.exists() && p.length() < f.size) p.length() else 0L
            if (off == 0L && p.exists()) p.delete()
            "o$i" to off.toString()
        }.toMap()
        ch.send(FrameType.ACCEPT, ControlCodec.encode(offsets))
        val total = files.sumOf { it.size }; var done = offsets.values.sumOf { it.toLong() }
        val started = System.nanoTime(); val received = mutableListOf<ReceivedFile>()
        repeat(count) {
            val (startType, startPayload) = ch.receive()
            require(startType == FrameType.FILE_START) { "início de arquivo inválido" }
            val start = ControlCodec.decode(startPayload)
            val index = start["index"]?.toIntOrNull()?.takeIf { it in files.indices }
                ?: throw IllegalArgumentException("índice inválido")
            val file = files[index]; val partial = partialFor(file)
            val offset = (start["offset"]?.toLongOrNull() ?: 0L).coerceIn(0, file.size)
            require(partial.length() == offset || offset == 0L) { "offset de retomada inconsistente" }
            var remaining = file.size - offset
            java.io.FileOutputStream(partial, offset > 0).use { out ->
                while (remaining > 0) {
                    if (cancelled) throw TransferRejected("Transferência cancelada.")
                    val (t, data) = ch.receive()
                    require(t == FrameType.DATA) { "quadro de dados inválido" }
                    require(data.size.toLong() <= remaining) { "dados além do tamanho anunciado" }
                    out.write(data); remaining -= data.size; done += data.size
                    val elapsed = (System.nanoTime() - started) / 1e9
                    onProgress(TransferProgress(file.name, index, count, done, total,
                        if (elapsed > 0.2) (done / elapsed).toLong() else 0, "Recebendo"))
                }
            }
            val (endType, _) = ch.receive(); require(endType == FrameType.FILE_END) { "fim de arquivo inválido" }
            val actual = sha256OfFile(partial)
            if (actual != file.sha256) {
                partial.delete()
                ch.send(FrameType.ERROR, ControlCodec.encode(mapOf("reason" to "SHA-256 não confere em ${file.name}")))
                throw IllegalStateException("SHA-256 não confere em ${file.name}; arquivo descartado.")
            }
            received += ReceivedFile(file, partial)
        }
        val (doneType, _) = ch.receive(); require(doneType == FrameType.DONE) { "encerramento inválido" }
        ch.send(FrameType.DONE)
        return received
    }
    companion object {
        fun sanitizeFileName(name: String): String =
            name.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_").trim()
                .ifBlank { "arquivo" }.take(180)
        fun sha256OfFile(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) {
                val r = s.read(b); if (r < 0) break; digest.update(b, 0, r) } }
            return digest.digest().toHex()
        }
        fun sha256OfStream(stream: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val b = ByteArray(64 * 1024); while (true) {
                val r = stream.read(b); if (r < 0) break; digest.update(b, 0, r) }
            return digest.digest().toHex()
        }
        private fun skipFully(stream: InputStream, bytes: Long) {
            var left = bytes
            while (left > 0) { val skipped = stream.skip(left)
                if (skipped <= 0) { if (stream.read() < 0) break; left-- } else left -= skipped }
        }
    }
}
