package ai.antigem.data.pc

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ai.antigem.MainActivity
import ai.antigem.R

/**
 * Persistent foreground service keeping offline Wi-Fi/Hotspot LAN & Bluetooth SPP bridges active
 * even when the user switches apps or swipes away UI tasks.
 */
class LocalBridgeForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LocalDeviceBridge.stop()
            BluetoothBridgeService.stopListening()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val withBt = intent?.getBooleanExtra(EXTRA_BLUETOOTH, false) == true
        LocalDeviceBridge.start(applicationContext)
        if (withBt) BluetoothBridgeService.startListening(applicationContext)

        ensureChannel()
        val s = LocalDeviceBridge.state.value
        val text = buildString {
            append(s.wifiUrl.ifBlank { "LAN Bridge Ready" })
            if (s.pin.isNotBlank()) append(" · PIN ${s.pin}")
            if (BluetoothBridgeService.state.value.listening) append(" · BT Active")
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LocalBridgeForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Openagent Connect to PC")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop Bridge", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Local PC Bridge", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "openagent_local_pc_bridge"
        private const val NOTIF_ID = 41088
        private const val ACTION_STOP = "ai.antigem.pc.STOP_LOCAL_BRIDGE"
        private const val EXTRA_BLUETOOTH = "with_bluetooth"

        fun startBridge(context: Context, withBluetooth: Boolean = false) {
            val intent = Intent(context, LocalBridgeForegroundService::class.java)
                .putExtra(EXTRA_BLUETOOTH, withBluetooth)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopBridge(context: Context) {
            context.startService(
                Intent(context, LocalBridgeForegroundService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
