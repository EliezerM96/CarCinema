package com.carcinema.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.carcinema.app.CarCinemaApp
import com.carcinema.app.MainActivity
import com.carcinema.app.R

class CinemaServerService : Service() {

    private var httpServer: CinemaHttpServer? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val app = application as CarCinemaApp
        httpServer = CinemaHttpServer(this, app.mediaManager, CinemaHttpServer.DEFAULT_PORT)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as CarCinemaApp
        val ip = app.mediaManager.getLocalIpAddress()
        val notification = buildNotification("Admin: http://$ip:${CinemaHttpServer.DEFAULT_PORT}/admin")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireWifiLock()

        if (httpServer?.isRunning() != true) {
            httpServer?.start()
            Thread({
                try {
                    app.mediaManager.scanAllFolders()
                } catch (_: Throwable) {
                }
            }, "CarCinema-InitialScan").start()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        httpServer?.stop()
        releaseWifiLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWifiLock() {
        try {
            if (wifiLock?.isHeld == true) return
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "CarCinema:WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWifiLock() {
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Throwable) {
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CarCinema Servidor Local",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene activo el cine local y el panel remoto de CarCinema"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_carcinema_launcher)
            .setContentTitle("CarCinema activo (Puerto 8080)")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "carcinema_server_channel"
        private const val NOTIFICATION_ID = 8080

        fun start(context: Context) {
            val intent = Intent(context, CinemaServerService::class.java)
            try {
                context.startForegroundService(intent)
            } catch (_: Throwable) {
                try {
                    context.startService(intent)
                } catch (_: Throwable) {
                }
            }
        }
    }
}
