package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UiStylePresetTest {

    @Test
    fun fromPrefValue_parsesKnownValues() {
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue("default"))
        assertEquals(UiStylePreset.GLASSMORPHISM, UiStylePreset.fromPrefValue("glassmorphism"))
        assertEquals(UiStylePreset.MATERIAL_DESIGN, UiStylePreset.fromPrefValue("material_design"))
    }

    @Test
    fun fromPrefValue_trimsWhitespace() {
        assertEquals(UiStylePreset.GLASSMORPHISM, UiStylePreset.fromPrefValue("  glassmorphism  "))
        assertEquals(UiStylePreset.MATERIAL_DESIGN, UiStylePreset.fromPrefValue("\tmaterial_design\n"))
    }

    @Test
    fun fromPrefValue_fallsBackToDefaultForNullBlankOrUnknown() {
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue(null))
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue(""))
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue("   "))
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue("future_style_v2"))
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromPrefValue("GLASSMORPHISM"))
    }

    @Test
    fun fromImportedValue_returnsNullForMissingOrUnknown() {
        assertNull(UiStylePreset.fromImportedValue(null))
        assertNull(UiStylePreset.fromImportedValue(""))
        assertNull(UiStylePreset.fromImportedValue("   "))
        assertNull(UiStylePreset.fromImportedValue("unknown_preset"))
    }

    @Test
    fun fromImportedValue_parsesValidValues() {
        assertEquals(UiStylePreset.DEFAULT, UiStylePreset.fromImportedValue("default"))
        assertEquals(UiStylePreset.GLASSMORPHISM, UiStylePreset.fromImportedValue("glassmorphism"))
        assertEquals(UiStylePreset.MATERIAL_DESIGN, UiStylePreset.fromImportedValue("material_design"))
        assertEquals(UiStylePreset.MATERIAL_DESIGN, UiStylePreset.fromImportedValue("  material_design  "))
    }

    @Test
    fun prefValuesAreUniqueAndRoundTrip() {
        val values = UiStylePreset.entries.map { it.prefValue }
        assertEquals(values.size, values.toSet().size)
        for (preset in UiStylePreset.entries) {
            assertEquals(preset, UiStylePreset.fromPrefValue(preset.prefValue))
            assertEquals(preset, UiStylePreset.fromImportedValue(preset.prefValue))
        }
    }
}
