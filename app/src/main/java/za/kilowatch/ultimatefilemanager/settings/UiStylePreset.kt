package za.kilowatch.ultimatefilemanager.settings

/**
 * Pure-Kotlin representation of the mobile top-level UI style preset.
 *
 * Kept intentionally free of Android framework / Log imports so it can be
 * exercised directly by plain-JUnit tests without `isReturnDefaultValues`.
 */
enum class UiStylePreset(val prefValue: String) {
    DEFAULT("default"),
    GLASSMORPHISM("glassmorphism"),
    MATERIAL_DESIGN("material_design");

    companion object {
        /**
         * Safely parses a persisted or imported style value, falling back to
         * [DEFAULT] for null, blank, or unknown/future values.
         */
        fun fromPrefValue(raw: String?): UiStylePreset {
            if (raw.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.prefValue == raw.trim() } ?: DEFAULT
        }

        /**
         * Parses an optional imported style value (e.g. from a Theme Pack).
         * Returns `null` when the field is absent, blank, or unrecognized so
         * callers can leave the user's existing UI style unchanged.
         */
        fun fromImportedValue(raw: String?): UiStylePreset? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull { it.prefValue == raw.trim() }
        }
    }
}
