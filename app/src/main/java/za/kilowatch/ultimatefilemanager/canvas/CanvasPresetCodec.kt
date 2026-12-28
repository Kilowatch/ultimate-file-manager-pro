package za.kilowatch.ultimatefilemanager.canvas

import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/**
 * Pure Kotlin plaintext `.ufmcanvas` preset encoder, privacy redactor, and validator.
 * Uses java.util.Base64 and org.json with zero android.util.Log calls for plain-JUnit tests.
 *
 * Security / Privacy guarantees:
 * - Redacts Vault paths, encrypted `.ufmenc` files, `saf://` URIs, virtual network/cloud schemes,
 *   and credentials/private tiles before export.
 * - Strictly validates file size, magic header, schema version, card count, spans, asset names,
 *   and base64 wallpaper payload cap before import.
 */
object CanvasPresetCodec {

    const val MAGIC_V1 = "UFM_CANVAS_V1"
    const val FILE_EXTENSION = "ufmcanvas"
    const val MAX_PRESET_BYTES_WITH_WALLPAPER = 10 * 1024 * 1024 // 10 MB
    const val MAX_PRESET_BYTES_NO_WALLPAPER = 512 * 1024        // 512 KB
    const val MAX_WALLPAPER_RAW_BYTES = 8 * 1024 * 1024         // 8 MB decoded

    val VIRTUAL_SCHEMES: Set<String> = setOf(
        "saf", "smb", "ftp", "ftps", "sftp", "nfs", "tv",
        "gdrive", "onedrive", "dropbox", "s3", "idrive-e2", "webdav", "dav", "davs", "rclone"
    )

    val ALLOWED_WALLPAPER_MIMES: Set<String> = setOf(
        "image/webp", "image/png", "image/jpeg"
    )

    private val PRIVATE_TILE_PREFIXES: List<String> = listOf(
        "tv_", "saf_location_", "doc_provider_"
    )

    data class RedactionResult(
        val sanitizedCards: List<CanvasCard>,
        val redactedCount: Int
    )

    sealed class PresetDecodeResult {
        data class Success(
            val state: CanvasState,
            val wallpaperBytes: ByteArray?,
            val wallpaperMime: String?,
            val redactedCount: Int
        ) : PresetDecodeResult() {
            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (other !is Success) return false
                if (state != other.state) return false
                if (wallpaperBytes != null) {
                    if (other.wallpaperBytes == null || !wallpaperBytes.contentEquals(other.wallpaperBytes)) return false
                } else if (other.wallpaperBytes != null) return false
                return wallpaperMime == other.wallpaperMime && redactedCount == other.redactedCount
            }

            override fun hashCode(): Int {
                var result = state.hashCode()
                result = 31 * result + (wallpaperBytes?.contentHashCode() ?: 0)
                result = 31 * result + (wallpaperMime?.hashCode() ?: 0)
                result = 31 * result + redactedCount
                return result
            }
        }

        data class Error(val reason: ErrorReason) : PresetDecodeResult()
    }

    enum class ErrorReason {
        TOO_LARGE,
        INVALID_JSON,
        BAD_MAGIC,
        UNSUPPORTED_SCHEMA,
        TOO_MANY_CARDS,
        INVALID_WALLPAPER_PAYLOAD,
        BAD_ASSET_NAME
    }

    data class PresetPreviewSummary(
        val totalCards: Int,
        val missingCount: Int,
        val hasBundledWallpaper: Boolean,
        val redactedCount: Int,
        val resolvedState: CanvasState
    )

    data class EncodeResult(
        val json: String,
        val redactedCount: Int
    )

    fun encode(
        state: CanvasState,
        includeWallpaper: Boolean,
        wallpaperBytes: ByteArray? = null,
        wallpaperMime: String? = null
    ): EncodeResult {
        val redaction = redactSensitiveData(state.cards)
        val safeWallpaper = if (includeWallpaper && wallpaperBytes != null && wallpaperBytes.size <= MAX_WALLPAPER_RAW_BYTES) {
            state.wallpaper
        } else if (state.wallpaper.source == WallpaperSource.GALLERY_IMAGE) {
            state.wallpaper.copy(source = WallpaperSource.THEME_DEFAULT, assetFileName = null)
        } else {
            state.wallpaper
        }

        val sanitizedState = state.copy(
            schemaVersion = CanvasState.CURRENT_SCHEMA_VERSION,
            cards = redaction.sanitizedCards,
            wallpaper = safeWallpaper
        )

        val root = JSONObject().apply {
            put("magic", MAGIC_V1)
            put("schemaVersion", CanvasState.CURRENT_SCHEMA_VERSION)
            put("redactedCount", redaction.redactedCount)
            put("canvas", sanitizedState.toJson())
            if (includeWallpaper && wallpaperBytes != null && wallpaperBytes.size <= MAX_WALLPAPER_RAW_BYTES) {
                put("wallpaperBase64", Base64.getEncoder().encodeToString(wallpaperBytes))
                wallpaperMime?.let { put("wallpaperMime", it) }
            }
        }
        return EncodeResult(json = root.toString(2), redactedCount = redaction.redactedCount)
    }

    fun redactSensitiveData(cards: List<CanvasCard>): RedactionResult {
        var redacted = 0
        val clean = cards.mapIndexed { idx, card ->
            val sensitiveTarget = isSensitivePath(card.targetPath) || isSensitivePath(card.targetUri)
            val sensitiveStorage = isSensitivePath(card.storageMountPath)
            val sensitiveTile = isSensitiveTileId(card.tileId)

            val shouldRedact = sensitiveTarget || sensitiveStorage || sensitiveTile
            if (shouldRedact) {
                redacted++
                val safeLabel = when (card.type) {
                    CanvasCardType.PINNED_FOLDER -> "Linked Folder"
                    CanvasCardType.PINNED_FILE -> "Linked File"
                    CanvasCardType.IMAGE_TILE -> "Image Tile"
                    CanvasCardType.STORAGE_BAR -> "Storage"
                    CanvasCardType.MAIN_MENU_TILE -> "Shortcut"
                    CanvasCardType.RECENT_FILES -> "Recent Files"
                }
                card.copy(
                    label = safeLabel,
                    subtitle = null,
                    tileId = if (sensitiveTile) null else card.tileId,
                    targetPath = null,
                    targetUri = null,
                    storageId = if (sensitiveStorage) null else card.storageId,
                    storageMountPath = null,
                    orderIndex = idx,
                    isPlaceholder = true,
                    override = card.override?.copy(coverAssetName = null)?.takeUnless { it.isEmpty() }
                )
            } else {
                // Always strip device-local cover asset filenames from exported presets.
                card.copy(
                    orderIndex = idx,
                    override = card.override?.copy(coverAssetName = null)?.takeUnless { it.isEmpty() }
                )
            }
        }
        return RedactionResult(sanitizedCards = clean, redactedCount = redacted)
    }

    fun isSensitivePath(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val lower = raw.trim().lowercase()
        // Detect Vault internal directory
        if (lower.contains("/files/vault") || lower.contains("\\files\\vault") || lower.startsWith("vault/")) {
            return true
        }
        // Detect encrypted UFM files
        val fileName = lower.substringAfterLast('/').substringAfterLast('\\')
        if (fileName.endsWith(".ufmenc")) return true
        // Detect SAF and virtual network/cloud URI schemes
        val scheme = lower.substringBefore(':', missingDelimiterValue = "")
        if (scheme.isNotEmpty() && scheme in VIRTUAL_SCHEMES) return true
        if (lower.startsWith("content://")) return true
        // Detect embedded credentials in URLs (scheme://user:pass@host)
        if (lower.contains("://") && lower.substringAfter("://").substringBefore('/').contains('@')) {
            return true
        }
        return false
    }

    fun isSensitiveTileId(tileId: String?): Boolean {
        if (tileId.isNullOrBlank()) return false
        if (tileId == "vault_tile") return false // generic shortcut to open Vault is safe (contains no vault paths/names)
        return PRIVATE_TILE_PREFIXES.any { tileId.startsWith(it) }
    }

    fun decodeAndValidate(rawJson: String): PresetDecodeResult {
        val rawSize = rawJson.toByteArray(Charsets.UTF_8).size
        if (rawSize > MAX_PRESET_BYTES_WITH_WALLPAPER) {
            return PresetDecodeResult.Error(ErrorReason.TOO_LARGE)
        }
        val root = try {
            JSONObject(rawJson)
        } catch (_: JSONException) {
            return PresetDecodeResult.Error(ErrorReason.INVALID_JSON)
        }

        val magic = root.optString("magic", "")
        if (magic != MAGIC_V1) {
            return PresetDecodeResult.Error(ErrorReason.BAD_MAGIC)
        }
        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion != CanvasState.CURRENT_SCHEMA_VERSION) {
            return PresetDecodeResult.Error(ErrorReason.UNSUPPORTED_SCHEMA)
        }
        val canvasObj = root.optJSONObject("canvas")
            ?: return PresetDecodeResult.Error(ErrorReason.INVALID_JSON)

        val cardsArr = canvasObj.optJSONArray("cards")
            ?: return PresetDecodeResult.Error(ErrorReason.INVALID_JSON)
        if (cardsArr.length() > CanvasState.MAX_CARDS) {
            return PresetDecodeResult.Error(ErrorReason.TOO_MANY_CARDS)
        }

        // Validate asset name safety if present
        val wpObj = canvasObj.optJSONObject("wallpaper")
        val assetName = wpObj?.optString("assetFileName", "")?.takeIf { it.isNotEmpty() }
        if (assetName != null && !isSafeAssetName(assetName)) {
            return PresetDecodeResult.Error(ErrorReason.BAD_ASSET_NAME)
        }

        var wallpaperBytes: ByteArray? = null
        var wallpaperMime: String? = null
        if (root.has("wallpaperBase64") && !root.isNull("wallpaperBase64")) {
            val b64 = root.optString("wallpaperBase64", "")
            wallpaperBytes = try {
                Base64.getDecoder().decode(b64)
            } catch (_: IllegalArgumentException) {
                return PresetDecodeResult.Error(ErrorReason.INVALID_WALLPAPER_PAYLOAD)
            }
            if (wallpaperBytes.isEmpty() || wallpaperBytes.size > MAX_WALLPAPER_RAW_BYTES) {
                return PresetDecodeResult.Error(ErrorReason.INVALID_WALLPAPER_PAYLOAD)
            }
            val rawMime = root.optString("wallpaperMime", "image/webp").trim().lowercase()
            if (rawMime !in ALLOWED_WALLPAPER_MIMES || !hasValidImageHeader(wallpaperBytes)) {
                return PresetDecodeResult.Error(ErrorReason.INVALID_WALLPAPER_PAYLOAD)
            }
            wallpaperMime = rawMime
        } else if (rawSize > MAX_PRESET_BYTES_NO_WALLPAPER) {
            return PresetDecodeResult.Error(ErrorReason.TOO_LARGE)
        }

        val state = CanvasState.fromJson(canvasObj)
        val redactedCount = root.optInt("redactedCount", 0).coerceAtLeast(0)
        return PresetDecodeResult.Success(
            state = state,
            wallpaperBytes = wallpaperBytes,
            wallpaperMime = wallpaperMime,
            redactedCount = redactedCount
        )
    }

    /**
     * Produces a pre-import preview and converts any missing/unavailable paths or tiles into
     * tappable placeholder cards ("Tap to link").
     */
    fun buildImportPreview(
        decoded: PresetDecodeResult.Success,
        knownTileIds: Set<String>,
        pathExists: (String) -> Boolean,
        storageExists: (String) -> Boolean
    ): PresetPreviewSummary {
        var missing = 0
        val resolvedCards = decoded.state.cards.map { card ->
            val hasSensitive = isSensitivePath(card.targetPath) ||
                isSensitivePath(card.targetUri) ||
                isSensitivePath(card.storageMountPath) ||
                isSensitiveTileId(card.tileId)

            val available = if (hasSensitive) {
                false
            } else when (card.type) {
                CanvasCardType.PINNED_FOLDER,
                CanvasCardType.PINNED_FILE,
                CanvasCardType.IMAGE_TILE -> {
                    val p = card.targetPath
                    !card.isPlaceholder && !p.isNullOrBlank() && pathExists(p)
                }
                CanvasCardType.STORAGE_BAR -> {
                    val m = card.storageMountPath
                    !card.isPlaceholder && !m.isNullOrBlank() && storageExists(m)
                }
                CanvasCardType.MAIN_MENU_TILE -> {
                    val tid = card.tileId
                    !card.isPlaceholder && !tid.isNullOrBlank() && tid in knownTileIds
                }
                CanvasCardType.RECENT_FILES -> !card.isPlaceholder
            }
            if (!available) {
                missing++
                if (hasSensitive) {
                    card.copy(
                        targetPath = null,
                        targetUri = null,
                        storageMountPath = null,
                        storageId = if (isSensitivePath(card.storageMountPath)) null else card.storageId,
                        tileId = if (isSensitiveTileId(card.tileId)) null else card.tileId,
                        isPlaceholder = true
                    )
                } else {
                    card.copy(isPlaceholder = true)
                }
            } else {
                card.copy(isPlaceholder = false)
            }
        }
        return PresetPreviewSummary(
            totalCards = resolvedCards.size,
            missingCount = missing,
            hasBundledWallpaper = decoded.wallpaperBytes != null,
            redactedCount = decoded.redactedCount,
            resolvedState = decoded.state.copy(cards = resolvedCards)
        )
    }

    private fun hasValidImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        // PNG: 89 50 4E 47
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        // JPEG: FF D8 FF
        val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        // WEBP: RIFF....WEBP
        val isWebp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        return isPng || isJpeg || isWebp
    }
}
