package com.erikraft.beam.transport
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import com.erikraft.beam.core.model.Capabilities

object CapabilityDetector {
    fun detect(context: Context): Capabilities {
        val pm = context.packageManager
        val nfc = NfcAdapter.getDefaultAdapter(context)
        val bt = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return Capabilities(
            hasNfc = nfc != null, nfcEnabled = nfc?.isEnabled == true,
            hasHce = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION),
            hasBluetooth = bt != null, bluetoothEnabled = bt?.isEnabled == true,
            hasWifiDirect = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT),
            wifiEnabled = wifi?.isWifiEnabled == true,
            hasCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        )
    }
    fun deviceName(context: Context): String =
        android.provider.Settings.Global.getString(context.contentResolver, "device_name")
            ?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL ?: "Android"
}
