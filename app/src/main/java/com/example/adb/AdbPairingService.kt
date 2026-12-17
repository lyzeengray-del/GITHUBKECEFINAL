package com.example.adb

import android.app.Notification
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
import com.example.MainActivity

/**
 * Foreground service keeping Nova Touch's Wireless Debugging pairing discovery & persistent ADB shell
 * alive while the user interacts with Developer Options, plus surfacing interactive pairing notifications.
 */
class AdbPairingService : Service() {

    companion object {
        const val CHANNEL_ID = "nova_adb_channel"
        const val NOTIFICATION_ID = 4102

        const val EXTRA_OPEN_PAIRING_INPUT = "com.example.adb.EXTRA_OPEN_PAIRING_INPUT"

        private const val ACTION_STAGE_SEARCHING = "com.example.adb.ACTION_STAGE_SEARCHING"
        private const val ACTION_STAGE_FOUND = "com.example.adb.ACTION_STAGE_FOUND"
        private const val ACTION_STAGE_SUCCESS = "com.example.adb.ACTION_STAGE_SUCCESS"
        private const val ACTION_STOP_SERVICE = "com.example.adb.ACTION_STOP_SERVICE"

        private const val EXTRA_HOST = "extra_host"
        private const val EXTRA_PORT = "extra_port"

        fun startPairingSearching(context: Context) {
            dispatch(context, Intent(context, AdbPairingService::class.java).apply {
                action = ACTION_STAGE_SEARCHING
            })
        }

        fun notifyPairingFound(context: Context, host: String, port: Int) {
            dispatch(context, Intent(context, AdbPairingService::class.java).apply {
                action = ACTION_STAGE_FOUND
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
            })
        }

        fun notifyPairingSuccess(context: Context) {
            dispatch(context, Intent(context, AdbPairingService::class.java).apply {
                action = ACTION_STAGE_SUCCESS
            })
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AdbPairingService::class.java))
            }
        }

        private fun dispatch(context: Context, intent: Intent) {
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STAGE_FOUND -> {
                val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
                val port = intent.getIntExtra(EXTRA_PORT, 0)
                promoteForeground(buildPairingFoundNotification(host, port))
            }
            ACTION_STAGE_SUCCESS -> {
                promoteForeground(buildPairingSuccessNotification())
            }
            else -> {
                promoteForeground(buildSearchingNotification())
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Aktivasi Wireless Debugging Nova Touch",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifikasi status pairing & koneksi ADB Nova Touch"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildSearchingNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nova Touch")
            .setContentText("Mencari layanan pairing")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(createActivationPendingIntent(openPairingInput = false, requestCode = 4110))
            .build()
    }

    private fun buildPairingFoundNotification(host: String, port: Int): Notification {
        val openPairingPendingIntent = createActivationPendingIntent(
            openPairingInput = true,
            requestCode = 4111
        )
        val endpointNote = if (host.isNotBlank() && port > 0) " ($host:$port)" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nova Touch")
            .setContentText("Layanan pairing ditemukan")
            .setSubText("Ketuk untuk masukkan kode pairing$endpointNote")
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPairingPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_edit,
                "Masukkan kode pairing",
                openPairingPendingIntent
            )
            .build()
    }

    private fun buildPairingSuccessNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nova Touch")
            .setContentText("Pairing berhasil")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Anda bisa memulai Nova Touch sekarang.")
            )
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(createActivationPendingIntent(openPairingInput = false, requestCode = 4112))
            .build()
    }

    private fun createActivationPendingIntent(openPairingInput: Boolean, requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PAIRING_INPUT, openPairingInput)
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
