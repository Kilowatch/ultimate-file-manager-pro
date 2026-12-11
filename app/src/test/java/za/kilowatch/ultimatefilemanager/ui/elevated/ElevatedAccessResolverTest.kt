package za.kilowatch.ultimatefilemanager.ui.elevated

import android.graphics.drawable.Drawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers [ElevatedAccessResolver]'s decision table.
 *
 * Every case here is a rule the screen is allowed to assert to the user, so the ones that matter
 * most are the ones asserting the resolver *declines* to speak: a manager on a channel UFM is not
 * bound to must come back [ServiceState.UNKNOWN] rather than a plausible-looking guess.
 *
 * Pure JVM — [ElevatedAccessProbe] is the only seam, and the fake below never returns an icon, so
 * nothing here touches a real Android object.
 */
class ElevatedAccessResolverTest {

    private class FakeProbe(
        private val installedPackages: Set<String> = emptySet(),
        private val bound: Boolean = false,
        private val authorized: Boolean = false,
        private val channel: ActiveChannel = ActiveChannel.SHIZUKU,
        private val localAdbSupported: Boolean = false,
        private val localAdbPaired: Boolean = false,
        private val localAdbConnected: Boolean = false,
        private val localAdbPairingActive: Boolean = false,
        private val localAdbEnabled: Boolean = true
    ) : ElevatedAccessProbe {
        var launcherIconQueries = 0
            private set

        override fun isInstalled(packageName: String) = packageName in installedPackages

        override fun launcherIcon(packageName: String): Drawable? {
            launcherIconQueries++
            return null
        }

        override fun isServiceBound() = bound

        override fun isAuthorized() = authorized

        override fun activeChannel() = channel

        override fun supportsLocalAdb() = localAdbSupported

        override fun isLocalAdbPaired() = localAdbPaired

        override fun isLocalAdbConnected() = localAdbConnected

        override fun isLocalAdbPairingActive() = localAdbPairingActive

        override fun isLocalAdbEnabled() = localAdbEnabled
    }

    private val porter = ElevatedManager.PORTER.packageName
    private val shizuku = ElevatedManager.SHIZUKU.packageName
    private val shevery = ElevatedManager.SHEVERY.packageName

    private fun ElevatedAccessUiState.stateOf(manager: ElevatedManager): ServiceState =
        managers.first { it.manager == manager }.serviceState

    private fun ElevatedAccessUiState.entry(manager: ElevatedManager): ManagerState =
        managers.first { it.manager == manager }

    // ── Ordering and presence ────────────────────────────────────────────────

    @Test
    fun `ufm builtin is declared first and is the recommended manager`() {
        assertEquals(ElevatedManager.UFM_BUILTIN, ElevatedManager.entries.first())
        assertTrue(ElevatedManager.UFM_BUILTIN.isRecommended)
        assertFalse(ElevatedManager.PORTER.isRecommended)
    }

    @Test
    fun `shevery is last and only ufm builtin is recommended`() {
        assertEquals(ElevatedManager.SHEVERY, ElevatedManager.entries.last())
        assertFalse(ElevatedManager.PORTER.isRecommended)
        assertFalse(ElevatedManager.SHIZUKU.isRecommended)
        assertFalse(ElevatedManager.SHEVERY.isRecommended)
    }

    @Test
    fun `ufm builtin is hidden on api below 30 when local adb is unsupported`() {
        val state = ElevatedAccessResolver(FakeProbe(localAdbSupported = false)).resolve()

        assertEquals(
            listOf(ElevatedManager.PORTER, ElevatedManager.SHIZUKU, ElevatedManager.SHEVERY),
            state.managers.map { it.manager }
        )
        assertFalse(state.loading)
        assertTrue(state.managers.all { it.serviceState == ServiceState.NOT_INSTALLED })
        assertTrue(state.managers.none { it.installed })
    }

    @Test
    fun `ufm builtin appears first on api 30+ and transitions through pairing states`() {
        val notPaired = ElevatedAccessResolver(FakeProbe(localAdbSupported = true)).resolve()
        assertEquals(ElevatedManager.UFM_BUILTIN, notPaired.managers.first().manager)
        assertEquals(ServiceState.NOT_PAIRED, notPaired.stateOf(ElevatedManager.UFM_BUILTIN))

        val searching = ElevatedAccessResolver(
            FakeProbe(localAdbSupported = true, localAdbPairingActive = true)
        ).resolve()
        assertEquals(ServiceState.SEARCHING_PAIRING, searching.stateOf(ElevatedManager.UFM_BUILTIN))

        val wirelessOff = ElevatedAccessResolver(
            FakeProbe(localAdbSupported = true, localAdbPaired = true, localAdbConnected = false)
        ).resolve()
        assertEquals(ServiceState.NOT_RUNNING, wirelessOff.stateOf(ElevatedManager.UFM_BUILTIN))

        val connected = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = true,
                authorized = true,
                channel = ActiveChannel.PORTER,
                localAdbSupported = true,
                localAdbPaired = true,
                localAdbConnected = true,
                localAdbEnabled = true
            )
        ).resolve()
        assertEquals(ServiceState.CONNECTED, connected.stateOf(ElevatedManager.UFM_BUILTIN))
        assertTrue(connected.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)
        assertFalse(connected.entry(ElevatedManager.PORTER).isActiveBackend)
        assertFalse(connected.waitingForPorter)
    }

    @Test
    fun `disabled ufm builtin falls back to porter and does not claim connected`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = true,
                authorized = true,
                channel = ActiveChannel.PORTER,
                localAdbSupported = true,
                localAdbPaired = true,
                localAdbConnected = true,
                localAdbEnabled = false
            )
        ).resolve()

        assertEquals(ServiceState.DISABLED, state.stateOf(ElevatedManager.UFM_BUILTIN))
        assertFalse(state.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)
        assertEquals(ServiceState.CONNECTED, state.stateOf(ElevatedManager.PORTER))
        assertTrue(state.entry(ElevatedManager.PORTER).isActiveBackend)
    }

    @Test
    fun `tv direct local adb transitions cleanly through connecting, denied, connected, and reboot states`() {
        // Initial TV state (including pre-Android 11 TV where localAdbSupported = true)
        val initial = ElevatedAccessResolver(
            FakeProbe(installedPackages = setOf(porter), channel = ActiveChannel.PORTER, localAdbSupported = true)
        ).resolve()
        assertEquals(ServiceState.NOT_PAIRED, initial.stateOf(ElevatedManager.UFM_BUILTIN))
        assertFalse(initial.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)

        // Waiting for TV "Allow debugging?" prompt
        val awaitingApproval = ElevatedAccessResolver(
            FakeProbe(localAdbSupported = true, localAdbPairingActive = true)
        ).resolve()
        assertEquals(ServiceState.SEARCHING_PAIRING, awaitingApproval.stateOf(ElevatedManager.UFM_BUILTIN))
        assertFalse(awaitingApproval.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)

        // Approved on TV -> connected and suppresses waitingForPorter even if Porter is stopped
        val connected = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = false,
                channel = ActiveChannel.PORTER,
                localAdbSupported = true,
                localAdbPaired = true,
                localAdbConnected = true,
                localAdbEnabled = true
            )
        ).resolve()
        assertEquals(ServiceState.CONNECTED, connected.stateOf(ElevatedManager.UFM_BUILTIN))
        assertTrue(connected.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)
        assertFalse(connected.waitingForPorter)

        // After TV reboot (daemon stopped, ADB debugging off) -> NOT_RUNNING (ready to reconnect without PIN)
        val afterReboot = ElevatedAccessResolver(
            FakeProbe(
                localAdbSupported = true,
                localAdbPaired = true,
                localAdbConnected = false,
                localAdbEnabled = true
            )
        ).resolve()
        assertEquals(ServiceState.NOT_RUNNING, afterReboot.stateOf(ElevatedManager.UFM_BUILTIN))
        assertFalse(afterReboot.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)
    }

    @Test
    fun `loading state lists all managers in order before detection`() {
        val state = ElevatedAccessUiState.loading(includeBuiltIn = true)

        assertTrue(state.loading)
        assertEquals(ElevatedManager.entries.toList(), state.managers.map { it.manager })
        assertFalse(state.waitingForPorter)

        val legacyLoading = ElevatedAccessUiState.loading(includeBuiltIn = false)
        assertEquals(
            listOf(ElevatedManager.PORTER, ElevatedManager.SHIZUKU, ElevatedManager.SHEVERY),
            legacyLoading.managers.map { it.manager }
        )
    }

    @Test
    fun `launcher icon is only read for installed managers`() {
        val probe = FakeProbe(installedPackages = setOf(porter))
        ElevatedAccessResolver(probe).resolve()

        // Reading an icon for an uninstalled package throws NameNotFoundException in production;
        // the count asserts the resolver never asks.
        assertEquals(1, probe.launcherIconQueries)
    }

    // ── Porter on its own channel ────────────────────────────────────────────

    @Test
    fun `installed porter with no service reports not running and holds the selection`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter, shizuku),
                bound = false,
                channel = ActiveChannel.PORTER
            )
        ).resolve()

        assertEquals(ServiceState.NOT_RUNNING, state.stateOf(ElevatedManager.PORTER))
        assertTrue(state.entry(ElevatedManager.PORTER).isActiveBackend)
        // An installed Porter pins the SDK to Porter's channel, so Shizuku genuinely cannot take
        // over. Explaining that is the whole reason this flag exists.
        assertTrue(state.waitingForPorter)
    }

    @Test
    fun `porter service running but unauthorized offers authorization`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = true,
                authorized = false,
                channel = ActiveChannel.PORTER
            )
        ).resolve()

        assertEquals(ServiceState.RUNNING_UNAUTHORIZED, state.stateOf(ElevatedManager.PORTER))
        assertFalse(state.waitingForPorter)
    }

    @Test
    fun `porter connected stops waiting`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = true,
                authorized = true,
                channel = ActiveChannel.PORTER
            )
        ).resolve()

        assertEquals(ServiceState.CONNECTED, state.stateOf(ElevatedManager.PORTER))
        assertFalse(state.waitingForPorter)
    }

    @Test
    fun `porter downloaded but not yet installed does not hold the selection`() {
        // Waiting is a claim about an installed-but-stopped Porter. Absent the install, the SDK is
        // on the Shizuku channel and nothing is being held up.
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(shizuku),
                bound = true,
                authorized = true,
                channel = ActiveChannel.SHIZUKU
            )
        ).resolve()

        assertEquals(ServiceState.NOT_INSTALLED, state.stateOf(ElevatedManager.PORTER))
        assertFalse(state.waitingForPorter)
    }

    // ── The shared Shizuku / Shevery channel ─────────────────────────────────

    @Test
    fun `porter installed keeps shizuku and shevery unobservable`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter, shizuku, shevery),
                bound = true,
                authorized = true,
                channel = ActiveChannel.PORTER
            )
        ).resolve()

        // The SDK is reading Porter's channel, so it has no view of either manager's daemon.
        assertEquals(ServiceState.UNKNOWN, state.stateOf(ElevatedManager.SHIZUKU))
        assertEquals(ServiceState.UNKNOWN, state.stateOf(ElevatedManager.SHEVERY))
        assertFalse(state.entry(ElevatedManager.SHIZUKU).isActiveBackend)
        assertFalse(state.entry(ElevatedManager.SHEVERY).isActiveBackend)
    }

    @Test
    fun `with porter absent the installed shizuku manager reports the channel state`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(shizuku),
                bound = true,
                authorized = true,
                channel = ActiveChannel.SHIZUKU
            )
        ).resolve()

        assertEquals(ServiceState.CONNECTED, state.stateOf(ElevatedManager.SHIZUKU))
        assertTrue(state.entry(ElevatedManager.SHIZUKU).isActiveBackend)
        // Not installed, so it is reported as such rather than as an unobservable state.
        assertEquals(ServiceState.NOT_INSTALLED, state.stateOf(ElevatedManager.SHEVERY))
        assertFalse(state.waitingForPorter)
    }

    @Test
    fun `shizuku and shevery installed together both report the shared channel state`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(shizuku, shevery),
                bound = true,
                authorized = true,
                channel = ActiveChannel.SHIZUKU
            )
        ).resolve()

        // Documents a deliberate decision, not an oversight: the two are indistinguishable from the
        // client side, so both cards report the channel they share. Each card's action opens the app
        // that card names, so the user is never sent to the other manager.
        assertEquals(ServiceState.CONNECTED, state.stateOf(ElevatedManager.SHIZUKU))
        assertEquals(ServiceState.CONNECTED, state.stateOf(ElevatedManager.SHEVERY))
    }

    @Test
    fun `unbound shared channel reports not running for both`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(shizuku, shevery),
                bound = false,
                channel = ActiveChannel.SHIZUKU
            )
        ).resolve()

        assertEquals(ServiceState.NOT_RUNNING, state.stateOf(ElevatedManager.SHIZUKU))
        assertEquals(ServiceState.NOT_RUNNING, state.stateOf(ElevatedManager.SHEVERY))
    }

    // ── The authorization guard ──────────────────────────────────────────────

    @Test
    fun `authorization is never claimed while the service is unbound`() {
        // checkSelfPermission() throws IllegalStateException when unattached, so the resolver must
        // not consult it. A probe that reports granted while unbound must still yield NOT_RUNNING.
        val state = ElevatedAccessResolver(
            FakeProbe(
                installedPackages = setOf(porter),
                bound = false,
                authorized = true,
                channel = ActiveChannel.PORTER
            )
        ).resolve()

        assertEquals(ServiceState.NOT_RUNNING, state.stateOf(ElevatedManager.PORTER))
    }

    @Test
    fun `an uninstalled manager is never marked as the active backend`() {
        // The active channel names Porter, but Porter is absent — so no card may claim it is live.
        val state = ElevatedAccessResolver(
            FakeProbe(installedPackages = emptySet(), channel = ActiveChannel.PORTER)
        ).resolve()

        assertTrue(state.managers.none { it.isActiveBackend })
        assertEquals(ServiceState.NOT_INSTALLED, state.stateOf(ElevatedManager.PORTER))
    }

    @Test
    fun `built-in paired but disabled reports DISABLED and is not active backend`() {
        val state = ElevatedAccessResolver(
            FakeProbe(
                localAdbSupported = true,
                localAdbPaired = true,
                localAdbConnected = true,
                localAdbEnabled = false
            )
        ).resolve()

        assertEquals(ServiceState.DISABLED, state.stateOf(ElevatedManager.UFM_BUILTIN))
        assertFalse(state.entry(ElevatedManager.UFM_BUILTIN).isActiveBackend)
    }
}
