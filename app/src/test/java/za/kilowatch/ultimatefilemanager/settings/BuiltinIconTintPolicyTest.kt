package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.R

class BuiltinIconTintPolicyTest {

    @Test
    fun zeroResId_returnsFalse() {
        assertFalse(BuiltinIconTintPolicy.shouldTintBuiltinIcon(0))
    }

    @Test
    fun semanticAndMultiColorIcons_returnFalse() {
        for (resId in BuiltinIconTintPolicy.NON_TINTED_BUILTIN_ICONS) {
            assertFalse(
                "Expected non-tinted icon $resId to return false",
                BuiltinIconTintPolicy.shouldTintBuiltinIcon(resId)
            )
        }
        assertFalse(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_shield_check))
        assertFalse(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_status_error))
        assertFalse(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_ribbon_medal))
    }

    @Test
    fun monochromeBuiltinIcons_returnTrue() {
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_folder))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_file_pdf))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_audio))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_play))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_settings))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_delete))
        assertTrue(BuiltinIconTintPolicy.shouldTintBuiltinIcon(R.drawable.ic_compress_image))
    }
}
