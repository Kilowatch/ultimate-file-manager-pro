package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSaveHelperTest {

    @Test
    fun nonConflictingCopyNameIncrementsCleanly() {
        val existing = mutableSetOf("photo_edited.jpg", "photo_edited_2.jpg")
        val first = ImageSaveLogic.resolveNonConflictingCopyName("vacation", "png") { it in existing }
        assertEquals("vacation_edited.png", first)

        val third = ImageSaveLogic.resolveNonConflictingCopyName("photo", "jpg") { it in existing }
        assertEquals("photo_edited_3.jpg", third)
    }

    @Test
    fun heicSupportedPreservesFormatAndAllowsReplace() {
        val cap = ImageSaveLogic.evaluateSaveCapability(
            sourceExt = "heic",
            heicEncodingSupported = true,
            isRemoteOrReadOnly = false
        )
        assertEquals("heic", cap.targetExtension)
        assertTrue(cap.isHeicSource)
        assertFalse(cap.isHeicFallbackToJpg)
        assertTrue(cap.canReplaceOriginal)
    }

    @Test
    fun heicUnsupportedFallsBackToJpgAndDisablesReplace() {
        val cap = ImageSaveLogic.evaluateSaveCapability(
            sourceExt = "HEIC",
            heicEncodingSupported = false,
            isRemoteOrReadOnly = false
        )
        assertEquals("jpg", cap.targetExtension)
        assertTrue(cap.isHeicSource)
        assertTrue(cap.isHeicFallbackToJpg)
        assertFalse(cap.canReplaceOriginal)
    }

    @Test
    fun remoteOrReadOnlyDisablesReplace() {
        val cap = ImageSaveLogic.evaluateSaveCapability(
            sourceExt = "jpg",
            heicEncodingSupported = true,
            isRemoteOrReadOnly = true
        )
        assertEquals("jpg", cap.targetExtension)
        assertFalse(cap.canReplaceOriginal)
    }
}
