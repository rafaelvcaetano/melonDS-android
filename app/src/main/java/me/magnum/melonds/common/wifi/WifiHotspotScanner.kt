package me.magnum.melonds.common.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import me.magnum.melonds.MelonEmulator
import me.magnum.melonds.domain.repositories.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

@SuppressLint("MissingPermission")
@Singleton
class WifiHotspotScanner @Inject constructor(
    @ApplicationContext context: Context,
    private val settingsRepository: SettingsRepository,
) {
    companion object {
        private const val TAG = "WifiHotspotScanner"
        const val SCAN_INTERVAL_MS = 30_000L

        fun parseBssid(bssid: String?): ByteArray? = WifiScanMapper.parseBssid(bssid)
        fun frequencyToChannel(frequencyMhz: Int, includeNon24Ghz: Boolean, bssid: ByteArray?): Int? =
            WifiScanMapper.frequencyToChannel(frequencyMhz, includeNon24Ghz, bssid)
        fun isEncrypted(capabilities: String?): Boolean = WifiScanMapper.isEncrypted(capabilities)
    }

    private data class ScannedAPData(
        val bssid: ByteArray,
        val ssid: String,
        val channel: Int,
        val rssi: Int,
        val encrypted: Boolean,
    )

    private val appContext = context.applicationContext
    private val wifiManager: WifiManager? = appContext.getSystemService(WifiManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var emulationRunning = false

    private var isStarted = false
    private var receiverRegistered = false
    private var nativePassiveScanEnabled = false

    private val scanRunnable = object : Runnable {
        override fun run() {
            if (!isStarted) return
            if (!hasScanPrerequisites()) {
                updateState()
                return
            }

            val manager = wifiManager
            if (manager != null) {
                try {
                    @Suppress("DEPRECATION")
                    manager.startScan()
                } catch (e: SecurityException) {
                    Log.w(TAG, "Missing permission to start Wi-Fi scan", e)
                    updateState()
                    return
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Unable to start Wi-Fi scan", e)
                }
            }

            handler.postDelayed(this, SCAN_INTERVAL_MS)
        }
    }

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
            ingestScanResults()
        }
    }

    fun setEmulationRunning(running: Boolean) {
        emulationRunning = running
        runOnMain { updateState() }
    }

    fun refreshSettings() {
        runOnMain {
            updateState()
            if (isStarted) {
                ingestScanResults()
            }
        }
    }

    fun isEmulationRunning(): Boolean = emulationRunning

    fun isPassiveScanEnabledAndReady(): Boolean {
        return settingsRepository.isPassiveWifiScanEnabled() && hasScanPrerequisites()
    }

    fun stopForBatterySaving() {
        runOnMain { stopScanner() }
    }

    fun startBackgroundService() {
        if (!isPassiveScanEnabledAndReady()) return
        try {
            PassiveWifiScanService.start(appContext)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to start passive Wi-Fi scan foreground service", e)
        }
    }

    fun stopBackgroundService() {
        appContext.stopService(Intent(appContext, PassiveWifiScanService::class.java))
    }

    private fun updateState() {
        val shouldRun = emulationRunning &&
            settingsRepository.isPassiveWifiScanEnabled() &&
            hasScanPrerequisites()

        if (shouldRun) {
            startScanner()
        } else {
            stopScanner()
        }
    }

    private fun startScanner() {
        if (isStarted) return
        if (wifiManager == null) return

        isStarted = true
        registerScanReceiver()

        MelonEmulator.nativeSetPassiveWifiScanEnabled(true)
        nativePassiveScanEnabled = true
        ingestScanResults()

        handler.removeCallbacks(scanRunnable)
        handler.post(scanRunnable)
    }

    private fun stopScanner() {
        isStarted = false
        handler.removeCallbacks(scanRunnable)

        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(scanReceiver)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Wi-Fi scan receiver was not registered", e)
            }
            receiverRegistered = false
        }

        if (nativePassiveScanEnabled) {
            MelonEmulator.nativeSetPassiveWifiScanEnabled(false)
            nativePassiveScanEnabled = false
        }
        MelonEmulator.nativeUpdateScannedAPs(
            emptyArray<ByteArray>(),
            emptyArray<String>(),
            IntArray(0),
            IntArray(0),
            BooleanArray(0),
        )
    }

    private fun registerScanReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        ContextCompat.registerReceiver(
            appContext,
            scanReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun ingestScanResults() {
        if (!isStarted) return
        val manager = wifiManager ?: return
        if (!hasScanPrerequisites()) {
            updateState()
            return
        }

        val results = try {
            @Suppress("DEPRECATION")
            manager.scanResults
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing permission to read Wi-Fi scan results", e)
            return
        }

        val includeNon24Ghz = settingsRepository.shouldIncludeNon24GhzWifi()
        val aps = mapScanResults(results, includeNon24Ghz)

        MelonEmulator.nativeUpdateScannedAPs(
            aps.map { it.bssid }.toTypedArray(),
            aps.map { it.ssid }.toTypedArray(),
            aps.map { it.channel }.toIntArray(),
            aps.map { it.rssi }.toIntArray(),
            aps.map { it.encrypted }.toBooleanArray(),
        )
    }

    @Suppress("DEPRECATION")
    private fun mapScanResults(results: List<ScanResult>, includeNon24Ghz: Boolean): List<ScannedAPData> {
        val apsByBssid = LinkedHashMap<String, ScannedAPData>()

        for (result in results) {
            val bssid = WifiScanMapper.parseBssid(result.BSSID) ?: continue
            val channel = WifiScanMapper.frequencyToChannel(result.frequency, includeNon24Ghz, bssid) ?: continue

            val ssid = WifiScanMapper.truncateSsidTo32Bytes(extractSsid(result))
            val rssi = result.level.coerceIn(-128, 127)
            val encrypted = WifiScanMapper.isEncrypted(result.capabilities)
            val ap = ScannedAPData(bssid, ssid, channel, rssi, encrypted)

            val key = result.BSSID ?: bssid.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
            val existing = apsByBssid[key]
            if (existing == null || ap.rssi > existing.rssi) {
                apsByBssid[key] = ap
            }
        }

        return apsByBssid.values.toList()
    }

    @Suppress("DEPRECATION")
    private fun extractSsid(scanResult: ScanResult): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ssidBytes = scanResult.wifiSsid?.bytes
            if (ssidBytes != null && ssidBytes.isNotEmpty()) {
                val ssid = String(ssidBytes, Charsets.UTF_8)
                if (ssid != "<unknown ssid>") {
                    return ssid
                }
            }
        }
        return scanResult.SSID ?: ""
    }

    private fun hasScanPrerequisites(): Boolean {
        if (wifiManager == null) return false

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        val locationManager = appContext.getSystemService(LocationManager::class.java) ?: return false
        return LocationManagerCompat.isLocationEnabled(locationManager)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post { block() }
        }
    }
}
