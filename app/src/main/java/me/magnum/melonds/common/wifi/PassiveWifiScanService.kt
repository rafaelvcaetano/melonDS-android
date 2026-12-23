package me.magnum.melonds.common.wifi

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import me.magnum.melonds.MelonDSApplication
import me.magnum.melonds.MelonEmulator
import me.magnum.melonds.R
import javax.inject.Inject

@AndroidEntryPoint
class PassiveWifiScanService : Service() {

    companion object {
        private const val TAG = "PassiveWifiScanService"
        private const val NOTIFICATION_ID = 300

        const val ACTION_START = "me.magnum.melonds.action.START_PASSIVE_WIFI_SCAN"
        const val ACTION_STOP = "me.magnum.melonds.action.STOP_PASSIVE_WIFI_SCAN"

        private const val WAKE_LOCK_TAG = "melonDS:passiveWifiScan"

        fun start(context: Context) {
            val intent = Intent(context, PassiveWifiScanService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PassiveWifiScanService::class.java))
        }
    }

    @Inject
    lateinit var scanner: WifiHotspotScanner

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scanner.stopForBatterySaving()
            MelonEmulator.pauseEmulation()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            startForegroundWithNotification()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to enter the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        scanner.refreshSettings()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, PassiveWifiScanService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, MelonDSApplication.NOTIFICATION_CHANNEL_ID_PASSIVE_WIFI_SCAN)
            .setSmallIcon(R.drawable.ic_melon_small)
            .setContentTitle(getString(R.string.passive_wifi_scan_notification_title))
            .setContentText(getString(R.string.passive_wifi_scan_notification_text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setColor(ContextCompat.getColor(this, R.color.melonMain))
            .addAction(0, getString(R.string.passive_wifi_scan_notification_stop), stopPendingIntent)

        packageManager.getLaunchIntentForPackage(packageName)?.let { launchIntent ->
            val contentPendingIntent = PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(contentPendingIntent)
        }

        return builder.build()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return

        val powerManager = getSystemService(PowerManager::class.java)
        if (powerManager == null) {
            Log.w(TAG, "PowerManager unavailable; continuing without a wake lock")
            return
        }

        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
    }
}
