package com.laddder.tellyporter.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import com.laddder.tellyporter.MainActivity
import com.laddder.tellyporter.R
import com.laddder.tellyporter.TellyPorterApp

/**
 * Keeps the receiver alive (and the TV visible in the iPhone's Screen Mirroring list)
 * while the app is in the background.
 */
class MirrorService : Service() {

    private val app get() = application as TellyPorterApp

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        app.receiver.onSessionStarting = ::bringAppToFront
        app.receiver.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        app.receiver.onSessionStarting = null
        app.receiver.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun bringAppToFront() {
        if (MainActivity.isVisible) return
        // Android 10+ blocks launches from the background unless the app may draw over other
        // apps (granted once over adb on TVs). Without it the user opens the app and the
        // session is already running, decoding on the hidden surface.
        if (Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(this)) {
            Log.w(TAG, "cannot come to front: 'display over other apps' is not allowed")
            app.receiver.note("Open TellyPorter to see the iPhone. To open it automatically, allow it to display over other apps.")
            return
        }
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }.onFailure { Log.w(TAG, "could not bring app to front: ${it.message}") }
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_MIN),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "TellyPorter.Service"
        private const val CHANNEL = "mirroring"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            context.startForegroundService(Intent(context, MirrorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MirrorService::class.java))
        }
    }
}
