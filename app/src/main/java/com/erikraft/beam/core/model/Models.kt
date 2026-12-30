package com.erikraft.beam.core.model

enum class BeamMode(val label: String, val subtitle: String) {
    NFC_BEAM("Android Beam", "NFC + Bluetooth"),
    S_BEAM("Samsung S Beam", "NFC + Wi-Fi Direct"),
    UNIVERSAL("Universal Beam", "Bluetooth / Wi-Fi Direct / QR")
}
enum class TransportKind(val label: String) {
    NFC_BLUETOOTH("NFC + Bluetooth"), NFC_WIFI_DIRECT("NFC + Wi-Fi Direct"),
    QR_WIFI_DIRECT("QR + Wi-Fi Direct"), QR_BLUETOOTH("QR + Bluetooth"),
    BLUETOOTH("Bluetooth"), WIFI_DIRECT("Wi-Fi Direct")
}
data class Capabilities(
    val hasNfc: Boolean, val nfcEnabled: Boolean, val hasHce: Boolean,
    val hasBluetooth: Boolean, val bluetoothEnabled: Boolean,
    val hasWifiDirect: Boolean, val wifiEnabled: Boolean, val hasCamera: Boolean
) {
    fun availableTransports(): List<TransportKind> = buildList {
        if (hasNfc && nfcEnabled && hasWifiDirect && wifiEnabled) add(TransportKind.NFC_WIFI_DIRECT)
        if (hasNfc && nfcEnabled && hasBluetooth && bluetoothEnabled) add(TransportKind.NFC_BLUETOOTH)
        if (hasWifiDirect && wifiEnabled) add(TransportKind.QR_WIFI_DIRECT)
        if (hasBluetooth && bluetoothEnabled) add(TransportKind.QR_BLUETOOTH)
    }
    fun best(): TransportKind? = availableTransports().firstOrNull()
}
data class BeamFile(val name: String, val size: Long, val mimeType: String, val sha256: String)
data class TransferProgress(
    val fileName: String = "", val fileIndex: Int = 0, val fileCount: Int = 0,
    val bytesDone: Long = 0, val bytesTotal: Long = 0, val bytesPerSecond: Long = 0,
    val state: String = ""
) {
    val fraction: Float get() = if (bytesTotal <= 0) 0f else (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
    val etaSeconds: Long get() = if (bytesPerSecond <= 0) -1 else (bytesTotal - bytesDone).coerceAtLeast(0) / bytesPerSecond
}
fun formatBytes(b: Long): String = when {
    b < 1024 -> "$b B"; b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
    else -> "%.2f GB".format(b / 1073741824.0)
}
fun formatSpeed(bps: Long): String = if (bps <= 0) "—" else formatBytes(bps) + "/s"
