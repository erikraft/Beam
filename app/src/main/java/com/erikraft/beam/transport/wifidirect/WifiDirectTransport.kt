package com.erikraft.beam.transport.wifidirect
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.*
import android.os.Looper
import com.erikraft.beam.transport.bluetooth.ConnectedStream
import com.erikraft.beam.transport.bluetooth.PeerDevice
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Wi-Fi Direct (WifiP2pManager) — o transporte rápido do S Beam.
 * O receptor cria o grupo; o remetente conecta; o socket TCP vai para o
 * dono do grupo na porta da sessão. Se o grupo for do remetente, os papéis
 * do socket invertem, mas quem envia/recebe continua sendo o do protocolo.
 */
@SuppressLint("MissingPermission")
class WifiDirectTransport(private val context: Context) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel = manager?.initialize(context, Looper.getMainLooper(), null)
    private var receiver: BroadcastReceiver? = null
    private var serverSocket: ServerSocket? = null
    private var socket: Socket? = null
    @Volatile var groupOwnerAddress: String? = null; private set
    @Volatile var isGroupOwner: Boolean = false; private set
    @Volatile var groupFormed: Boolean = false; private set

    private fun requireManager(): Pair<WifiP2pManager, WifiP2pManager.Channel> {
        val m = manager ?: throw IllegalStateException("Wi-Fi Direct indisponível neste aparelho/ROM")
        val c = channel ?: throw IllegalStateException("Não foi possível iniciar o Wi-Fi Direct")
        return m to c
    }
    fun register(onPeers: (List<PeerDevice>) -> Unit, onConnection: (formed: Boolean, owner: String?) -> Unit) {
        unregister()
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers(onPeers)
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        val (m, ch) = runCatching { requireManager() }.getOrNull() ?: return
                        m.requestConnectionInfo(ch) { info ->
                            groupFormed = info?.groupFormed == true
                            isGroupOwner = info?.isGroupOwner == true
                            groupOwnerAddress = info?.groupOwnerAddress?.hostAddress
                            onConnection(groupFormed, groupOwnerAddress)
                        }
                    }
                }
            }
        }
        receiver = r
        androidx.core.content.ContextCompat.registerReceiver(context, r, IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        }, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
    }
    fun unregister() { receiver?.let { runCatching { context.unregisterReceiver(it) } }; receiver = null }
    fun requestPeers(onPeers: (List<PeerDevice>) -> Unit) {
        val (m, c) = runCatching { requireManager() }.getOrNull() ?: return
        m.requestPeers(c) { peers ->
            onPeers(peers.deviceList.map { PeerDevice(it.deviceName ?: "Wi-Fi Direct", it.deviceAddress, "Wi-Fi Direct") })
        }
    }
    suspend fun discover(): Unit = suspendCancellableCoroutine { cont ->
        val (m, c) = requireManager()
        m.discoverPeers(c, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onFailure(reason: Int) {
                if (cont.isActive) cont.resumeWithException(
                    IllegalStateException("Descoberta Wi-Fi Direct falhou (código $reason). Verifique se o Wi-Fi está ligado."))
            }
        })
    }
    suspend fun createGroup(): Unit = suspendCancellableCoroutine { cont ->
        val (m, c) = requireManager()
        m.createGroup(c, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onFailure(reason: Int) {
                if (cont.isActive) cont.resumeWithException(
                    IllegalStateException("Não foi possível criar o grupo Wi-Fi Direct (código $reason)."))
            }
        })
    }
    suspend fun connectTo(address: String): Unit = suspendCancellableCoroutine { cont ->
        val (m, c) = requireManager()
        val config = WifiP2pConfig().apply {
            deviceAddress = address; groupOwnerIntent = 0
            wps.setup = WpsInfo.PBC
        }
        m.connect(c, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onFailure(reason: Int) {
                if (cont.isActive) cont.resumeWithException(
                    IllegalStateException("Conexão Wi-Fi Direct falhou (código $reason)."))
            }
        })
    }
    /** Bloqueante (IO): dono do grupo aguarda o socket. */
    fun acceptSocket(port: Int): ConnectedStream {
        val server = ServerSocket(port); serverSocket = server
        val s = server.accept(); socket = s; s.tcpNoDelay = true
        runCatching { server.close() }
        return ConnectedStream(s.getInputStream(), s.getOutputStream()) { runCatching { s.close() } }
    }
    /** Bloqueante (IO): cliente conecta no dono do grupo, com retentativas curtas. */
    fun connectSocket(host: String, port: Int): ConnectedStream {
        var last: Exception? = null
        repeat(30) {
            try {
                val s = Socket(); socket = s; s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), 3000)
                return ConnectedStream(s.getInputStream(), s.getOutputStream()) { runCatching { s.close() } }
            } catch (e: Exception) { last = e; Thread.sleep(1000) }
        }
        throw IllegalStateException("Não foi possível abrir o socket Wi-Fi Direct: ${last?.message}")
    }
    fun close() {
        unregister(); runCatching { serverSocket?.close() }; runCatching { socket?.close() }
        val (m, c) = runCatching { requireManager() }.getOrNull() ?: return
        runCatching { m.removeGroup(c, null) }; runCatching { m.stopPeerDiscovery(c, null) }
    }
}
