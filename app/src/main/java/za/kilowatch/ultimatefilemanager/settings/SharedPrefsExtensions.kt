package za.kilowatch.ultimatefilemanager.settings

import android.content.SharedPreferences

/**
 * Safely reads a [Float] preference, recovering from type mismatches (such as an [Int] written
 * by an older backup restore when a whole-number float serialized without a fractional part).
 *
 * When a [ClassCastException] occurs, inspects the raw stored value:
 * - [Number]: converted via [Number.toFloat] (if finite)
 * - [String]: parsed via [String.toFloatOrNull] (if finite)
 * - Anything else or non-finite values: falls back to [defaultValue]
 *
 * When [min] and [max] are both provided, the value is clamped to `[min, max]` before repairing
 * the stored entry in place via [onRepair] (or `edit().putFloat(key, repaired).apply()` if omitted).
 *
 * Intentionally free of `android.util.Log` so plain-JUnit tests can exercise it directly.
 */
internal fun SharedPreferences.getFloatSafely(
    key: String,
    defaultValue: Float,
    min: Float? = null,
    max: Float? = null,
    onRepair: ((Float) -> Unit)? = null
): Float {
    fun clamp(value: Float): Float {
        var result = if (value.isFinite()) value else defaultValue
        if (min != null) result = result.coerceAtLeast(min)
        if (max != null) result = result.coerceAtMost(max)
        return result
    }

    val raw: Float = try {
        getFloat(key, defaultValue)
    } catch (_: ClassCastException) {
        val coerced = when (val value = all[key]) {
            is Number -> value.toFloat()
            is String -> value.toFloatOrNull() ?: defaultValue
            else -> defaultValue
        }
        val repaired = clamp(coerced)
        if (onRepair != null) {
            onRepair(repaired)
        } else {
            edit().putFloat(key, repaired).apply()
        }
        repaired
    }
    return clamp(raw)
}
