package za.kilowatch.ultimatefilemanager.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [getFloatSafely] and [SettingsBackupManager.applyBackupPrefEntry].
 *
 * Covers the ClassCastException crash reported on 2.3.4-FOSS (code 330) when a whole-number
 * float preference (e.g. `subtitle_custom_text_size = 1.0f`) is stored as an [Int].
 */
class SharedPrefsFloatSafetyTest {

    private class FakeSharedPreferences(
        initial: Map<String, Any?> = emptyMap()
    ) : SharedPreferences {
        val data: MutableMap<String, Any?> = initial.toMutableMap()
        var applyCount: Int = 0
        var commitCount: Int = 0

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            when (val v = data[key]) {
                null -> defValue
                is String -> v
                else -> throw ClassCastException("${v::class.java.name} cannot be cast to String")
            }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String?, defValue: Int): Int =
            when (val v = data[key]) {
                null -> defValue
                is Int -> v
                else -> throw ClassCastException("${v::class.java.name} cannot be cast to Int")
            }

        override fun getLong(key: String?, defValue: Long): Long =
            when (val v = data[key]) {
                null -> defValue
                is Long -> v
                else -> throw ClassCastException("${v::class.java.name} cannot be cast to Long")
            }

        override fun getFloat(key: String?, defValue: Float): Float =
            when (val v = data[key]) {
                null -> defValue
                is Float -> v
                else -> throw ClassCastException("${v::class.java.name} cannot be cast to Float")
            }

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            when (val v = data[key]) {
                null -> defValue
                is Boolean -> v
                else -> throw ClassCastException("${v::class.java.name} cannot be cast to Boolean")
            }

        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = FakeEditor(this)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
    }

    private class FakeEditor(
        private val prefs: FakeSharedPreferences
    ) : SharedPreferences.Editor {
        private val pending: MutableMap<String, Any?> = mutableMapOf()
        private val removals: MutableSet<String?> = mutableSetOf()
        private var clearAll: Boolean = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            pending[key!!] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            pending[key!!] = values
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            pending[key!!] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            pending[key!!] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            pending[key!!] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            pending[key!!] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            removals.add(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
        }

        private fun flush() {
            if (clearAll) prefs.data.clear()
            for (k in removals) prefs.data.remove(k)
            for ((k, v) in pending) prefs.data[k] = v
        }

        override fun commit(): Boolean {
            flush()
            prefs.commitCount++
            return true
        }

        override fun apply() {
            flush()
            prefs.applyCount++
        }
    }

    @Test
    fun getFloatSafely_readsNormalFloatWithoutRepair() {
        val prefs = FakeSharedPreferences(mapOf("subtitle_custom_text_size" to 1.25f))
        val value = prefs.getFloatSafely("subtitle_custom_text_size", 1.0f, 0.5f, 2.0f)
        assertEquals(1.25f, value, 0.0001f)
        assertEquals(0, prefs.applyCount)
        assertTrue(prefs.data["subtitle_custom_text_size"] is Float)
    }

    @Test
    fun getFloatSafely_recoversIntegerAndRepairsInPlace() {
        val prefs = FakeSharedPreferences(mapOf("subtitle_custom_text_size" to 1))
        val value = prefs.getFloatSafely("subtitle_custom_text_size", 1.0f, 0.5f, 2.0f)
        assertEquals(1.0f, value, 0.0001f)
        assertEquals(1, prefs.applyCount)
        assertTrue(prefs.data["subtitle_custom_text_size"] is Float)
        assertEquals(1.0f, prefs.data["subtitle_custom_text_size"])
    }

    @Test
    fun getFloatSafely_recoversLongAndNumericString() {
        val prefs = FakeSharedPreferences(mapOf("a" to 2L, "b" to "1.5"))
        assertEquals(2.0f, prefs.getFloatSafely("a", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertEquals(1.5f, prefs.getFloatSafely("b", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertTrue(prefs.data["a"] is Float)
        assertTrue(prefs.data["b"] is Float)
    }

    @Test
    fun getFloatSafely_clampsOutOfRangeIntegerBeforeRepair() {
        val prefs = FakeSharedPreferences(mapOf("subtitle_custom_text_size" to 5))
        val value = prefs.getFloatSafely("subtitle_custom_text_size", 1.0f, 0.5f, 2.0f)
        assertEquals(2.0f, value, 0.0001f)
        assertEquals(2.0f, prefs.data["subtitle_custom_text_size"])
    }

    @Test
    fun getFloatSafely_clampsSingleSidedMinOrMax() {
        val prefs = FakeSharedPreferences(mapOf("low" to 0, "high" to 10))
        assertEquals(0.5f, prefs.getFloatSafely("low", 1.0f, min = 0.5f), 0.0001f)
        assertEquals(2.0f, prefs.getFloatSafely("high", 1.0f, max = 2.0f), 0.0001f)
    }

    @Test
    fun getFloatSafely_fallsBackToDefaultForMalformedOrNonFiniteValues() {
        val prefs = FakeSharedPreferences(
            mapOf(
                "str" to "not-a-number",
                "bool" to true,
                "nan" to Float.NaN,
                "inf" to Float.POSITIVE_INFINITY
            )
        )
        assertEquals(1.0f, prefs.getFloatSafely("str", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertEquals(1.0f, prefs.getFloatSafely("bool", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertEquals(1.0f, prefs.getFloatSafely("nan", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertEquals(1.0f, prefs.getFloatSafely("inf", 1.0f, 0.5f, 2.0f), 0.0001f)
        assertEquals(1.0f, prefs.data["str"])
        assertEquals(1.0f, prefs.data["bool"])
    }

    @Test
    fun getFloatSafely_usesCustomOnRepairInsteadOfApply() {
        val prefs = FakeSharedPreferences(mapOf("horizontal_split_ratio" to 5))
        var repairedValue: Float? = null
        val value = prefs.getFloatSafely(
            "horizontal_split_ratio",
            0.5f,
            min = 0.10f,
            max = 0.90f,
            onRepair = { repairedValue = it }
        )
        assertEquals(0.90f, value, 0.0001f)
        assertEquals(0.90f, repairedValue)
        assertEquals(0, prefs.applyCount)
    }

    @Test
    fun applyBackupPrefEntry_writesNumbersAsFloatForKnownFloatKeys() {
        val prefs = FakeSharedPreferences()
        val editor = prefs.edit()
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            PlayerPreferencesManager.PREFS_NAME,
            PlayerPreferencesManager.KEY_SUBTITLE_CUSTOM_TEXT_SIZE,
            1
        )
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            PlayerPreferencesManager.PREFS_NAME,
            PlayerPreferencesManager.KEY_HOLD_SPEED_MULTIPLIER,
            2L
        )
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            TwinWindowPreferenceManager.PREFS_NAME,
            TwinWindowPreferenceManager.KEY_HORIZONTAL_SPLIT_RATIO,
            0.65
        )
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            TwinWindowPreferenceManager.PREFS_NAME,
            TwinWindowPreferenceManager.KEY_VERTICAL_SPLIT_RATIO,
            0.4f
        )
        editor.commit()

        assertTrue(prefs.data[PlayerPreferencesManager.KEY_SUBTITLE_CUSTOM_TEXT_SIZE] is Float)
        assertEquals(1.0f, prefs.data[PlayerPreferencesManager.KEY_SUBTITLE_CUSTOM_TEXT_SIZE])
        assertTrue(prefs.data[PlayerPreferencesManager.KEY_HOLD_SPEED_MULTIPLIER] is Float)
        assertEquals(2.0f, prefs.data[PlayerPreferencesManager.KEY_HOLD_SPEED_MULTIPLIER])
        assertTrue(prefs.data[TwinWindowPreferenceManager.KEY_HORIZONTAL_SPLIT_RATIO] is Float)
        assertEquals(0.65f, prefs.data[TwinWindowPreferenceManager.KEY_HORIZONTAL_SPLIT_RATIO])
        assertTrue(prefs.data[TwinWindowPreferenceManager.KEY_VERTICAL_SPLIT_RATIO] is Float)
        assertEquals(0.4f, prefs.data[TwinWindowPreferenceManager.KEY_VERTICAL_SPLIT_RATIO])
    }

    @Test
    fun applyBackupPrefEntry_skipsMalformedAndNonFiniteFloatKeys() {
        val prefs = FakeSharedPreferences()
        val editor = prefs.edit()
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            PlayerPreferencesManager.PREFS_NAME,
            PlayerPreferencesManager.KEY_SUBTITLE_CUSTOM_TEXT_SIZE,
            "bad"
        )
        SettingsBackupManager.applyBackupPrefEntry(
            editor,
            PlayerPreferencesManager.PREFS_NAME,
            PlayerPreferencesManager.KEY_HOLD_SPEED_MULTIPLIER,
            Double.NaN
        )
        editor.commit()

        assertFalse(prefs.data.containsKey(PlayerPreferencesManager.KEY_SUBTITLE_CUSTOM_TEXT_SIZE))
        assertNull(prefs.data[PlayerPreferencesManager.KEY_HOLD_SPEED_MULTIPLIER])
    }

    @Test
    fun applyBackupPrefEntry_preservesNonFloatKeyTypes() {
        val prefs = FakeSharedPreferences()
        val editor = prefs.edit()
        SettingsBackupManager.applyBackupPrefEntry(editor, PlayerPreferencesManager.PREFS_NAME, "skip_length", 10)
        SettingsBackupManager.applyBackupPrefEntry(editor, PlayerPreferencesManager.PREFS_NAME, "auto_play", true)
        SettingsBackupManager.applyBackupPrefEntry(editor, PlayerPreferencesManager.PREFS_NAME, "label", "ok")
        SettingsBackupManager.applyBackupPrefEntry(editor, PlayerPreferencesManager.PREFS_NAME, "ratio_other", 1.5f)
        editor.commit()

        assertEquals(10, prefs.data["skip_length"])
        assertEquals(true, prefs.data["auto_play"])
        assertEquals("ok", prefs.data["label"])
        assertEquals(1.5f, prefs.data["ratio_other"])
    }
}
