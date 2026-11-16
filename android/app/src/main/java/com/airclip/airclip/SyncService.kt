package com.airclip.airclip

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.airclip.airclip.crypto.KeyManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private const val TAG             = "SyncService"
private const val CHANNEL_ID      = "airclip_sync"
private const val NOTIFICATION_ID = 1

/**
 * Foreground service that keeps LAN sync running while the app is in the background.
 *
 * Starts [SyncEngine.connect] on start and [SyncEngine.disconnect] on destroy.
 * The foreground notification tells the OS not to kill this process.
 */
class SyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var peerCountJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.d(TAG, "SyncService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification(connectedDeviceCount = 0))
        Prefs.init(applicationContext)
        scope.launch {
            AirclipIdentity.loadFromDisk(applicationContext)
            if (!SyncRuntimePolicy.shouldRunLanService(AirclipIdentity.isPaired, Prefs.syncMode)) {
                SyncEngine.disconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(startId)
                Log.d(TAG, "SyncService start rejected — unpaired or paused")
                return@launch
            }

            val keyManager = KeyManager(application).also { it.loadFromDisk() }
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            SyncEngine.init(applicationContext, keyManager, client)
            SyncEngine.connect()
            peerCountJob?.cancel()
            peerCountJob = scope.launch {
                SyncEngine.connectedPeerCount.collect(::updateNotification)
            }
            Log.d(TAG, "SyncService started — LAN sync active")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        SyncEngine.disconnect()
        Log.d(TAG, "SyncService destroyed")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.sync_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.sync_notification_channel_description)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(connectedDeviceCount: Int) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.sync_notification_title))
        .setContentText(notificationStatus(connectedDeviceCount))
        .setSmallIcon(R.drawable.ic_notification_airclip)
        .setColor(getColor(R.color.airclip_brand))
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    private fun notificationStatus(connectedDeviceCount: Int): String = when (connectedDeviceCount) {
        0 -> getString(R.string.sync_notification_waiting)
        1 -> getString(R.string.sync_notification_connected_one)
        else -> getString(R.string.sync_notification_connected_many, connectedDeviceCount)
    }

    private fun updateNotification(connectedDeviceCount: Int) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(connectedDeviceCount))
    }

    companion object {
        fun start(context: Context) {
            Prefs.init(context.applicationContext)
            if (!SyncRuntimePolicy.shouldRunLanService(AirclipIdentity.isPaired, Prefs.syncMode)) {
                stop(context)
                return
            }
            val intent = Intent(context, SyncService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SyncService::class.java))
        }
    }
}
