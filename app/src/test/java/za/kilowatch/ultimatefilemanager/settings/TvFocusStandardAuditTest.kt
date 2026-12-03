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

    @Test
    fun tvButtonAndListSelectorsHighlightCheckedAndSelectedStates() {
        val appDir = resolveAppDir()
        val selectorFiles = listOf(
            "src/main/res/drawable/selector_tv_button.xml",
            "src/main/res/drawable/selector_tv_button_yellow.xml",
            "src/main/res/drawable/bg_tv_button_selector.xml",
            "src/main/res/drawable/selector_tv_list_item.xml",
            "src/main/res/drawable/selector_tv_item_row.xml",
            "src/main/res/color/tv_button_bg_tint.xml",
            "src/main/res/color/tv_button_stroke.xml"
        )
        val violations = mutableListOf<String>()
        for (rel in selectorFiles) {
            val file = File(appDir, rel)
            val content = file.readText()
            if (!content.contains("android:state_checked=\"true\"")) {
                violations += "$rel is missing android:state_checked=\"true\" highlight state"
            }
            if (!content.contains("android:state_selected=\"true\"")) {
                violations += "$rel is missing android:state_selected=\"true\" highlight state"
            }
        }
        assertTrue(
            "Found ${violations.size} TV selectors missing checked/selected highlight:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun allTvBrowserHeaderIconsHaveContentDescriptionForFocusHintPill() {
        val appDir = resolveAppDir()
        val browserLayouts = listOf(
            "src/main/res/layout/activity_file_browser_tv.xml",
            "src/main/res/layout/fragment_file_browser_tv.xml",
            "src/main/res/layout/activity_network_browser_tv.xml",
            "src/main/res/layout/fragment_network_browser_tv.xml"
        )
        val violations = mutableListOf<String>()
        for (rel in browserLayouts) {
            val file = File(appDir, rel)
            for (el in parseElements(file)) {
                val tag = el.tagName
                if (!tag.endsWith("ImageView") && !tag.endsWith("ImageButton")) continue
                if (el.getAttribute("android:focusable").trim() != "true") continue
                val cd = el.getAttribute("android:contentDescription").trim()
                if (cd.isEmpty() || cd == "@null") {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: focusable TV browser icon is missing android:contentDescription (tip pill won't show)"
                }
            }
        }
        assertTrue(
            "Found ${violations.size} focusable TV browser icons missing contentDescription:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    private fun collectDeclaredIdsRecursive(
        file: File,
        layoutDir: File,
        skipRootId: Boolean = false,
        visited: MutableSet<String> = mutableSetOf()
    ): Set<String> {
        if (!file.isFile || !visited.add(file.absolutePath)) return emptySet()
        val ids = mutableSetOf<String>()
        val idRegex = Regex("@\\+?id/(\\w+)")
        val layoutRegex = Regex("@layout/(\\w+)")
        val elements = parseElements(file)
        for ((index, el) in elements.withIndex()) {
            val idAttr = el.getAttribute("android:id").trim()
            val extractedId = idRegex.find(idAttr)?.groupValues?.get(1)
            if (extractedId != null && !(skipRootId && index == 0)) {
                ids += extractedId
            }
            if (el.tagName == "include") {
                val incLayout = el.getAttribute("layout").trim()
                layoutRegex.find(incLayout)?.groupValues?.get(1)?.let { incName ->
                    ids += collectDeclaredIdsRecursive(
                        file = File(layoutDir, "$incName.xml"),
                        layoutDir = layoutDir,
                        skipRootId = extractedId != null,
                        visited = visited
                    )
                }
            }
        }
        return ids
    }

    @Test
    fun noTvLayoutHasBrokenConstraintIdReferences() {
        val layouts = collectTvLayouts()
        val violations = mutableListOf<String>()
        val idRefRegex = Regex("@\\+?id/(\\w+)")
        for (file in layouts) {
            val layoutDir = file.parentFile ?: continue
            val declaredIds = collectDeclaredIdsRecursive(file, layoutDir)
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                val attrs = el.attributes
                for (i in 0 until attrs.length) {
                    val attr = attrs.item(i)
                    val name = attr.nodeName
                    val value = attr.nodeValue.trim()
                    if (name == "app:constraint_referenced_ids") {
                        value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { refId ->
                            if (refId !in declaredIds) {
                                violations += "$rel: constraint_referenced_ids references missing id '$refId'"
                            }
                        }
                    } else if (name.startsWith("app:layout_constraint")) {
                        idRefRegex.findAll(value).forEach { match ->
                            val refId = match.groupValues[1]
                            if (refId != "parent" && refId !in declaredIds) {
                                violations += "$rel: $name references missing id '$refId'"
                            }
                        }
                    }
                }
            }
        }
        assertTrue(
            "Found ${violations.size} broken ConstraintLayout @id references in TV layouts:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun tvNetworkBrowserLayoutsDeclareProgressBarAndPermissionBanner() {
        val layoutDir = File(resolveAppDir(), "src/main/res/layout")
        val targets = listOf("activity_network_browser_tv.xml", "fragment_network_browser_tv.xml")
        val violations = mutableListOf<String>()
        for (name in targets) {
            val file = File(layoutDir, name)
            assertTrue("$name must exist", file.isFile)
            val ids = collectDeclaredIdsRecursive(file, layoutDir)
            if ("progressBar" !in ids) {
                violations += "$name is missing required R.id.progressBar"
            }
            if ("cardLocalNetBanner" !in ids) {
                violations += "$name is missing required R.id.cardLocalNetBanner"
            }
        }
        assertTrue(
            "Found ${violations.size} missing TV Network Browser views:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun tvYellowFocusButtonsNeverUseStaticDarkIconTint() {
        val layouts = collectTvLayouts()
        val darkIconTints = setOf("@color/black", "@android:color/black", "#000", "#000000", "#FF000000")
        val violations = mutableListOf<String>()
        for (file in layouts) {
            val rel = (file.parentFile?.parentFile?.parentFile?.name ?: "unknown") + "/res/layout/" + file.name
            for (el in parseElements(file)) {
                if (!el.tagName.endsWith("MaterialButton")) continue
                val bg = el.getAttribute("android:background").trim()
                val style = el.getAttribute("style").trim()
                if (bg !in yellowButtonDrawables && style != "@style/TvYellowFocusStyle") continue
                val iconTint = el.getAttribute("app:iconTint").trim()
                if (iconTint in darkIconTints) {
                    val id = el.getAttribute("android:id").ifEmpty { "(no-id)" }
                    violations += "$rel [$id]: uses unreadable static dark app:iconTint=$iconTint (use @color/tv_button_text_selector)"
                }
            }
        }
        assertTrue(
            "Found ${violations.size} TV yellow-focus buttons with static dark iconTint:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }
}
