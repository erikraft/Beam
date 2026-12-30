package com.erikraft.beam
import com.erikraft.beam.core.model.BeamFile
import com.erikraft.beam.core.model.BeamMode
import com.erikraft.beam.core.model.TransportKind
import com.erikraft.beam.core.security.BeamCrypto
import com.erikraft.beam.core.security.toHex
import com.erikraft.beam.core.session.SessionPayload
import com.erikraft.beam.core.storage.SendItem
import com.erikraft.beam.core.storage.TransferEngine
import com.erikraft.beam.core.storage.TransferRejected
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class BeamProtocolTest {
    @Test fun sessionRoundTripAndExpiry() {
        val s = SessionPayload.create(BeamMode.S_BEAM, "Galaxy S4", transport = TransportKind.NFC_WIFI_DIRECT)
        val decoded = SessionPayload.decode(s.encode())!!
        assertEquals(s.tokenHex, decoded.tokenHex); assertEquals("Galaxy S4", decoded.deviceName)
        assertEquals(TransportKind.NFC_WIFI_DIRECT, decoded.transport)
        assertFalse(s.isExpired()); assertTrue(s.copy(expiresAtMillis = 1).isExpired())
        assertNull(SessionPayload.decode("https://example.com"))
        assertNull(SessionPayload.decode("erikraft-beam://v1?mode=X&token=zz"))
    }
    @Test fun cryptoRoundTripAndTamperDetection() {
        val key = BeamCrypto.deriveKey(BeamCrypto.newToken())
        val blob = BeamCrypto.encrypt(key, "beam".toByteArray())
        assertEquals("beam", BeamCrypto.decrypt(key, blob).toString(Charsets.UTF_8))
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { BeamCrypto.decrypt(key, blob) }
    }
    @Test fun sanitizeFileName() {
        assertEquals("foto.jpg", TransferEngine.sanitizeFileName("../../foto.jpg"))
        assertEquals("arquivo", TransferEngine.sanitizeFileName("///"))
    }
    private fun loopback(token: String, items: List<SendItem>, accept: Boolean,
                         partialDir: File): Pair<Result<Unit>, Result<List<com.erikraft.beam.core.storage.ReceivedFile>>> {
        val aOut = PipedOutputStream(); val aIn = PipedInputStream(aOut, 256 * 1024)
        val bOut = PipedOutputStream(); val bIn = PipedInputStream(bOut, 256 * 1024)
        var sendResult: Result<Unit>? = null
        val thread = Thread {
            sendResult = runCatching {
                TransferEngine(token).send(bIn, aOut, "Remetente", items) {} }
        }
        thread.start()
        val receiveResult = runCatching {
            TransferEngine(token).receive(aIn, bOut, partialDir, { _, _ -> accept }) {} }
        thread.join(10_000)
        return (sendResult ?: Result.failure(IllegalStateException("timeout"))) to receiveResult
    }
    @Test fun transferSmallAndLargeFilesWithSha() {
        val dir = Files.createTempDirectory("beam-test").toFile()
        val small = File(dir, "nota.txt").apply { writeText("Toque para compartilhar") }
        val large = File(dir, "video.mp4").apply {
            outputStream().use { out -> val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
                repeat(40) { out.write(chunk) } } } // ~2.5 MB
        val items = listOf(small, large).map { f -> SendItem(
            BeamFile(f.name, f.length(), "application/octet-stream", TransferEngine.sha256OfFile(f))
        ) { f.inputStream() } }
        val token = BeamCrypto.newToken().toHex()
        val (send, receive) = loopback(token, items, true, File(dir, "partials"))
        assertTrue(send.exceptionOrNull()?.message, send.isSuccess)
        val received = receive.getOrThrow()
        assertEquals(2, received.size)
        assertEquals("Toque para compartilhar", received[0].partial.readText())
        assertEquals(TransferEngine.sha256OfFile(large), TransferEngine.sha256OfFile(received[1].partial))
    }
    @Test fun transferRejectedByReceiver() {
        val dir = Files.createTempDirectory("beam-test").toFile()
        val f = File(dir, "a.bin").apply { writeBytes(ByteArray(1000) { 7 }) }
        val items = listOf(SendItem(BeamFile("a.bin", f.length(), "application/octet-stream",
            TransferEngine.sha256OfFile(f))) { f.inputStream() })
        val (send, receive) = loopback(BeamCrypto.newToken().toHex(), items, false, File(dir, "p"))
        assertTrue(receive.exceptionOrNull() is TransferRejected)
        assertTrue(send.exceptionOrNull() is TransferRejected)
    }
    @Test fun wrongTokenFailsHandshake() {
        val dir = Files.createTempDirectory("beam-test").toFile()
        val f = File(dir, "a.bin").apply { writeBytes(ByteArray(10)) }
        val items = listOf(SendItem(BeamFile("a.bin", f.length(), "application/octet-stream",
            TransferEngine.sha256OfFile(f))) { f.inputStream() })
        val aOut = PipedOutputStream(); val aIn = PipedInputStream(aOut, 65536)
        val bOut = PipedOutputStream(); val bIn = PipedInputStream(bOut, 65536)
        val thread = Thread { runCatching {
            TransferEngine(BeamCrypto.newToken().toHex()).send(bIn, aOut, "X", items) {} } }
        thread.start()
        assertThrows(Exception::class.java) {
            TransferEngine(BeamCrypto.newToken().toHex()).receive(aIn, bOut, File(dir, "p"), { _, _ -> true }) {} }
        thread.join(10_000)
    }
    @Test fun resumeFromPartial() {
        val dir = Files.createTempDirectory("beam-test").toFile()
        val f = File(dir, "big.bin").apply { writeBytes(ByteArray(300_000) { (it % 253).toByte() }) }
        val sha = TransferEngine.sha256OfFile(f)
        val partialDir = File(dir, "partials").apply { mkdirs() }
        File(partialDir, "$sha.part").writeBytes(f.readBytes().copyOfRange(0, 120_000))
        val items = listOf(SendItem(BeamFile("big.bin", f.length(), "application/octet-stream", sha)) { f.inputStream() })
        val (send, receive) = loopback(BeamCrypto.newToken().toHex(), items, true, partialDir)
        assertTrue(send.exceptionOrNull()?.message, send.isSuccess)
        assertEquals(sha, TransferEngine.sha256OfFile(receive.getOrThrow()[0].partial))
    }
}
