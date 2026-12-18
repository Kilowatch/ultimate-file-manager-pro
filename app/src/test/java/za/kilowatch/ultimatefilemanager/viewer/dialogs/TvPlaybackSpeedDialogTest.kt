package za.kilowatch.ultimatefilemanager.viewer.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

class TvPlaybackSpeedDialogTest {

    @Test
    fun `TvPlaybackSpeedDialog is a public top-level class with public no-arg constructor`() {
        val clazz = TvPlaybackSpeedDialog::class.java
        assertTrue("Dialog must be public", Modifier.isPublic(clazz.modifiers))
        assertFalse("Dialog must not be anonymous", clazz.isAnonymousClass)
        assertFalse("Dialog must not be local", clazz.isLocalClass)
        assertFalse("Dialog must not be a non-static member class", clazz.isMemberClass)
        assertTrue(
            "Dialog must extend BasePlayerPanelDialog",
            BasePlayerPanelDialog::class.java.isAssignableFrom(clazz)
        )
        val noArgCtor = clazz.getConstructor()
        assertTrue("No-arg constructor must be public", Modifier.isPublic(noArgCtor.modifiers))
    }

    @Test
    fun `presets and tag match expected TV speed picker configuration`() {
        assertEquals("TvSpeedPicker", TvPlaybackSpeedDialog.TAG)
        assertEquals(
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f),
            TvPlaybackSpeedDialog.PRESETS
        )
    }

    @Test
    fun `anonymous fragment guard detects defect and passes on UFMPlayerActivity`() {
        val defectSample = """
            if (isTv) {
                object : za.kilowatch.ultimatefilemanager.viewer.dialogs.BasePlayerPanelDialog() {
                    override fun panelTitle(): String = "Speed"
                }.show(supportFragmentManager, "TvSpeedPicker")
            }
        """.trimIndent()
        assertTrue(
            "Guard must fail/detect anonymous BasePlayerPanelDialog subclass",
            containsAnonymousFragmentSubclass(defectSample)
        )

        val playerActivityFile = listOf(
            File("src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt"),
            File("app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt")
        ).firstOrNull { it.exists() }

        val resolvedFile = requireNotNull(playerActivityFile) {
            "UFMPlayerActivity.kt must be locatable from test working dir"
        }
        val source = resolvedFile.readText()
        assertFalse(
            "UFMPlayerActivity.kt must not contain anonymous Fragment/DialogFragment subclasses",
            containsAnonymousFragmentSubclass(source)
        )
    }

    private fun containsAnonymousFragmentSubclass(source: String): Boolean {
        val pattern = Regex(
            """object\s*:\s*[A-Za-z0-9_.]*(DialogFragment|BasePlayerPanelDialog|BottomSheetDialogFragment|Fragment)\b"""
        )
        return pattern.containsMatchIn(source)
    }
}
