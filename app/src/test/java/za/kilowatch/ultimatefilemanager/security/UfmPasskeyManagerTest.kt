package za.kilowatch.ultimatefilemanager.security

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UfmPasskeyManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val store = mutableMapOf<String, Any?>()
        val editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) store[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) store.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { store.clear() }
            override fun commit(): Boolean = true
            override fun apply() {}
        }
        val prefs = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = store
            override fun getString(key: String?, defValue: String?): String? = store[key] as? String ?: defValue
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
            override fun getInt(key: String?, defValue: Int): Int = defValue
            override fun getLong(key: String?, defValue: Long): Long = defValue
            override fun getFloat(key: String?, defValue: Float): Float = defValue
            override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
            override fun contains(key: String?): Boolean = store.containsKey(key)
            override fun edit(): SharedPreferences.Editor = editor
            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
        context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
        }
        UfmPasskeyManager.setPrefsForTest(prefs)
    }

    @After
    fun tearDown() {
        UfmPasskeyManager.setPrefsForTest(null)
    }

    @Test
    fun minLengthValidation() {
        assertFalse(UfmPasskeyManager.isValidLength("123".toCharArray()))
        assertTrue(UfmPasskeyManager.isValidLength("1234".toCharArray()))
        assertFalse(UfmPasskeyManager.setPasskey(context, "abc".toCharArray()))
        assertFalse(UfmPasskeyManager.hasPasskey(context))
    }

    @Test
    fun setVerifyReplaceAndRemovePasskey() {
        val initial = "pass1234".toCharArray()
        assertTrue(UfmPasskeyManager.setPasskey(context, initial))
        assertTrue(UfmPasskeyManager.hasPasskey(context))
        assertArrayEquals(initial, UfmPasskeyManager.getPasskey(context))
        assertTrue(UfmPasskeyManager.verifyPasskey(context, "pass1234".toCharArray()))
        assertFalse(UfmPasskeyManager.verifyPasskey(context, "wrong".toCharArray()))

        assertFalse(
            UfmPasskeyManager.replacePasskey(
                context,
                currentPassphrase = "wrong".toCharArray(),
                newPassphrase = "newpass56".toCharArray()
            )
        )
        assertTrue(
            UfmPasskeyManager.replacePasskey(
                context,
                currentPassphrase = "pass1234".toCharArray(),
                newPassphrase = "newpass56".toCharArray()
            )
        )
        assertTrue(UfmPasskeyManager.verifyPasskey(context, "newpass56".toCharArray()))
        assertFalse(UfmPasskeyManager.verifyPasskey(context, "pass1234".toCharArray()))

        assertFalse(UfmPasskeyManager.removePasskey(context, "pass1234".toCharArray()))
        assertTrue(UfmPasskeyManager.removePasskey(context, "newpass56".toCharArray()))
        assertFalse(UfmPasskeyManager.hasPasskey(context))
        assertNull(UfmPasskeyManager.getPasskey(context))
    }

    @Test
    fun emptyCandidateDoesNotThrowAndReturnsFalse() {
        assertTrue(UfmPasskeyManager.setPasskey(context, "pass1234".toCharArray()))
        assertFalse(UfmPasskeyManager.verifyPasskey(context, CharArray(0)))
        assertFalse(UfmPasskeyManager.replacePasskey(context, CharArray(0), "newpass56".toCharArray()))
        assertFalse(UfmPasskeyManager.removePasskey(context, CharArray(0)))
        assertTrue(UfmPasskeyManager.hasPasskey(context))
    }
}
