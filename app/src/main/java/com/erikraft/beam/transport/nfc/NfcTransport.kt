package com.erikraft.beam.transport.nfc
import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.HostApduService
import android.nfc.tech.IsoDep
import android.os.Bundle
import com.erikraft.beam.core.security.hexToBytes
import com.erikraft.beam.core.security.toHex
import com.erikraft.beam.core.session.SessionPayload

/** Payload da sessão ativa, publicado pelo receptor via HCE. */
object HceSessionStore {
    @Volatile var payload: SessionPayload? = null
    val AID_HEX = "F04552494B52414654"
}
/**
 * HCE: o receptor emula um cartão; o remetente (Reader Mode) seleciona o AID
 * do ErikrafT Beam e lê o payload temporário da sessão por APDU.
 * Substitui o NFC Peer-to-Peer do Android Beam original, removido do Android.
 */
class BeamHceService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val payload = HceSessionStore.payload
        if (payload == null || payload.isExpired()) return STATUS_NOT_FOUND
        val cmd = commandApdu ?: return STATUS_NOT_FOUND
        // SELECT AID: 00 A4 04 00 Lc <AID> [Le]
        val isSelect = cmd.size >= 5 && cmd[0] == 0x00.toByte() && cmd[1] == 0xA4.toByte()
        val isGetResponse = cmd.size >= 2 && cmd[0] == 0x00.toByte() && cmd[1] == 0xC0.toByte()
        if (isSelect) pending = payload.encode().toByteArray(Charsets.UTF_8)
        else if (!isGetResponse) return STATUS_NOT_FOUND
        // Resposta pode passar de 255 bytes: o leitor pede o restante com GET RESPONSE (00 C0).
        val chunk = pending.copyOfRange(0, minOf(pending.size, 250))
        pending = if (pending.size > chunk.size) pending.copyOfRange(chunk.size, pending.size) else ByteArray(0)
        return chunk + if (pending.isEmpty()) STATUS_OK else byteArrayOf(0x61, pending.size.coerceAtMost(255).toByte())
    }
    override fun onDeactivated(reason: Int) { pending = ByteArray(0) }
    companion object {
        private var pending: ByteArray = ByteArray(0)
        private val STATUS_OK = byteArrayOf(0x90.toByte(), 0x00)
        private val STATUS_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
    }
}
object NfcReader {
    /** Ativa o Reader Mode; ao encostar no outro aparelho, entrega o payload lido. */
    fun enable(activity: Activity, onPayload: (SessionPayload) -> Unit, onError: (String) -> Unit) {
        val adapter = NfcAdapter.getDefaultAdapter(activity)
        if (adapter == null) { onError("Este aparelho não tem NFC."); return }
        if (!adapter.isEnabled) { onError("NFC desligado. Ative o NFC nas configurações."); return }
        adapter.enableReaderMode(activity, { tag: Tag -> readTag(tag, onPayload, onError) },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null)
    }
    fun disable(activity: Activity) {
        runCatching { NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity) }
    }
    private fun readTag(tag: Tag, onPayload: (SessionPayload) -> Unit, onError: (String) -> Unit) {
        val isoDep = IsoDep.get(tag)
        if (isoDep == null) { onError("O outro aparelho não respondeu como ErikrafT Beam (IsoDep)."); return }
        runCatching {
            isoDep.connect(); isoDep.timeout = 5000
            val aid = HceSessionStore.AID_HEX.hexToBytes()
            val select = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, aid.size.toByte()) + aid + byteArrayOf(0x00)
            var response = isoDep.transceive(select)
            val collected = mutableListOf<Byte>()
            while (true) {
                require(response.size >= 2) { "resposta APDU curta" }
                val sw1 = response[response.size - 2]; val sw2 = response[response.size - 1]
                collected += response.copyOfRange(0, response.size - 2).toList()
                when {
                    sw1 == 0x90.toByte() && sw2 == 0x00.toByte() -> break
                    sw1 == 0x61.toByte() -> response = isoDep.transceive(
                        byteArrayOf(0x00, 0xC0.toByte(), 0x00, 0x00, sw2))
                    else -> throw IllegalStateException(
                        "O outro aparelho recusou a sessão (SW=${byteArrayOf(sw1, sw2).toHex()}). " +
                            "Ele precisa estar na tela Receber do ErikrafT Beam.")
                }
            }
            val payload = SessionPayload.decode(collected.toByteArray().toString(Charsets.UTF_8))
                ?: throw IllegalStateException("Payload NFC inválido.")
            if (payload.isExpired()) throw IllegalStateException("Sessão NFC expirada; peça para gerar outra.")
            onPayload(payload)
        }.onFailure { onError(it.message ?: "Falha ao ler o NFC.") }
        runCatching { isoDep.close() }
    }
}
