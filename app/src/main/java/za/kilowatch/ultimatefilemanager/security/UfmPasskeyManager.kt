package za.kilowatch.ultimatefilemanager.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Manages the user's remembered in-place encryption passkey using [EncryptedSharedPreferences]
 * backed by the Android Keystore [MasterKey].
 *
 * Never registered in `SettingsBackupManager` and never logged.
 */
object UfmPasskeyManager {

    const val MIN_PASSPHRASE_LENGTH = 4

    private const val PREFS_NAME = "ufm_passkey_prefs"
    private const val KEY_PASSPHRASE_ENC = "key_passphrase_enc"
    private const val KEY_PASSPHRASE_HASH = "key_passphrase_hash"

    private const val PBKDF2_ITERATIONS = 260_000
    private const val PBKDF2_KEY_BITS = 256
    private const val SALT_BYTES = 16

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    private fun getPrefs(context: Context): SharedPreferences? {
        cachedPrefs?.let { return it }
        return synchronized(this) {
            cachedPrefs?.let { return it }
            val appCtx = context.applicationContext
            try {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                val prefs = EncryptedSharedPreferences.create(
                    appCtx,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
                cachedPrefs = prefs
                prefs
            } catch (_: Exception) {
                null
            }
        }
    }

    fun isValidLength(passphrase: CharArray): Boolean = passphrase.size >= MIN_PASSPHRASE_LENGTH

    fun hasPasskey(context: Context): Boolean {
        val prefs = getPrefs(context) ?: return false
        return !prefs.getString(KEY_PASSPHRASE_ENC, null).isNullOrEmpty() &&
            !prefs.getString(KEY_PASSPHRASE_HASH, null).isNullOrEmpty()
    }

    /**
     * Returns a copy of the remembered passkey as a [CharArray], or `null` if none is saved.
     * Caller should zero out the returned array after use.
     */
    fun getPasskey(context: Context): CharArray? {
        val prefs = getPrefs(context) ?: return null
        val stored = prefs.getString(KEY_PASSPHRASE_ENC, null) ?: return null
        if (stored.isEmpty()) return null
        return stored.toCharArray()
    }

    /**
     * Saves [passphrase] securely (encrypted at rest) and stores its PBKDF2 hash for verification.
     */
    fun setPasskey(context: Context, passphrase: CharArray): Boolean {
        if (!isValidLength(passphrase)) return false
        val prefs = getPrefs(context) ?: return false
        val hashRecord = hashPassphrase(passphrase)
        val rawString = String(passphrase)
        return prefs.edit()
            .putString(KEY_PASSPHRASE_ENC, rawString)
            .putString(KEY_PASSPHRASE_HASH, hashRecord)
            .commit()
    }

    /**
     * Verifies [candidate] against the stored PBKDF2 hash in constant time.
     */
    fun verifyPasskey(context: Context, candidate: CharArray): Boolean {
        if (candidate.isEmpty()) return false
        val prefs = getPrefs(context) ?: return false
        val storedRecord = prefs.getString(KEY_PASSPHRASE_HASH, null) ?: return false
        return verifyHashRecord(candidate, storedRecord)
    }

    /**
     * Replaces the saved passkey only if [currentPassphrase] matches the stored passkey
     * and [newPassphrase] meets [MIN_PASSPHRASE_LENGTH].
     */
    fun replacePasskey(
        context: Context,
        currentPassphrase: CharArray,
        newPassphrase: CharArray
    ): Boolean {
        if (!isValidLength(newPassphrase)) return false
        if (!verifyPasskey(context, currentPassphrase)) return false
        return setPasskey(context, newPassphrase)
    }

    /**
     * Removes the saved passkey only if [currentPassphrase] matches the stored passkey.
     */
    fun removePasskey(context: Context, currentPassphrase: CharArray): Boolean {
        if (!verifyPasskey(context, currentPassphrase)) return false
        val prefs = getPrefs(context) ?: return false
        return prefs.edit()
            .remove(KEY_PASSPHRASE_ENC)
            .remove(KEY_PASSPHRASE_HASH)
            .commit()
    }

    internal fun setPrefsForTest(prefs: SharedPreferences?) {
        synchronized(this) {
            cachedPrefs = prefs
        }
    }

    private fun hashPassphrase(passphrase: CharArray): String {
        val salt = ByteArray(SALT_BYTES).apply { SecureRandom().nextBytes(this) }
        val hash = pbkdf2(passphrase, salt, PBKDF2_ITERATIONS)
        return try {
            "$PBKDF2_ITERATIONS:${salt.toHex()}:${hash.toHex()}"
        } finally {
            hash.fill(0)
        }
    }

    private fun verifyHashRecord(candidate: CharArray, storedRecord: String): Boolean {
        val parts = storedRecord.split(':')
        if (parts.size != 3) return false
        val iterations = parts[0].toIntOrNull() ?: return false
        val salt = parts[1].hexToBytes() ?: return false
        val expectedHash = parts[2].hexToBytes() ?: return false
        val actualHash = pbkdf2(candidate, salt, iterations)
        return try {
            MessageDigest.isEqual(expectedHash, actualHash)
        } finally {
            actualHash.fill(0)
        }
    }

    private fun pbkdf2(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, PBKDF2_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0) return null
        return try {
            ByteArray(length / 2) { i ->
                substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (_: NumberFormatException) {
            null
        }
    }
}
