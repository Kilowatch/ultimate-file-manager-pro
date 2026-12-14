package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkPermissionManagerTest {

    @Test
    fun extractHost_handlesUrlsAndRawHosts() {
        assertEquals("192.168.1.50", LocalNetworkPermissionManager.extractHost("https://192.168.1.50:5006/dav/"))
        assertEquals("my-nas.local", LocalNetworkPermissionManager.extractHost("http://my-nas.local/webdav"))
        assertEquals("localhost", LocalNetworkPermissionManager.extractHost("http://localhost:8080/"))
        assertEquals("10.0.0.15", LocalNetworkPermissionManager.extractHost("10.0.0.15"))
        assertEquals("::1", LocalNetworkPermissionManager.extractHost("http://[::1]:8080"))
    }

    @Test
    fun isLocalOrLanHost_identifiesLanVsPublicAndLoopback() {
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("http://192.168.1.50:5006/dav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("https://10.0.0.5/webdav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("http://172.16.10.2/dav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("https://nas.local/remote.php/dav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("http://fileserver/dav"))

        assertFalse(LocalNetworkPermissionManager.isLocalOrLanHost("http://localhost:8080/"))
        assertFalse(LocalNetworkPermissionManager.isLocalOrLanHost("http://127.0.0.1:8080/"))
        assertFalse(LocalNetworkPermissionManager.isLocalOrLanHost("https://cloud.example.com/remote.php/dav"))
        assertFalse(LocalNetworkPermissionManager.isLocalOrLanHost("https://8.8.8.8/dav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("http://[fe80::1]:5006/dav"))
        assertTrue(LocalNetworkPermissionManager.isLocalOrLanHost("http://[fd00::10]/dav"))
    }

    @Test
    fun isLoopbackAddress_handlesUrlsAndBareHosts() {
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("localhost"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("http://127.0.0.1:8080/dav"))
        assertTrue(LocalNetworkPermissionManager.isLoopbackAddress("http://[::1]:8080"))
        assertFalse(LocalNetworkPermissionManager.isLoopbackAddress("http://192.168.1.50:5006"))
    }
}
