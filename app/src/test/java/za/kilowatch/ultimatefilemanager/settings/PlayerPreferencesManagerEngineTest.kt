package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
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
        prefs = InMemorySharedPreferences()
        context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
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
