package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LocalAdbDiscoveryFilterTest {

    @Test
    fun `accepts loopback and local device interface addresses with normalization`() {
        val localIps = setOf("127.0.0.1", "192.168.1.42", "FE80::1234%wlan0")

        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("127.0.0.1", localIps))
        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("::1", localIps))
        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("0:0:0:0:0:0:0:1", localIps))
        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("  LOCALHOST  ", localIps))
        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("192.168.1.42", localIps))
        assertTrue(LocalAdbIpFilter.isLocalDeviceAddress("  fe80::1234%wlan0  ", localIps))
    }

    @Test
    fun `rejects foreign LAN addresses and blank hosts`() {
        val localIps = setOf("127.0.0.1", "192.168.1.42")

        assertFalse(LocalAdbIpFilter.isLocalDeviceAddress("192.168.1.99", localIps))
        assertFalse(LocalAdbIpFilter.isLocalDeviceAddress("10.0.0.5", localIps))
        assertFalse(LocalAdbIpFilter.isLocalDeviceAddress("", localIps))
        assertFalse(LocalAdbIpFilter.isLocalDeviceAddress("   ", localIps))
        assertFalse(LocalAdbIpFilter.isLocalDeviceAddress(null, localIps))
    }

    @Test
    fun `selectPreferredLocalAddress prefers local IPv4 over IPv6 and ignores remote hosts`() {
        val localIps = setOf("127.0.0.1", "192.168.1.42", "fe80::1234")
        val remote = InetAddress.getByName("192.168.1.99")
        val localV6 = InetAddress.getByName("fe80::1234")
        val localV4 = InetAddress.getByName("192.168.1.42")

        val chosen = LocalAdbIpFilter.selectPreferredLocalAddress(listOf(remote, localV6, localV4), localIps)
        assertEquals("192.168.1.42", chosen)
    }
}
