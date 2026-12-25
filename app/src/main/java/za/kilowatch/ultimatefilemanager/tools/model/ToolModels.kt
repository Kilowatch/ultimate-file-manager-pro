package za.kilowatch.ultimatefilemanager.tools.model

/**
 * Pure-Kotlin models for the Tools Hub & Media/Document Tool Suite.
 * Kept free of Android framework / android.util.Log dependencies for plain-JUnit tests.
 */
enum class ToolCategory {
    PDF,
    IMAGE,
    VIDEO,
    AUDIO,
    UTILITY
}

enum class ToolInputMode {
    NONE,
    SINGLE_FILE,
    MULTI_FILE
}

object ToolIds {
    // PDF Tools (14)
    const val PDF_EDIT_SIGN = "pdf_edit_sign"
    const val PDF_IMAGES_TO_PDF = "pdf_images_to_pdf"
    const val PDF_MERGE = "pdf_merge"
    const val PDF_SPLIT = "pdf_split"
    const val PDF_LOCK_UNLOCK = "pdf_lock_unlock"
    const val PDF_TO_WORD = "pdf_to_word"
    const val WORD_TO_PDF = "word_to_pdf"
    const val PDF_TO_IMAGES = "pdf_to_images"
    const val PDF_OCR_SEARCHABLE = "pdf_ocr_searchable"
    const val PDF_WATERMARK = "pdf_watermark"
    const val PDF_CROP_MARGINS = "pdf_crop_margins"
    const val PDF_REMOVE_BLANK = "pdf_remove_blank"
    const val PDF_EXTRACT_IMAGES = "pdf_extract_images"
    const val MARKDOWN_TO_PDF = "markdown_to_pdf"

    // Image Tools (8)
    const val IMG_EXACT_SIZE = "img_exact_size"
    const val IMG_RESIZE = "img_resize"
    const val IMG_REMOVE_BG = "img_remove_bg"
    const val IMG_CONVERT = "img_convert"
    const val IMG_OCR_COPY_TEXT = "img_ocr_copy_text"
    const val IMG_QR_SCAN = "img_qr_scan"
    const val IMG_COLLAGE = "img_collage"
    const val IMG_REMOVE_LOCATION = "img_remove_location"

    // Video Tools (7)
    const val VID_TRIM = "vid_trim"
    const val VID_JOIN = "vid_join"
    const val VID_CROP = "vid_crop"
    const val VID_ROTATE = "vid_rotate"
    const val VID_REMOVE_AUDIO = "vid_remove_audio"
    const val VID_SPEED = "vid_speed"
    const val VID_TO_GIF = "vid_to_gif"

    // Audio Tools (7)
    const val AUD_VIDEO_TO_MP3 = "aud_video_to_mp3"
    const val AUD_CUT = "aud_cut"
    const val AUD_CONVERT = "aud_convert"
    const val AUD_JOIN = "aud_join"
    const val AUD_REMOVE_SILENCE = "aud_remove_silence"
    const val AUD_SPEED_PITCH = "aud_speed_pitch"
    const val AUD_VOICE_CLEANER = "aud_voice_cleaner"

    // Existing Utilities surfaced in Tools Hub
    const val UTIL_SCANNER = "util_scanner"
    const val UTIL_GIF_CREATOR = "util_gif_creator"
    const val UTIL_ANALYZER = "util_analyzer"
    const val UTIL_VAULT = "util_vault"
}

data class ToolDefinition(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int,
    val keywordsRes: Int,
    val iconRes: Int,
    val category: ToolCategory,
    val inputMode: ToolInputMode,
    val allowedExtensions: Set<String>,
    val tvSupported: Boolean = true,
    val phase: Int = 1
)

/**
 * Resolved searchable representation of a tool (used by ToolSearchEngine without needing Context).
 */
data class SearchableTool(
    val definition: ToolDefinition,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val categoryLabel: String
)
