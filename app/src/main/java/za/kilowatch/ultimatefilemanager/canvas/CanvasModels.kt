package za.kilowatch.ultimatefilemanager.canvas

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin immutable data models for the mobile-only Custom Canvas Home Screen.
 * Uses manual org.json serialization so zero R8 keep rules or reflection are required,
 * and contains no android.util.Log calls for unit-test compatibility.
 */
enum class CanvasCardType {
    PINNED_FOLDER,
    PINNED_FILE,
    IMAGE_TILE,
    STORAGE_BAR,
    MAIN_MENU_TILE,
    RECENT_FILES;

    fun allowedSizes(): List<CanvasCardSize> = when (this) {
        STORAGE_BAR -> listOf(
            CanvasCardSize.S2x1,
            CanvasCardSize.S4x1,
            CanvasCardSize.S4x2
        )
        RECENT_FILES -> listOf(
            CanvasCardSize.S2x2,
            CanvasCardSize.S4x2,
            CanvasCardSize.S4x4,
            CanvasCardSize.S4x6
        )
        PINNED_FOLDER,
        PINNED_FILE,
        IMAGE_TILE,
        MAIN_MENU_TILE -> listOf(
            CanvasCardSize.S1x1,
            CanvasCardSize.S2x1,
            CanvasCardSize.S1x2,
            CanvasCardSize.S2x2,
            CanvasCardSize.S4x1,
            CanvasCardSize.S4x2
        )
    }

    fun defaultSize(): CanvasCardSize = when (this) {
        PINNED_FOLDER -> CanvasCardSize.S2x2
        PINNED_FILE -> CanvasCardSize.S2x2
        IMAGE_TILE -> CanvasCardSize.S2x2
        STORAGE_BAR -> CanvasCardSize.S4x1
        MAIN_MENU_TILE -> CanvasCardSize.S2x1
        RECENT_FILES -> CanvasCardSize.S4x2
    }

    fun clampSize(spanX: Int, spanY: Int): CanvasCardSize {
        val allowed = allowedSizes()
        val exact = allowed.firstOrNull { it.spanX == spanX && it.spanY == spanY }
        if (exact != null) return exact
        // Nearest allowed size by Manhattan distance (ties favor smaller area).
        return allowed.minWithOrNull(
            compareBy<CanvasCardSize>(
                { kotlin.math.abs(it.spanX - spanX) + kotlin.math.abs(it.spanY - spanY) },
                { it.spanX * it.spanY }
            )
        ) ?: defaultSize()
    }
}

enum class CanvasCardSize(val spanX: Int, val spanY: Int) {
    S1x1(1, 1),
    S2x1(2, 1),
    S1x2(1, 2),
    S2x2(2, 2),
    S4x1(4, 1),
    S4x2(4, 2),
    S4x4(4, 4),
    S4x6(4, 6);

    companion object {
        fun fromSpans(spanX: Int, spanY: Int): CanvasCardSize {
            return entries.firstOrNull { it.spanX == spanX && it.spanY == spanY } ?: S1x1
        }
    }
}

enum class CanvasFrameStyle {
    GLASS,
    PHOTO_COVER,
    POLAROID
}

enum class WallpaperSource {
    THEME_DEFAULT,
    BUILTIN,
    GALLERY_IMAGE,
    SOLID_OR_GRADIENT,
    SYSTEM_WALLPAPER
}

enum class ContrastMode {
    AUTO,
    LIGHT_TEXT,
    DARK_TEXT
}

data class CanvasStyleConfig(
    val glassOpacityPercent: Int = 72,
    val blurPercent: Int = 45,
    val cornerRadiusDp: Int = 20,
    val borderVisible: Boolean = true,
    val borderOpacityPercent: Int = 22,
    val contrastMode: ContrastMode = ContrastMode.AUTO,
    val accentColorInt: Int? = null,
    val centerContent: Boolean = false
) {
    fun normalized(): CanvasStyleConfig = copy(
        glassOpacityPercent = glassOpacityPercent.coerceIn(10, 100),
        blurPercent = blurPercent.coerceIn(0, 100),
        cornerRadiusDp = cornerRadiusDp.coerceIn(4, 32),
        borderOpacityPercent = borderOpacityPercent.coerceIn(0, 100)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("glassOpacityPercent", glassOpacityPercent)
        put("blurPercent", blurPercent)
        put("cornerRadiusDp", cornerRadiusDp)
        put("borderVisible", borderVisible)
        put("borderOpacityPercent", borderOpacityPercent)
        put("contrastMode", contrastMode.name)
        put("centerContent", centerContent)
        if (accentColorInt != null) put("accentColorInt", accentColorInt)
    }

    companion object {
        fun fromJson(obj: JSONObject?): CanvasStyleConfig {
            if (obj == null) return CanvasStyleConfig()
            val contrast = obj.optString("contrastMode", ContrastMode.AUTO.name)
                .let { name -> ContrastMode.entries.firstOrNull { it.name == name } ?: ContrastMode.AUTO }
            val accent = if (obj.has("accentColorInt") && !obj.isNull("accentColorInt")) {
                obj.optInt("accentColorInt")
            } else {
                null
            }
            return CanvasStyleConfig(
                glassOpacityPercent = obj.optInt("glassOpacityPercent", 72),
                blurPercent = obj.optInt("blurPercent", 45),
                cornerRadiusDp = obj.optInt("cornerRadiusDp", 20),
                borderVisible = obj.optBoolean("borderVisible", true),
                borderOpacityPercent = obj.optInt("borderOpacityPercent", 22),
                contrastMode = contrast,
                accentColorInt = accent,
                centerContent = obj.optBoolean("centerContent", false)
            ).normalized()
        }
    }
}

data class CardStyleOverride(
    val frameStyle: CanvasFrameStyle? = null,
    val tintColorInt: Int? = null,
    val opacityPercent: Int? = null,
    val borderVisible: Boolean? = null,
    val cornerRadiusDp: Int? = null,
    val polaroidTiltDeg: Float? = null,
    val coverAssetName: String? = null,
    val centerContent: Boolean? = null
) {
    fun isEmpty(): Boolean =
        frameStyle == null &&
            tintColorInt == null &&
            opacityPercent == null &&
            borderVisible == null &&
            cornerRadiusDp == null &&
            polaroidTiltDeg == null &&
            coverAssetName == null &&
            centerContent == null

    fun normalized(): CardStyleOverride = copy(
        opacityPercent = opacityPercent?.coerceIn(10, 100),
        cornerRadiusDp = cornerRadiusDp?.coerceIn(4, 32),
        polaroidTiltDeg = polaroidTiltDeg?.takeIf { it.isFinite() }?.coerceIn(-6f, 6f),
        coverAssetName = coverAssetName?.takeIf { isSafeAssetName(it) }
    )

    fun toJson(): JSONObject = JSONObject().apply {
        frameStyle?.let { put("frameStyle", it.name) }
        tintColorInt?.let { put("tintColorInt", it) }
        opacityPercent?.let { put("opacityPercent", it) }
        borderVisible?.let { put("borderVisible", it) }
        cornerRadiusDp?.let { put("cornerRadiusDp", it) }
        polaroidTiltDeg?.let { put("polaroidTiltDeg", it.toDouble()) }
        coverAssetName?.let { put("coverAssetName", it) }
        centerContent?.let { put("centerContent", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject?): CardStyleOverride? {
            if (obj == null) return null
            val frame = obj.optString("frameStyle", "").takeIf { it.isNotEmpty() }
                ?.let { name -> CanvasFrameStyle.entries.firstOrNull { it.name == name } }
            val result = CardStyleOverride(
                frameStyle = frame,
                tintColorInt = if (obj.has("tintColorInt") && !obj.isNull("tintColorInt")) obj.optInt("tintColorInt") else null,
                opacityPercent = if (obj.has("opacityPercent") && !obj.isNull("opacityPercent")) obj.optInt("opacityPercent") else null,
                borderVisible = if (obj.has("borderVisible") && !obj.isNull("borderVisible")) obj.optBoolean("borderVisible") else null,
                cornerRadiusDp = if (obj.has("cornerRadiusDp") && !obj.isNull("cornerRadiusDp")) obj.optInt("cornerRadiusDp") else null,
                polaroidTiltDeg = if (obj.has("polaroidTiltDeg") && !obj.isNull("polaroidTiltDeg")) obj.optDouble("polaroidTiltDeg").toFloat() else null,
                coverAssetName = obj.optString("coverAssetName", "").takeIf { it.isNotEmpty() },
                centerContent = if (obj.has("centerContent") && !obj.isNull("centerContent")) obj.optBoolean("centerContent") else null
            ).normalized()
            return result.takeUnless { it.isEmpty() }
        }
    }
}

data class CanvasCard(
    val id: String,
    val type: CanvasCardType,
    val label: String,
    val subtitle: String? = null,
    val tileId: String? = null,
    val targetPath: String? = null,
    val targetUri: String? = null,
    val storageId: String? = null,
    val storageMountPath: String? = null,
    val orderIndex: Int = 0,
    val spanX: Int = type.defaultSize().spanX,
    val spanY: Int = type.defaultSize().spanY,
    val isPlaceholder: Boolean = false,
    val override: CardStyleOverride? = null
) {
    fun clampedSize(): CanvasCardSize = type.clampSize(spanX, spanY)

    fun normalized(): CanvasCard {
        val clamped = clampedSize()
        return copy(
            spanX = clamped.spanX,
            spanY = clamped.spanY,
            override = override?.normalized()?.takeUnless { it.isEmpty() }
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.name)
        put("label", label)
        subtitle?.let { put("subtitle", it) }
        tileId?.let { put("tileId", it) }
        targetPath?.let { put("targetPath", it) }
        targetUri?.let { put("targetUri", it) }
        storageId?.let { put("storageId", it) }
        storageMountPath?.let { put("storageMountPath", it) }
        put("orderIndex", orderIndex)
        put("spanX", spanX)
        put("spanY", spanY)
        put("isPlaceholder", isPlaceholder)
        override?.takeUnless { it.isEmpty() }?.let { put("override", it.toJson()) }
    }

    companion object {
        fun fromJson(obj: JSONObject): CanvasCard? {
            val id = obj.optString("id", "").trim()
            val typeName = obj.optString("type", "")
            val type = CanvasCardType.entries.firstOrNull { it.name == typeName } ?: return null
            if (id.isEmpty()) return null
            val rawLabel = obj.optString("label", "").ifBlank { type.name }
            val spanX = obj.optInt("spanX", type.defaultSize().spanX)
            val spanY = obj.optInt("spanY", type.defaultSize().spanY)
            return CanvasCard(
                id = id.take(120),
                type = type,
                label = rawLabel.take(120),
                subtitle = obj.optString("subtitle", "").takeIf { it.isNotEmpty() }?.take(120),
                tileId = obj.optString("tileId", "").takeIf { it.isNotEmpty() }?.take(256),
                targetPath = obj.optString("targetPath", "").takeIf { it.isNotEmpty() }?.take(2048),
                targetUri = obj.optString("targetUri", "").takeIf { it.isNotEmpty() }?.take(2048),
                storageId = obj.optString("storageId", "").takeIf { it.isNotEmpty() }?.take(256),
                storageMountPath = obj.optString("storageMountPath", "").takeIf { it.isNotEmpty() }?.take(1024),
                orderIndex = obj.optInt("orderIndex", 0).coerceAtLeast(0),
                spanX = spanX,
                spanY = spanY,
                isPlaceholder = obj.optBoolean("isPlaceholder", false),
                override = CardStyleOverride.fromJson(obj.optJSONObject("override"))
            ).normalized()
        }
    }
}

data class CanvasWallpaperConfig(
    val source: WallpaperSource = WallpaperSource.THEME_DEFAULT,
    val builtinId: String? = null,
    val assetFileName: String? = null,
    val solidColorInt: Int? = null,
    val gradientStartInt: Int? = null,
    val gradientEndInt: Int? = null,
    val blurPercent: Int = 20,
    val dimPercent: Int = 35,
    val tileOpacityPercent: Int = 82,
    val applyGlobally: Boolean = false
) {
    fun normalized(): CanvasWallpaperConfig = copy(
        blurPercent = blurPercent.coerceIn(0, 100),
        dimPercent = dimPercent.coerceIn(0, 90),
        tileOpacityPercent = tileOpacityPercent.coerceIn(10, 100),
        assetFileName = assetFileName?.takeIf { isSafeAssetName(it) }
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("source", source.name)
        builtinId?.let { put("builtinId", it) }
        assetFileName?.let { put("assetFileName", it) }
        solidColorInt?.let { put("solidColorInt", it) }
        gradientStartInt?.let { put("gradientStartInt", it) }
        gradientEndInt?.let { put("gradientEndInt", it) }
        put("blurPercent", blurPercent)
        put("dimPercent", dimPercent)
        put("tileOpacityPercent", tileOpacityPercent)
        put("applyGlobally", applyGlobally)
    }

    companion object {
        fun fromJson(obj: JSONObject?): CanvasWallpaperConfig {
            if (obj == null) return CanvasWallpaperConfig()
            val srcName = obj.optString("source", WallpaperSource.THEME_DEFAULT.name)
            val source = WallpaperSource.entries.firstOrNull { it.name == srcName }
                ?: WallpaperSource.THEME_DEFAULT
            return CanvasWallpaperConfig(
                source = source,
                builtinId = obj.optString("builtinId", "").takeIf { it.isNotEmpty() },
                assetFileName = obj.optString("assetFileName", "").takeIf { it.isNotEmpty() },
                solidColorInt = if (obj.has("solidColorInt") && !obj.isNull("solidColorInt")) obj.optInt("solidColorInt") else null,
                gradientStartInt = if (obj.has("gradientStartInt") && !obj.isNull("gradientStartInt")) obj.optInt("gradientStartInt") else null,
                gradientEndInt = if (obj.has("gradientEndInt") && !obj.isNull("gradientEndInt")) obj.optInt("gradientEndInt") else null,
                blurPercent = obj.optInt("blurPercent", 20),
                dimPercent = obj.optInt("dimPercent", 35),
                tileOpacityPercent = obj.optInt("tileOpacityPercent", 82),
                applyGlobally = obj.optBoolean("applyGlobally", false)
            ).normalized()
        }
    }
}

data class CanvasState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val cards: List<CanvasCard> = emptyList(),
    val style: CanvasStyleConfig = CanvasStyleConfig(),
    val wallpaper: CanvasWallpaperConfig = CanvasWallpaperConfig()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("style", style.toJson())
        put("wallpaper", wallpaper.toJson())
        val arr = JSONArray()
        for (card in cards) {
            arr.put(card.toJson())
        }
        put("cards", arr)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_CARDS = 80

        fun fromJson(obj: JSONObject): CanvasState {
            val schema = obj.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
            val style = CanvasStyleConfig.fromJson(obj.optJSONObject("style"))
            val wallpaper = CanvasWallpaperConfig.fromJson(obj.optJSONObject("wallpaper"))
            val arr = obj.optJSONArray("cards") ?: JSONArray()
            val list = mutableListOf<CanvasCard>()
            val seenIds = mutableSetOf<String>()
            val count = minOf(arr.length(), MAX_CARDS)
            for (i in 0 until count) {
                val itemObj = arr.optJSONObject(i) ?: continue
                val card = CanvasCard.fromJson(itemObj) ?: continue
                if (!seenIds.add(card.id)) continue
                list.add(card.copy(orderIndex = list.size))
            }
            return CanvasState(
                schemaVersion = schema,
                cards = list,
                style = style,
                wallpaper = wallpaper
            )
        }
    }
}

/** Rejects path separators, leading dots, traversal tokens, null bytes, and non-ASCII characters. */
fun isSafeAssetName(name: String): Boolean {
    if (name.isBlank() || name.length > 128) return false
    if (name.startsWith('.')) return false
    if (name.contains('/') || name.contains('\\') || name.contains("..") || name.contains('\u0000')) return false
    return name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
}
