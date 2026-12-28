package com.mobilerun.portal.kore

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
import android.util.Log

/**
 * Microphone foreground service that keeps Kore's voice session alive while other apps are on
 * screen (the Glasswing brain moves through them). Started from the Portal card tap (foreground),
 * as Android 14 requires for microphone access.
 */
class KoreService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Kore voice", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 7, Intent(this, KoreService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CH)
            .setContentTitle("Kore sun rahi hai")
            .setContentText("Portal · Glasswing brain voice")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(ID, n)
            }
        } catch (e: Exception) {
            Log.w(KoreLog.TAG, "kore: startForeground failed: ${e.javaClass.simpleName}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            KoreSession.get(this).stop("stop requested")
            stopSelf()
            return START_NOT_STICKY
        }
        KoreSession.get(this).start()
        if (!KoreSession.get(this).wanted) stopSelf() // e.g. no key: the card shows the problem
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        KoreSession.peek()?.stop("service destroyed")
        super.onDestroy()
    }

    companion object {
        private const val CH = "kore_voice"
        private const val ID = 4243
        private const val ACTION_STOP = "com.mobilerun.portal.kore.STOP"

        fun start(c: Context) {
            c.startForegroundService(Intent(c, KoreService::class.java))
        }

        fun stop(c: Context) {
            KoreSession.peek()?.stop("stop requested")
            try { c.stopService(Intent(c, KoreService::class.java)) } catch (_: Exception) {}
        }

        val running: Boolean get() = KoreSession.peek()?.wanted == true
    }
}
