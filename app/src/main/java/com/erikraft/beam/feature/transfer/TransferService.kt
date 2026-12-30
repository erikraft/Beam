package com.erikraft.beam.feature.transfer
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.erikraft.beam.R
import com.erikraft.beam.ui.MainActivity

/** Mantém a transferência viva com a tela apagada / app em segundo plano. */
class TransferService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channelId = "beam_transfer"
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                channelId, "Transferências Beam", NotificationManager.IMPORTANCE_LOW))
        }
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_android_beam)
            .setContentTitle("ErikrafT Beam")
            .setContentText(intent?.getStringExtra("text") ?: "Transferência em andamento")
            .setOngoing(true).setContentIntent(pending).build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(47821, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(47821, notification)
        return START_NOT_STICKY
    }
    companion object {
        fun start(context: Context, text: String) {
            val intent = Intent(context, TransferService::class.java).putExtra("text", text)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        fun stop(context: Context) { context.stopService(Intent(context, TransferService::class.java)) }
    }
}
