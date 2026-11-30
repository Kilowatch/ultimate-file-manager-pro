package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkAndNfsRegressionTest {

    // ── LocalNetworkPermissionManager ─────────────────────────────────────────

    @Test
    fun isLoopbackAddress_recognizesLocalhostAndIpv6Loopback() {
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("localhost"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("LOCALHOST"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("127.0.0.1"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("::1"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("0:0:0:0:0:0:0:1"))
    }

    @Test
    fun isLoopbackAddress_rejectsLanAndBlankHosts() {
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress(null))
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress(""))
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress("192.168.1.50"))
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress("10.0.0.12"))
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress("nas.local"))
    }

    // ── NetworkInterfaceUtils ─────────────────────────────────────────────────

    @Test
    fun isEligibleLanInterfaceName_excludesCellularVpnAndVirtual() {
        assertTrue(NetworkInterfaceUtils.isEligibleLanInterfaceName("wlan0"))
        assertTrue(NetworkInterfaceUtils.isEligibleLanInterfaceName("eth0"))
        assertTrue(NetworkInterfaceUtils.isEligibleLanInterfaceName("en0"))
        assertTrue(NetworkInterfaceUtils.isEligibleLanInterfaceName("rndis0"))

        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("rmnet_data0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("rmnet0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("ccmni0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("clat4"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("v4-rmnet_data1"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("tun0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("p2p-wlan0-0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("dummy0"))
        assertFalse(NetworkInterfaceUtils.isEligibleLanInterfaceName("lo"))
    }

    @Test
    fun interfacePriority_ranksEthernetAndWifiFirst() {
        assertTrue(
            NetworkInterfaceUtils.interfacePriority("eth0") <
                NetworkInterfaceUtils.interfacePriority("wlan0")
        )
        assertTrue(
            NetworkInterfaceUtils.interfacePriority("wlan0") <
                NetworkInterfaceUtils.interfacePriority("rndis0")
        )
    }

    // ── LibNfsClient Windows 11 NFS path & URL handling ───────────────────────

    @Test
    fun normalizePath_handlesWindowsBackslashesAndTrailingSlash() {
        assertEquals("/C/Media", LibNfsClient.normalizePath("C\\Media\\"))
        assertEquals("/C:/My Share", LibNfsClient.normalizePath("/C:/My Share/"))
        assertEquals("/", LibNfsClient.normalizePath("/"))
    }

    @Test
    fun stripExportPrefix_preventsExportDoublingOnWindowsExports() {
        val share = NetworkShare(
            name = "Win11 NFS",
            type = ShareType.NFS,
            host = "192.168.1.100",
            remotePath = "/C/My Share"
        )
        assertEquals("/", LibNfsClient.stripExportPrefix(share, "/C/My Share"))
        assertEquals("/Docs/report.pdf", LibNfsClient.stripExportPrefix(share, "/C/My Share/Docs/report.pdf"))
        assertEquals("/Docs/report.pdf", LibNfsClient.stripExportPrefix(share, "/Docs/report.pdf"))
    }

    @Test
    fun buildNfsUrl_percentEncodesSpacesAndIncludesMountportWhenForced() {
        val share = NetworkShare(
            name = "Win11 NFS",
            type = ShareType.NFS,
            host = "192.168.1.100",
            remotePath = "/C:/My Documents",
            nfsVersion = 3
        )
        val url = LibNfsClient.buildNfsUrl(share, forceMountPort = 1058)
        assertEquals(
            "nfs://192.168.1.100/C:/My%20Documents?version=3&timeo=100&mountport=1058",
            url
        )
    }
}
