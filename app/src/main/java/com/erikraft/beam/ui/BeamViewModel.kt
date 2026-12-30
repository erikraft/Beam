package com.erikraft.beam.ui
import android.app.Application
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.erikraft.beam.core.model.*
import com.erikraft.beam.core.session.SessionManager
import com.erikraft.beam.core.session.SessionPayload
import com.erikraft.beam.core.storage.*
import com.erikraft.beam.data.*
import com.erikraft.beam.feature.transfer.TransferService
import com.erikraft.beam.transport.CapabilityDetector
import com.erikraft.beam.transport.bluetooth.BluetoothTransport
import com.erikraft.beam.transport.bluetooth.ConnectedStream
import com.erikraft.beam.transport.bluetooth.PeerDevice
import com.erikraft.beam.transport.nfc.HceSessionStore
import com.erikraft.beam.transport.wifidirect.WifiDirectTransport
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class Screen { SPLASH, HOME, MODE, SEND, RECEIVE, PEERS, QR_SCAN, NFC_WAIT, TRANSFER, DONE, HISTORY, SETTINGS, ABOUT }
data class ConfirmRequest(val senderName: String, val files: List<BeamFile>)

class BeamViewModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()
    private val sessions = SessionManager()
    private val settingsRepo = SettingsRepository(context)
    private val db = BeamDatabase.get(context)
    val settings: StateFlow<BeamSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, BeamSettings())
    val history: StateFlow<List<HistoryEntry>> = db.history().observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val screen = MutableStateFlow(Screen.SPLASH)
    val caps = MutableStateFlow(CapabilityDetector.detect(context))
    val mode = MutableStateFlow(BeamMode.UNIVERSAL)
    val transport = MutableStateFlow<TransportKind?>(null)
    val picked = MutableStateFlow<List<PickedFile>>(emptyList())
    val peers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val status = MutableStateFlow("")
    val error = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow(TransferProgress())
    val mySession = MutableStateFlow<SessionPayload?>(null)
    val remoteSession = MutableStateFlow<SessionPayload?>(null)
    val confirmRequest = MutableStateFlow<ConfirmRequest?>(null)
    val resultText = MutableStateFlow("")
    val busy = MutableStateFlow(false)

    private var bt: BluetoothTransport? = null
    private var wifi: WifiDirectTransport? = null
    private var engine: TransferEngine? = null
    private var stream: ConnectedStream? = null
    private var job: Job? = null
    private var confirmDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var wifiSocketStarted = false

    fun refreshCaps() { caps.value = CapabilityDetector.detect(context) }
    fun go(s: Screen) { screen.value = s }
    fun openMode(m: BeamMode) {
        mode.value = m; refreshCaps()
        transport.value = when (m) {
            BeamMode.NFC_BEAM -> TransportKind.NFC_BLUETOOTH
            BeamMode.S_BEAM -> TransportKind.NFC_WIFI_DIRECT
            BeamMode.UNIVERSAL -> if (settings.value.autoMode) caps.value.best()
                ?.let { if (it == TransportKind.NFC_WIFI_DIRECT) TransportKind.QR_WIFI_DIRECT
                       else if (it == TransportKind.NFC_BLUETOOTH) TransportKind.QR_BLUETOOTH else it }
                else TransportKind.QR_BLUETOOTH
        }
        screen.value = Screen.MODE
    }
    fun deviceName(): String = settings.value.deviceName.ifBlank { CapabilityDetector.deviceName(context) }
    fun updateSettings(transform: (BeamSettings) -> BeamSettings) {
        viewModelScope.launch { settingsRepo.update(transform, settings.value) }
    }
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy.value = true; status.value = "Lendo arquivos e calculando SHA-256…"
        viewModelScope.launch(Dispatchers.IO) {
            val described = uris.mapNotNull { StorageManager.describe(context, it) }
            withContext(Dispatchers.Main) {
                picked.value = (picked.value + described).distinctBy { it.uri.toString() }
                busy.value = false
                status.value = if (described.isEmpty()) "Não foi possível ler os arquivos selecionados."
                    else "${picked.value.size} arquivo(s) prontos para enviar."
            }
        }
    }
    fun removeFile(uri: Uri) { picked.value = picked.value.filter { it.uri != uri } }
    fun clearFiles() { picked.value = emptyList() }

    private fun fail(message: String) {
        error.value = message; busy.value = false; TransferService.stop(context)
    }
    private fun beep() {
        if (!settings.value.sounds) return
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            .startTone(ToneGenerator.TONE_PROP_ACK, 220) }
    }
    private suspend fun record(direction: String, peer: String, files: List<BeamFile>,
                               success: Boolean, detail: String) {
        if (!settings.value.keepHistory) return
        db.history().insert(HistoryEntry(direction = direction, peerName = peer,
            mode = mode.value.label, transport = (transport.value?.label ?: ""),
            fileNames = files.joinToString(", ") { it.name },
            totalBytes = files.sumOf { it.size }, success = success, detail = detail))
    }
    fun clearHistory() { viewModelScope.launch(Dispatchers.IO) { db.history().clear() } }

    // ---------- RECEBER ----------
    fun startReceive() {
        val t = transport.value ?: run { fail("Nenhum transporte disponível neste aparelho."); return }
        stopTransports()
        val session = sessions.start(mode.value, deviceName(), t)
        mySession.value = session; HceSessionStore.payload = session
        screen.value = Screen.RECEIVE; error.value = null; busy.value = true
        val usesWifi = t == TransportKind.NFC_WIFI_DIRECT || t == TransportKind.QR_WIFI_DIRECT || t == TransportKind.WIFI_DIRECT
        status.value = when {
            mode.value != BeamMode.UNIVERSAL && caps.value.hasNfc ->
                "Encoste o outro aparelho neste. Aguardando aproximação NFC…"
            usesWifi -> "Grupo Wi-Fi Direct sendo criado. Mostre o QR Code ao remetente."
            else -> "Aguardando conexão Bluetooth. Mostre o QR Code ao remetente."
        }
        job = viewModelScope.launch(Dispatchers.IO) {
            try {
                val connected = if (usesWifi) awaitWifiStream(session, receiver = true)
                    else BluetoothTransport(context).also { bt = it }.accept()
                stream = connected
                runReceive(session, connected)
            } catch (e: CancellationException) { /* cancelado pelo usuário */ }
            catch (e: Exception) { withContext(Dispatchers.Main) { fail(e.message ?: "Falha ao receber.") } }
        }
    }
    private suspend fun runReceive(session: SessionPayload, connected: ConnectedStream) {
        withContext(Dispatchers.Main) {
            screen.value = Screen.TRANSFER; status.value = "Conectado. Aguardando manifesto…"
            TransferService.start(context, "Recebendo arquivos")
        }
        val eng = TransferEngine(session.tokenHex); engine = eng
        var sender = "Aparelho Beam"; var files = emptyList<BeamFile>()
        try {
            val received = eng.receive(connected.input, connected.output,
                File(context.cacheDir, "beam-partials"),
                confirm = { name, list ->
                    sender = name; files = list
                    if (!settings.value.confirmBeforeReceive) true else {
                        val deferred = CompletableDeferred<Boolean>(); confirmDeferred = deferred
                        confirmRequest.value = ConfirmRequest(name, list)
                        runBlocking { deferred.await() }
                    }
                },
                onProgress = { progress.value = it })
            val locations = received.map { StorageManager.publishToDownloads(context, it) }
            record("Recebido", sender, files, true, locations.joinToString("\n"))
            withContext(Dispatchers.Main) {
                resultText.value = "Recebido de $sender:\n" + locations.joinToString("\n")
                screen.value = Screen.DONE; busy.value = false; beep()
            }
        } catch (e: Exception) {
            record("Recebido", sender, files, false, e.message ?: "falha")
            throw e
        } finally {
            connected.close(); HceSessionStore.payload = null; TransferService.stop(context)
        }
    }
    fun answerConfirm(accept: Boolean) {
        confirmRequest.value = null; confirmDeferred?.complete(accept); confirmDeferred = null
    }

    // ---------- ENVIAR ----------
    fun onRemoteSession(payload: SessionPayload) {
        if (payload.isExpired()) { fail("Sessão expirada. Peça um novo QR Code / aproximação."); return }
        remoteSession.value = payload; mode.value = payload.mode; transport.value = payload.transport
        status.value = "Sessão de ${payload.deviceName} reconhecida (código ${payload.pairingCode})."
        discoverPeers()
    }
    fun onManualSession(raw: String) {
        val payload = SessionPayload.decode(raw.trim())
        if (payload == null) fail("Link de sessão inválido. Cole o link erikraft-beam:// completo do outro aparelho.")
        else onRemoteSession(payload)
    }
    fun discoverPeers() {
        val t = transport.value ?: run { fail("Selecione uma modalidade primeiro."); return }
        stopTransports(); peers.value = emptyList(); error.value = null; busy.value = true
        screen.value = Screen.PEERS
        val usesWifi = t == TransportKind.NFC_WIFI_DIRECT || t == TransportKind.QR_WIFI_DIRECT || t == TransportKind.WIFI_DIRECT
        if (usesWifi) {
            val w = WifiDirectTransport(context); wifi = w
            w.register(onPeers = { list -> peers.value = list },
                onConnection = { formed, _ -> if (formed) maybeStartWifiSend() })
            viewModelScope.launch {
                runCatching { w.discover() }.onFailure { fail(it.message ?: "Descoberta falhou.") }
                status.value = "Procurando aparelhos Wi-Fi Direct… toque no destinatário."
                busy.value = false
            }
        } else {
            val b = BluetoothTransport(context); bt = b
            peers.value = b.pairedDevices()
            status.value = "Procurando aparelhos Bluetooth… toque no destinatário."
            b.startDiscovery(onFound = { peer ->
                if (peers.value.none { it.address == peer.address }) peers.value = peers.value + peer
            }, onFinished = { busy.value = false })
        }
    }
    fun connectAndSend(peer: PeerDevice) {
        val session = remoteSession.value ?: run {
            fail("Antes escaneie o QR Code ou encoste no aparelho que vai receber (é o token da sessão)."); return }
        if (picked.value.isEmpty()) { fail("Selecione os arquivos primeiro."); return }
        val t = transport.value ?: return
        val usesWifi = t == TransportKind.NFC_WIFI_DIRECT || t == TransportKind.QR_WIFI_DIRECT || t == TransportKind.WIFI_DIRECT
        screen.value = Screen.TRANSFER; busy.value = true; error.value = null
        status.value = "Conectando em ${peer.name}…"
        TransferService.start(context, "Enviando arquivos")
        job = viewModelScope.launch(Dispatchers.IO) {
            try {
                val connected = if (usesWifi) {
                    val w = wifi ?: WifiDirectTransport(context).also { wifi = it }
                    w.connectTo(peer.address)
                    awaitWifiStream(session, receiver = false)
                } else {
                    val b = bt ?: BluetoothTransport(context).also { bt = it }
                    b.connect(peer.address)
                }
                stream = connected
                runSend(session, connected, peer.name)
            } catch (e: CancellationException) { }
            catch (e: Exception) { withContext(Dispatchers.Main) { fail(e.message ?: "Falha ao enviar.") } }
        }
    }
    private suspend fun runSend(session: SessionPayload, connected: ConnectedStream, peerName: String) {
        val eng = TransferEngine(session.tokenHex); engine = eng
        val items = picked.value.map { p -> SendItem(p.file) {
            context.contentResolver.openInputStream(p.uri)
                ?: throw IllegalStateException("não foi possível abrir ${p.file.name}") } }
        try {
            eng.send(connected.input, connected.output, deviceName(), items) { progress.value = it }
            record("Enviado", peerName, items.map { it.file }, true, "SHA-256 confirmado pelo destinatário")
            withContext(Dispatchers.Main) {
                resultText.value = "Enviado para $peerName:\n" +
                    items.joinToString("\n") { "• ${it.file.name} (${formatBytes(it.file.size)})" }
                screen.value = Screen.DONE; busy.value = false; beep()
            }
        } catch (e: Exception) {
            record("Enviado", peerName, items.map { it.file }, false, e.message ?: "falha")
            throw e
        } finally { connected.close(); TransferService.stop(context) }
    }

    // Wi-Fi Direct: espera o grupo formar e abre o socket no papel certo.
    private suspend fun awaitWifiStream(session: SessionPayload, receiver: Boolean): ConnectedStream {
        val w = wifi ?: WifiDirectTransport(context).also { wifi = it }
        if (receiver) {
            wifiSocketStarted = false
            val formed = CompletableDeferred<Boolean>()
            w.register(onPeers = {}, onConnection = { isFormed, _ ->
                if (isFormed && !formed.isCompleted) formed.complete(true) })
            runCatching { w.createGroup() }.onFailure {
                // Alguns aparelhos/ROMs recusam grupo autônomo; a descoberta do
                // remetente ainda pode formar o grupo ao conectar.
                status.value = "Grupo autônomo recusado (${it.message}). Aguardando o remetente conectar…"
                runCatching { w.discover() }
            }
            withTimeout(180_000) { formed.await() }
        } else {
            // connectTo já foi chamado; aguarda o grupo e o endereço do dono.
            var waited = 0
            while ((!w.groupFormed || w.groupOwnerAddress == null) && waited < 60_000) {
                delay(500); waited += 500
            }
            if (!w.groupFormed) throw IllegalStateException(
                "O grupo Wi-Fi Direct não se formou. Aproxime os aparelhos e tente de novo.")
        }
        return withContext(Dispatchers.IO) {
            if (w.isGroupOwner) w.acceptSocket(session.port)
            else w.connectSocket(w.groupOwnerAddress
                ?: throw IllegalStateException("Endereço do dono do grupo desconhecido."), session.port)
        }
    }
    private fun maybeStartWifiSend() { /* o envio aguarda em awaitWifiStream */ }

    fun cancelTransfer() {
        engine?.cancel(); stream?.close(); job?.cancel(); stopTransports()
        confirmDeferred?.complete(false); confirmRequest.value = null
        busy.value = false; HceSessionStore.payload = null; TransferService.stop(context)
        status.value = "Cancelado."; screen.value = Screen.HOME
    }
    private fun stopTransports() {
        runCatching { bt?.close() }; runCatching { wifi?.close() }; bt = null; wifi = null
    }
    override fun onCleared() { stopTransports(); HceSessionStore.payload = null }
}
