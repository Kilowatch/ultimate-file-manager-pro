package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import za.kilowatch.ultimatefilemanager.settings.TvBackgroundServerPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
import za.kilowatch.ultimatefilemanager.storage.LastLocationManager
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity
import za.kilowatch.ultimatefilemanager.tabs.StorageType
import za.kilowatch.ultimatefilemanager.tabs.TabModel
import za.kilowatch.ultimatefilemanager.tabs.TabSessionManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class TvConnectionFallbackTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        PairingManager.resetForTesting()
        context.getSharedPreferences("UFM_Pairing_Prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("tabs_preferences", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("twin_window_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ufm_tv_server_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `validateAndPrune preserves tab backed by paired TV in PairingManager`() {
        val pm = PairingManager.getInstance(context)
        val tvDevice = PairedDevice(
            deviceId = "tv-bravia-7",
            name = "VML Bravia 7",
            lastIp = "192.168.1.99",
            lastPort = 8085,
            isConnected = true
        )
        pm.addOrUpdateDevice(tvDevice)

        val tvTab = TabModel(
            id = "tab-tv-1",
            title = "VML Bravia 7",
            storageType = StorageType.NETWORK,
            rootPath = "",
            currentPath = "",
            storageLabel = "VML Bravia 7",
            shareId = "tv-bravia-7"
        )

        val (validTabs, closedTabs) = TabSessionManager.validateAndPrune(context, listOf(tvTab))
        assertTrue("Expected no closed tabs", closedTabs.isEmpty())
        assertEquals(1, validTabs.size)
        assertEquals("tv-bravia-7", validTabs[0].shareId)
    }

    @Test
    fun `resolveStartIntentAsync falls back to Main Menu within timeout when last TV is unreachable`() = runBlocking {
        val pm = PairingManager.getInstance(context)
        val tvDevice = PairedDevice(
            deviceId = "tv-offline-1",
            name = "VML Bravia 7",
            lastIp = "127.0.0.1",
            lastPort = 18085,
            isConnected = true,
            manuallyDisconnected = false
        )
        pm.addOrUpdateDevice(tvDevice)

        context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE).edit()
            .putString("container_type", LastLocationManager.TYPE_NETWORK_BROWSER)
            .putString("net_paired_device_id", "tv-offline-1")
            .putString("net_storage_label", "VML Bravia 7")
            .commit()

        val intent = LastLocationManager.resolveStartIntentAsync(context, tvTimeoutMs = 450L)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(LastLocationManager.EXTRA_TV_UNREACHABLE_REDIRECT, false))
    }

    @Test
    fun `resolveStartIntentAsync sets Pane 2 reset extra when Twin Window Pane 2 TV is unreachable`() = runBlocking {
        val pm = PairingManager.getInstance(context)
        pm.addOrUpdateDevice(
            PairedDevice(
                deviceId = "tv-offline-2",
                name = "LEAP-S1",
                lastIp = "127.0.0.1",
                lastPort = 18086,
                isConnected = true,
                manuallyDisconnected = false
            )
        )

        TwinWindowPreferenceManager.savePane2Selection(context, "network", shareId = "tv-offline-2")
        context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE).edit()
            .putString("container_type", LastLocationManager.TYPE_TWIN_WINDOW)
            .commit()

        val intent = LastLocationManager.resolveStartIntentAsync(context, tvTimeoutMs = 450L)
        assertEquals(TwinWindowActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(LastLocationManager.EXTRA_RESET_UNREACHABLE_TV_PANE2, false))
    }

    @Test
    fun `TvBackgroundServerPreferenceManager defaults to enabled and persists battery prompt dismissed`() {
        assertTrue(TvBackgroundServerPreferenceManager.isEnabled(context))
        TvBackgroundServerPreferenceManager.setEnabled(context, false)
        assertFalse(TvBackgroundServerPreferenceManager.isEnabled(context))

        assertFalse(TvBackgroundServerPreferenceManager.isBatteryPromptDismissed(context))
        TvBackgroundServerPreferenceManager.setBatteryPromptDismissed(context, true)
        assertTrue(TvBackgroundServerPreferenceManager.isBatteryPromptDismissed(context))
    }
}
