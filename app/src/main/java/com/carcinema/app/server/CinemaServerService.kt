package com.carcinema.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.carcinema.app.CarCinemaApp
import com.carcinema.app.MainActivity
import com.carcinema.app.R

class CinemaServerService : Service() {

    private var httpServer: CinemaHttpServer? = null
    private var mdnsResponder: MdnsResponder? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val app = application as CarCinemaApp
        httpServer = CinemaHttpServer(this, app.mediaManager, CinemaHttpServer.DEFAULT_PORT)
        mdnsResponder = MdnsResponder(
            hostName = MdnsResponder.DEFAULT_HOSTNAME,
            ipProvider = { app.mediaManager.getLocalIpAddress() }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as CarCinemaApp
        val notification = buildNotification(
            "Admin: http://${MdnsResponder.DEFAULT_HOSTNAME}:${CinemaHttpServer.DEFAULT_PORT}/admin"
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireNetworkLocks()
        registerNsdService()
        mdnsResponder?.start()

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
        mdnsResponder?.stop()
        unregisterNsdService()
        httpServer?.stop()
        releaseNetworkLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireNetworkLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (wifiLock?.isHeld != true) {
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
            }
            if (multicastLock?.isHeld != true) {
                multicastLock = wm.createMulticastLock("CarCinema:MdnsLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseNetworkLocks() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Throwable) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Throwable) {
        }
        multicastLock = null
        wifiLock = null
    }

    private fun registerNsdService() {
        if (nsdListener != null) return
        try {
            val mgr = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val info = NsdServiceInfo().apply {
                serviceName = "CarCinema"
                serviceType = "_http._tcp."
                port = CinemaHttpServer.DEFAULT_PORT
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdManager = mgr
            nsdListener = listener
        } catch (_: Throwable) {
        }
    }

    private fun unregisterNsdService() {
        try {
            nsdListener?.let { nsdManager?.unregisterService(it) }
        } catch (_: Throwable) {
        }
        nsdListener = null
        nsdManager = null
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CarCinema Servidor Local",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene activo el cine local y carcinema.local en la red"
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
            .setContentTitle("CarCinema activo (carcinema.local)")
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
