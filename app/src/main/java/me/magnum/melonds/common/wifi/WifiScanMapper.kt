package me.magnum.melonds.common.wifi

import java.util.Locale

/**
 * Pure mapping helpers used by [WifiHotspotScanner]. Keeping these free of Android framework
 * dependencies makes them straightforward to unit test.
 */
object WifiScanMapper {
    const val MAX_SSID_BYTES = 32

    private const val REMAPPED_CHANNEL_COUNT = 11

    /**
     * Parses a BSSID string such as `AA:BB:CC:DD:EE:FF` into its 6 raw bytes.
     * Returns `null` if the string is malformed.
     */
    fun parseBssid(bssid: String?): ByteArray? {
        if (bssid == null) return null

        val parts = bssid.trim().split(':', '-')
        if (parts.size != 6) return null

        val result = ByteArray(6)
        for (i in 0 until 6) {
            val part = parts[i]
            if (part.length != 2) return null

            val high = part[0].digitToIntOrNull(16) ?: return null
            val low = part[1].digitToIntOrNull(16) ?: return null
            result[i] = ((high shl 4) or low).toByte()
        }
        return result
    }

    /**
     * Converts a Wi-Fi frequency in MHz to a DS-compatible channel.
     *
     * 2.4 GHz networks map to their real channel (1-13). 5 GHz and 6 GHz networks are ignored
     * unless [includeNon24Ghz] is enabled, in which case they are deterministically remapped to a
     * channel in 1-11 using the last BSSID byte.
     */
    fun frequencyToChannel(frequencyMhz: Int, includeNon24Ghz: Boolean, bssid: ByteArray?): Int? {
        if (frequencyMhz in 2412..2472) {
            val delta = frequencyMhz - 2407
            if (delta % 5 == 0) {
                val channel = delta / 5
                if (channel in 1..13) return channel
            }
        }

        // Channel 14 (2484 MHz) is outside the DS-supported 1-13 range; keep it on 13.
        if (frequencyMhz == 2484) return 13

        val is5Ghz = frequencyMhz in 4900..5895
        val is6Ghz = frequencyMhz in 5925..7125
        if (!is5Ghz && !is6Ghz) return null
        if (!includeNon24Ghz) return null
        if (bssid == null || bssid.size != 6) return null

        return ((bssid[5].toInt() and 0xFF) % REMAPPED_CHANNEL_COUNT) + 1
    }

    /**
     * Determines whether a scan result's capabilities string indicates encryption.
     */
    fun isEncrypted(capabilities: String?): Boolean {
        val normalized = capabilities?.uppercase(Locale.US) ?: return false
        return normalized.contains("WEP") ||
            normalized.contains("WPA") ||
            normalized.contains("SAE")
    }

    /**
     * Truncates an SSID to at most 32 UTF-8 bytes without splitting a multi-byte character.
     */
    fun truncateSsidTo32Bytes(ssid: String): String {
        val bytes = ssid.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_SSID_BYTES) return ssid

        var end = MAX_SSID_BYTES
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return String(bytes, 0, end, Charsets.UTF_8)
    }
}
