package com.erikraft.beam.transport.bluetooth
import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class PeerDevice(val name: String, val address: String, val kind: String)
class ConnectedStream(val input: InputStream, val output: OutputStream, private val closeAction: () -> Unit) {
    fun close() = runCatching { closeAction() }
}
/** Bluetooth Classic RFCOMM (SPP) — o transporte do Android Beam clássico. */
@SuppressLint("MissingPermission")
class BluetoothTransport(private val context: Context) {
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var serverSocket: BluetoothServerSocket? = null
    private var socket: BluetoothSocket? = null
    private var receiver: BroadcastReceiver? = null

    fun pairedDevices(): List<PeerDevice> = runCatching {
        adapter?.bondedDevices?.map { PeerDevice(it.name ?: "Bluetooth", it.address, "Pareado") } ?: emptyList()
    }.getOrDefault(emptyList())

    @Suppress("DEPRECATION")
    fun startDiscovery(onFound: (PeerDevice) -> Unit, onFinished: () -> Unit) {
        stopDiscovery()
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device: BluetoothDevice? =
                            if (android.os.Build.VERSION.SDK_INT >= 33)
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        if (device != null) onFound(PeerDevice(
                            runCatching { device.name }.getOrNull() ?: "Aparelho Bluetooth",
                            device.address, "Bluetooth"))
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> onFinished()
                }
            }
        }
        receiver = r
        androidx.core.content.ContextCompat.registerReceiver(context, r, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        adapter?.startDiscovery()
    }
    fun stopDiscovery() {
        runCatching { adapter?.cancelDiscovery() }
        receiver?.let { runCatching { context.unregisterReceiver(it) } }; receiver = null
    }
    /** Bloqueante: chamar em IO. O receptor aguarda a conexão RFCOMM. */
    fun accept(): ConnectedStream {
        val a = adapter ?: throw IllegalStateException("Bluetooth indisponível neste aparelho")
        check(a.isEnabled) { "Bluetooth desligado" }
        serverSocket = a.listenUsingRfcommWithServiceRecord("ErikrafT Beam", SERVICE_UUID)
        val s = serverSocket!!.accept(); socket = s
        runCatching { serverSocket?.close() }
        return ConnectedStream(s.inputStream, s.outputStream) { runCatching { s.close() } }
    }
    /** Bloqueante: chamar em IO. */
    fun connect(address: String): ConnectedStream {
        val a = adapter ?: throw IllegalStateException("Bluetooth indisponível neste aparelho")
        check(a.isEnabled) { "Bluetooth desligado" }
        stopDiscovery()
        val device = a.getRemoteDevice(address)
        val s = device.createRfcommSocketToServiceRecord(SERVICE_UUID); socket = s
        s.connect()
        return ConnectedStream(s.inputStream, s.outputStream) { runCatching { s.close() } }
    }
    fun close() {
        stopDiscovery(); runCatching { serverSocket?.close() }; runCatching { socket?.close() }
    }
    companion object { val SERVICE_UUID: UUID = UUID.fromString("e51b0001-6265-616d-0000-6572696b7261") }
}
