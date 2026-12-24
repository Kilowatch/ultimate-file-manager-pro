package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static manifest-resolution regression test ensuring every explicit internal Activity
 * launched from [SettingsActivity] is declared in `app/src/main/AndroidManifest.xml`
 * and is not stripped via `tools:node="remove"` in `app/src/foss/AndroidManifest.xml`.
 */
class SettingsManifestResolutionTest {

    private fun resolveAppDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return when {
            File(cwd, "src/main/AndroidManifest.xml").exists() -> cwd
            File(cwd, "app/src/main/AndroidManifest.xml").exists() -> File(cwd, "app")
            else -> error("Could not locate app/ module directory from ${cwd.absolutePath}")
        }
    }

    private fun extractLaunchedActivitySimpleNames(settingsSource: String): Set<String> {
        val regex = Regex("""([A-Za-z0-9_]+Activity)::class\.java""")
        return regex.findAll(settingsSource).map { it.groupValues[1] }.toSet()
    }

    private fun extractDeclaredActivitySimpleNames(manifestXml: String): Set<String> {
        val activityTagRegex = Regex("""<activity\b[^>]*>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val nameAttrRegex = Regex("""android:name\s*=\s*"([^"]+)"""")
        val removeNodeRegex = Regex("""tools:node\s*=\s*"remove"""")
        val declared = mutableSetOf<String>()
        for (match in activityTagRegex.findAll(manifestXml)) {
            val tag = match.value
            if (removeNodeRegex.containsMatchIn(tag)) continue
            val name = nameAttrRegex.find(tag)?.groupValues?.get(1) ?: continue
            declared += name.substringAfterLast('.')
        }
        return declared
    }

    private fun extractRemovedActivitySimpleNames(manifestXml: String): Set<String> {
        val activityTagRegex = Regex("""<activity\b[^>]*>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val nameAttrRegex = Regex("""android:name\s*=\s*"([^"]+)"""")
        val removeNodeRegex = Regex("""tools:node\s*=\s*"remove"""")
        val removed = mutableSetOf<String>()
        for (match in activityTagRegex.findAll(manifestXml)) {
            val tag = match.value
            if (!removeNodeRegex.containsMatchIn(tag)) continue
            val name = nameAttrRegex.find(tag)?.groupValues?.get(1) ?: continue
            removed += name.substringAfterLast('.')
        }
        return removed
    }

    private fun findUnresolvedActivities(
        launched: Set<String>,
        declaredInMain: Set<String>,
        removedInFlavour: Set<String>
    ): Set<String> {
        return launched.filterTo(linkedSetOf()) { name ->
            name !in declaredInMain || name in removedInFlavour
        }
    }

    @Test
    fun allSettingsActivityTargets_areDeclaredInMainManifestAndNotRemovedInFoss() {
        val appDir = resolveAppDir()
        val settingsFile = File(
            appDir,
            "src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt"
        )
        val mainManifestFile = File(appDir, "src/main/AndroidManifest.xml")
        val fossManifestFile = File(appDir, "src/foss/AndroidManifest.xml")

        assertTrue("SettingsActivity.kt must exist", settingsFile.exists())
        assertTrue("main AndroidManifest.xml must exist", mainManifestFile.exists())
        assertTrue("foss AndroidManifest.xml must exist", fossManifestFile.exists())

        val launched = extractLaunchedActivitySimpleNames(settingsFile.readText())
        val declaredInMain = extractDeclaredActivitySimpleNames(mainManifestFile.readText())
        val removedInFoss = extractRemovedActivitySimpleNames(fossManifestFile.readText())

        assertTrue("Expected SettingsActivity to launch at least 20 activities", launched.size >= 20)

        val unresolved = findUnresolvedActivities(launched, declaredInMain, removedInFoss)
        assertEquals(
            "SettingsActivity launches activities missing from main manifest or removed in FOSS: $unresolved",
            emptySet<String>(),
            unresolved
        )
    }

    @Test
    fun findUnresolvedActivities_detectsUndeclaredOrRemovedActivity() {
        val declaredInMain = setOf("SettingsActivity", "ThemeActivity", "RemovedInFossActivity")
        val removedInFoss = setOf("RemovedInFossActivity")
        val launched = setOf("ThemeActivity", "AiSettingsActivity", "RemovedInFossActivity")

        val unresolved = findUnresolvedActivities(launched, declaredInMain, removedInFoss)

        assertEquals(setOf("AiSettingsActivity", "RemovedInFossActivity"), unresolved)
    }
}
