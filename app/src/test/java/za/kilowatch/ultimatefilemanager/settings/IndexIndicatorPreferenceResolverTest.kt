package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JUnit tests verifying the backwards-compatible defaulting contract for
 * [IndexIndicatorPreferenceManager.resolveDefault].
 */
class IndexIndicatorPreferenceResolverTest {

    @Test
    fun freshInstall_defaultsToDisabled() {
        assertFalse(
            IndexIndicatorPreferenceManager.resolveDefault(
                hasStoredValue = false,
                storedValue = false,
                isOnboardingComplete = false
            )
        )
    }

    @Test
    fun upgradeFromPreviousVersion_defaultsToEnabled() {
        assertTrue(
            IndexIndicatorPreferenceManager.resolveDefault(
                hasStoredValue = false,
                storedValue = false,
                isOnboardingComplete = true
            )
        )
    }

    @Test
    fun explicitDisabledPreference_overridesUpgradeDefault() {
        assertFalse(
            IndexIndicatorPreferenceManager.resolveDefault(
                hasStoredValue = true,
                storedValue = false,
                isOnboardingComplete = true
            )
        )
    }

    @Test
    fun explicitEnabledPreference_overridesFreshInstallDefault() {
        assertTrue(
            IndexIndicatorPreferenceManager.resolveDefault(
                hasStoredValue = true,
                storedValue = true,
                isOnboardingComplete = false
            )
        )
    }
}
