package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType

class PlayerPreferencesManagerEngineTest {

    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var context: Context

    @Before
    fun setUp() {
        PlayerPreferencesManager.setMpvSessionFallback(false)
        prefs = InMemorySharedPreferences()
        context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
    }

    @After
    fun tearDown() {
        PlayerPreferencesManager.setMpvSessionFallback(false)
    }

    @Test
    fun unsetPreference_defaultsToMpvProWhenAvailable() {
        assertEquals(
            VideoEngineType.MPV_PRO,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    @Test
    fun unsetPreference_fallsBackToStandardWhenUnavailable() {
        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = false)
        )
    }

    @Test
    fun legacyAutoPreference_resolvesToMpvProWhenAvailable() {
        prefs.edit()
            .putString(PlayerPreferencesManager.KEY_VIDEO_ENGINE_TYPE, "auto")
            .apply()

        assertEquals(
            VideoEngineType.MPV_PRO,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    @Test
    fun explicitStandardPreference_isRespectedEvenWhenMpvAvailable() {
        PlayerPreferencesManager.setVideoEngineType(context, VideoEngineType.STANDARD)

        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    @Test
    fun unsupportedDevice_forcesStandardEvenWhenMpvAvailable() {
        PlayerPreferencesManager.setMpvDeviceSupport(
            context,
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
        )

        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    @Test
    fun openGlFallbackFlag_defaultsFalseAndPersists() {
        assertFalse(PlayerPreferencesManager.isMpvOpenGlFallbackRequired(context))

        PlayerPreferencesManager.setMpvOpenGlFallbackRequired(context, true)
        assertTrue(PlayerPreferencesManager.isMpvOpenGlFallbackRequired(context))

        PlayerPreferencesManager.setMpvOpenGlFallbackRequired(context, false)
        assertFalse(PlayerPreferencesManager.isMpvOpenGlFallbackRequired(context))
    }

    @Test
    fun v2UnsupportedFlag_autoHealsOnV3Upgrade() {
        prefs.edit()
            .putInt(
                PlayerPreferencesManager.KEY_MPV_DEVICE_SUPPORT,
                PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
            )
            .putBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true)
            .putInt(PlayerPreferencesManager.KEY_MPV_SUPPORT_VERSION, 2)
            .apply()

        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN,
            PlayerPreferencesManager.getMpvDeviceSupport(
                context,
                currentSdkInt = 36,
                currentAppVersion = 100
            )
        )
        assertFalse(prefs.getBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true))
        assertEquals(
            PlayerPreferencesManager.CURRENT_MPV_SUPPORT_VERSION,
            prefs.getInt(PlayerPreferencesManager.KEY_MPV_SUPPORT_VERSION, 0)
        )
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
    }

    @Test
    fun unsupportedFlag_autoHealsWhenSdkOrAppVersionChanges() {
        PlayerPreferencesManager.setMpvDeviceSupport(
            context,
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED,
            currentSdkInt = 36,
            currentAppVersion = 100
        )

        // Unchanged SDK & app version -> stays UNSUPPORTED
        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED,
            PlayerPreferencesManager.getMpvDeviceSupport(
                context,
                currentSdkInt = 36,
                currentAppVersion = 100
            )
        )

        // SDK upgrade -> auto-heals to UNKNOWN
        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN,
            PlayerPreferencesManager.getMpvDeviceSupport(
                context,
                currentSdkInt = 37,
                currentAppVersion = 100
            )
        )
        assertFalse(prefs.getBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true))

        // Re-mark unsupported at SDK 36 / appVersion 100
        PlayerPreferencesManager.setMpvDeviceSupport(
            context,
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED,
            currentSdkInt = 36,
            currentAppVersion = 100
        )

        // App update -> auto-heals to UNKNOWN
        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN,
            PlayerPreferencesManager.getMpvDeviceSupport(
                context,
                currentSdkInt = 36,
                currentAppVersion = 101
            )
        )
        assertFalse(prefs.getBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true))
    }

    @Test
    fun sessionFallback_usesStandardWithoutPersistingUnsupported() {
        PlayerPreferencesManager.setVideoEngineType(context, VideoEngineType.MPV_PRO)

        PlayerPreferencesManager.setMpvSessionFallback(true, "rc=-1")
        assertTrue(PlayerPreferencesManager.isMpvSessionFallbackActive())
        assertEquals("rc=-1", PlayerPreferencesManager.lastMpvSessionFallbackReason)
        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        assertEquals(
            VideoEngineType.MPV_PRO.value,
            prefs.getString(PlayerPreferencesManager.KEY_VIDEO_ENGINE_TYPE, null)
        )

        PlayerPreferencesManager.setMpvSessionFallback(false)
        assertFalse(PlayerPreferencesManager.isMpvSessionFallbackActive())
        assertEquals(
            VideoEngineType.MPV_PRO,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    @Test
    fun resetMpvDeviceSupport_clearsPersistedAndSessionLockout() {
        PlayerPreferencesManager.setMpvDeviceSupport(
            context,
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
        )
        PlayerPreferencesManager.setMpvOpenGlFallbackRequired(context, true)
        PlayerPreferencesManager.setMpvSessionFallback(true, "probe_failed")

        assertTrue(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        assertTrue(PlayerPreferencesManager.isMpvOpenGlFallbackRequired(context))
        assertTrue(PlayerPreferencesManager.isMpvSessionFallbackActive())

        PlayerPreferencesManager.resetMpvDeviceSupport(context)

        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN,
            PlayerPreferencesManager.getMpvDeviceSupport(context)
        )
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        assertFalse(prefs.getBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true))
        assertFalse(PlayerPreferencesManager.isMpvOpenGlFallbackRequired(context))
        assertFalse(PlayerPreferencesManager.isMpvSessionFallbackActive())
    }

    @Test
    fun autoHeal_restoresMpvProEffectiveEngineAndPersistedEngineIgnoresSessionFallback() {
        val currentAppVer = za.kilowatch.ultimatefilemanager.BuildConfig.VERSION_CODE
        // Simulate auto-disable on SDK 36 / current appVersion (which also wrote STANDARD)
        PlayerPreferencesManager.setMpvDeviceSupport(
            context,
            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED,
            currentSdkInt = 36,
            currentAppVersion = currentAppVer
        )
        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )

        // Upgrade OS to SDK 37 -> auto-heal clears auto-disabled STANDARD so MPV Pro is restored
        assertEquals(
            PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN,
            PlayerPreferencesManager.getMpvDeviceSupport(context, currentSdkInt = 37, currentAppVersion = currentAppVer)
        )
        assertEquals(
            VideoEngineType.MPV_PRO,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )

        // During transient session fallback, persisted preference still reports MPV_PRO
        PlayerPreferencesManager.setMpvSessionFallback(true, "mpv_initialize rc=-1")
        assertEquals(VideoEngineType.MPV_PRO, PlayerPreferencesManager.getPersistedVideoEngineType(context))
        assertEquals(
            VideoEngineType.STANDARD,
            PlayerPreferencesManager.getEffectiveVideoEngineType(context, mpvAvailable = true)
        )
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {}
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
