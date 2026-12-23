package me.magnum.melonds.common.wifi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiScanMapperTest {

    @Test
    fun parseBssidParsesColonSeparatedAddress() {
        val bssid = WifiScanMapper.parseBssid("AA:BB:CC:DD:EE:FF")!!
        assertArrayEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte()), bssid)
    }

    @Test
    fun parseBssidParsesLowerCaseAndDashSeparatedAddress() {
        val bssid = WifiScanMapper.parseBssid("01-23-45-67-89-ab")!!
        assertArrayEquals(byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xAB.toByte()), bssid)
    }

    @Test
    fun parseBssidRejectsMalformedAddresses() {
        assertNull(WifiScanMapper.parseBssid(null))
        assertNull(WifiScanMapper.parseBssid(""))
        assertNull(WifiScanMapper.parseBssid("AA:BB:CC:DD:EE"))
        assertNull(WifiScanMapper.parseBssid("AA:BB:CC:DD:EE:FF:00"))
        assertNull(WifiScanMapper.parseBssid("GG:BB:CC:DD:EE:FF"))
        assertNull(WifiScanMapper.parseBssid("A:BB:CC:DD:EE:FF"))
    }

    @Test
    fun frequencyToChannelMaps2Point4GhzExactly() {
        val bssid = ByteArray(6)
        assertEquals(1, WifiScanMapper.frequencyToChannel(2412, false, bssid))
        assertEquals(6, WifiScanMapper.frequencyToChannel(2437, false, bssid))
        assertEquals(11, WifiScanMapper.frequencyToChannel(2462, false, bssid))
        assertEquals(13, WifiScanMapper.frequencyToChannel(2472, false, bssid))
        assertEquals(13, WifiScanMapper.frequencyToChannel(2484, false, bssid))
    }

    @Test
    fun frequencyToChannelIgnores5And6GhzByDefault() {
        val bssid = byteArrayOf(0, 0, 0, 0, 0, 0x2A)
        assertNull(WifiScanMapper.frequencyToChannel(5180, false, bssid))
        assertNull(WifiScanMapper.frequencyToChannel(6135, false, bssid))
    }

    @Test
    fun frequencyToChannelRemaps5And6GhzDeterministically() {
        val bssid = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0xFF.toByte())
        // 0xFF % 11 + 1 = 3
        assertEquals(3, WifiScanMapper.frequencyToChannel(5180, true, bssid))
        assertEquals(3, WifiScanMapper.frequencyToChannel(6135, true, bssid))
        assertEquals(3, WifiScanMapper.frequencyToChannel(5955, true, bssid))
        assertEquals(6, WifiScanMapper.frequencyToChannel(5180, true, byteArrayOf(0, 0, 0, 0, 0, 0x05)))
        assertNull(WifiScanMapper.frequencyToChannel(5180, true, null))
    }

    @Test
    fun isEncryptedDetectsCommonSecurityMarkers() {
        assertTrue(WifiScanMapper.isEncrypted("[WPA2-PSK-CCMP][WPA-PSK-TKIP][ESS]"))
        assertTrue(WifiScanMapper.isEncrypted("[WPA3-SAE-CCMP][ESS]"))
        assertTrue(WifiScanMapper.isEncrypted("[WEP][ESS]"))
        assertTrue(WifiScanMapper.isEncrypted("[wpa2-psk][ess]"))
        assertFalse(WifiScanMapper.isEncrypted("[ESS]"))
        assertFalse(WifiScanMapper.isEncrypted(""))
        assertFalse(WifiScanMapper.isEncrypted(null))
    }

    @Test
    fun truncateSsidTo32BytesPreservesShortSsidsAndCutsLongOnes() {
        val shortSsid = "Home Wi-Fi"
        assertEquals(shortSsid, WifiScanMapper.truncateSsidTo32Bytes(shortSsid))

        val longSsid = "A".repeat(40)
        val truncated = WifiScanMapper.truncateSsidTo32Bytes(longSsid)
        assertEquals(32, truncated.toByteArray(Charsets.UTF_8).size)
        assertEquals("A".repeat(32), truncated)
    }

    @Test
    fun truncateSsidDoesNotSplitMultiByteCharacter() {
        val ssid = "A".repeat(31) + "é"
        val truncated = WifiScanMapper.truncateSsidTo32Bytes(ssid)
        assertEquals("A".repeat(31), truncated)
    }
}
