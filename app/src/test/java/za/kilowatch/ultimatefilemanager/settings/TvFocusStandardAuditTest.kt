package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Plain-JUnit XML regression guard enforcing the Android TV Focus Highlight &
 * Unfocused Button Readability Standard across all TV layouts (`main` and `foss`).
 */
class TvFocusStandardAuditTest {

    private val yellowButtonDrawables = setOf(
        "@drawable/selector_tv_button",
        "@drawable/selector_tv_button_yellow",
        "@drawable/selector_tv_policy_button",
        "@drawable/bg_tv_button_selector"
    )

    private val forbiddenUnfocusedTextColors = setOf(
        "?attr/ufmFocusFillText",
        "@color/tv_button_focused_yellow_text",
        "@color/black",
        "@android:color/black",
        "@color/tv_text_secondary",
        "@color/tv_text_hint",
        "@color/mobile_text_secondary",
        "#000",
        "#000000",
        "#FF000000"
    )

    private val staticWhiteColors = setOf(
        "@color/white",
        "@android:color/white",
        "@color/tv_text_primary",
        "#FFF",
        "#FFFFFF",
        "#FFFFFFFF"
    )

    private val legacyBlueDrawables = setOf(
        "@drawable/selector_tv_button_blue",
        "@drawable/selector_tv_item_blue"
    )

    private fun resolveAppDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return if (File(cwd, "src/main/res/layout").isDirectory) cwd else File(cwd, "app")
    }

    private fun collectTvLayouts(): List<File> {
        val appDir = resolveAppDir()
        val roots = listOf(
            File(appDir, "src/main/res/layout"),
            File(appDir, "src/foss/res/layout")
        )
        return roots
            .filter { it.isDirectory }
            .flatMap { dir ->
                dir.listFiles { f -> f.isFile && f.name.endsWith(".xml") && f.name.contains("tv") }
                    ?.toList()
                    .orEmpty()
            }
            .sortedBy { it.path }
    }

    private fun parseElements(file: File): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val doc = factory.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("*")
        val result = ArrayList<Element>(nodes.length)
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element) result.add(node)
        }
        return result
    }

    @Test
    fun allTvYellowFocusButtonsUseReadableStateListTextColor() {
        val layouts = collectTvLayouts()
        assertTrue("Expected TV layouts to exist", layouts.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val tag = el.tagName
                val isButton = tag.endsWith("Button")
                val bg = el.getAttribute("android:background")
                if (!isButton || bg !in yellowButtonDrawables) continue

                val textColor = el.getAttribute("android:textColor").trim()
                val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }

                if (textColor in forbiddenUnfocusedTextColors) {
                    violations += "$rel [$id]: background=$bg has unreadable unfocused textColor=$textColor"
                } else if (textColor in staticWhiteColors) {
                    violations += "$rel [$id]: background=$bg has static white textColor=$textColor (unreadable on yellow focus)"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} TV button textColor violations:\n" +
                violations.take(40).joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun noTvLayoutUsesLegacyBlueButtonSelectors() {
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val bg = el.getAttribute("android:background")
                if (bg in legacyBlueDrawables) {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: uses legacy blue drawable $bg"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} legacy blue TV selector usages:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun tvSettingsRowsUseTransparentBackgroundForAutomaticFocus() {
        val settingsFile = File(resolveAppDir(), "src/main/res/layout/activity_settings_tv.xml")
        assertTrue("activity_settings_tv.xml must exist", settingsFile.isFile)

        val violations = mutableListOf<String>()
        for (el in parseElements(settingsFile)) {
            val bg = el.getAttribute("android:background")
            if (bg == "@drawable/bg_tv_card_selector" || bg == "@drawable/selector_tv_card") {
                val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                violations += "activity_settings_tv.xml [$id]: uses $bg instead of @android:color/transparent"
            }
        }

        assertTrue(
            "Found ${violations.size} non-transparent TV Settings row backgrounds:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun tvDangerButtonsUseReadableHighContrastText() {
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val bg = el.getAttribute("android:background")
                if (bg != "@drawable/selector_tv_button_danger") continue
                val textColor = el.getAttribute("android:textColor").trim()
                if (textColor in forbiddenUnfocusedTextColors) {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: danger button has unreadable textColor=$textColor"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} TV danger button contrast violations:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun allTvMaterialButtonsWithFocusSelectorDisableBackgroundTint() {
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                if (!el.tagName.endsWith("MaterialButton")) continue
                val bg = el.getAttribute("android:background")
                if (bg !in yellowButtonDrawables) continue
                val tint = el.getAttribute("app:backgroundTint").trim()
                if (tint != "@null") {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: MaterialButton with $bg is missing app:backgroundTint=\"@null\" (found='$tint')"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} TV MaterialButtons missing app:backgroundTint=\"@null\":\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun noTvLayoutUsesTransparentTextButtonStyle() {
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val tag = el.tagName
                if (!tag.endsWith("Button") || tag.endsWith("RadioButton") || tag.endsWith("ImageButton")) continue
                val style = el.getAttribute("style").trim()
                if (style.contains("TextButton")) {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: uses transparent TextButton style=$style instead of selector_tv_button"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} TV buttons using transparent TextButton style:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun everyTvButtonUsesApprovedTvFocusSelectorOrStyle() {
        val approvedBgs = yellowButtonDrawables + setOf(
            "@drawable/selector_tv_button_danger",
            "@drawable/bg_tv_btn_delete_selector",
            "@drawable/bg_tv_btn_restore_selector",
            "@drawable/tv_button_selector",
            "@drawable/tv_button_selector_primary",
            "@drawable/selector_tv_icon_btn",
            "@drawable/selector_tv_media_btn"
        )
        val approvedStyles = setOf(
            "@style/TvContinueButton",
            "@style/TvGrantButton",
            "@style/TvYellowFocusStyle"
        )
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val tag = el.tagName
                if (!tag.endsWith("Button") || tag.endsWith("RadioButton") || tag.endsWith("ImageButton") || tag.contains("FloatingActionButton")) continue
                val bg = el.getAttribute("android:background").trim()
                val style = el.getAttribute("style").trim()
                val tc = el.getAttribute("android:textColor").trim()
                if (tc == "@color/selector_tv_toggle_btn_text") continue
                if (bg !in approvedBgs && style !in approvedStyles) {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: Button missing approved TV focus selector/style (bg='$bg', style='$style', tc='$tc')"
                }
            }
        }

        assertTrue(
            "Found ${violations.size} TV buttons missing an approved TV focus selector/style:\n" +
                violations.take(40).joinToString("\n"),
            violations.isEmpty()
        )
    }
}
