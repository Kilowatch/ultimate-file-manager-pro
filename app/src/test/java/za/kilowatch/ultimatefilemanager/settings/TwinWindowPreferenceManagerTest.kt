package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class TwinWindowPreferenceManagerTest {

    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var context: Context

    @Before
    fun setUp() {
        prefs = InMemorySharedPreferences()
        context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        TwinWindowPreferenceManager.clearSplitRatioCacheForTest()
    }

    @Test
    fun `getSplitRatio defaults to 0_5 for both horizontal and vertical`() {
        assertEquals(0.5f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
        assertEquals(0.5f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = true), 0.0001f)
    }

    @Test
    fun `setSplitRatio persists horizontal and vertical ratios independently`() {
        TwinWindowPreferenceManager.setSplitRatio(context, isVertical = false, ratio = 0.32f)
        TwinWindowPreferenceManager.setSplitRatio(context, isVertical = true, ratio = 0.74f)

        // Immediate read-after-write via in-memory cache
        assertEquals(0.32f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
        assertEquals(0.74f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = true), 0.0001f)

        // Verify persisted to SharedPreferences by background writer
        waitForPersistedRatio(key = "horizontal_split_ratio", expected = 0.32f)
        waitForPersistedRatio(key = "vertical_split_ratio", expected = 0.74f)
        TwinWindowPreferenceManager.clearSplitRatioCacheForTest()
        assertEquals(0.32f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
        assertEquals(0.74f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = true), 0.0001f)
    }

    @Test
    fun `setSplitRatio clamps out of bounds and non-finite values`() {
        TwinWindowPreferenceManager.setSplitRatio(context, isVertical = false, ratio = 0.01f)
        TwinWindowPreferenceManager.setSplitRatio(context, isVertical = true, ratio = 0.99f)
        assertEquals(0.10f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
        assertEquals(0.90f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = true), 0.0001f)

        TwinWindowPreferenceManager.setSplitRatio(context, isVertical = false, ratio = Float.NaN)
        assertEquals(0.50f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
    }

    @Test
    fun `getSplitRatio handles corrupted non-float prefs safely`() {
        prefs.edit().putString("horizontal_split_ratio", "invalid").commit()
        assertEquals(0.50f, TwinWindowPreferenceManager.getSplitRatio(context, isVertical = false), 0.0001f)
    }

    private fun waitForPersistedRatio(key: String, expected: Float) {
        val deadline = System.currentTimeMillis() + 2000L
        while (System.currentTimeMillis() < deadline) {
            if (prefs.contains(key) && kotlin.math.abs(prefs.getFloat(key, -1f) - expected) < 0.0001f) {
                return
            }
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for $key to persist $expected")
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = ConcurrentHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int =
            if (data.containsKey(key)) data[key] as Int else defValue
        override fun getLong(key: String?, defValue: Long): Long =
            if (data.containsKey(key)) data[key] as Long else defValue
        override fun getFloat(key: String?, defValue: Float): Float =
            if (data.containsKey(key)) data[key] as Float else defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (data.containsKey(key)) data[key] as Boolean else defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = HashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                if (clearAll) data.clear()
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }
}
