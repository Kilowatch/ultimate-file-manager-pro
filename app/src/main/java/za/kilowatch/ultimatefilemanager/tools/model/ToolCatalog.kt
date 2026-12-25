package za.kilowatch.ultimatefilemanager.tools.model

import za.kilowatch.ultimatefilemanager.R

/**
 * Canonical registry of all 36 Issue #98 tools plus existing UFM utilities.
 * Zero duplicate entries between primary categories and utilities.
 */
object ToolCatalog {

    val PDF_EXTENSIONS = setOf("pdf")
    val WORD_EXTENSIONS = setOf("docx", "doc")
    val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "txt")
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "avif", "jxl")
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "3gp", "flv", "wmv")
    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "amr", "mka")

    val allTools: List<ToolDefinition> = listOf(
        // ── PDF Tools (14) ─────────────────────────────────────────────────
        ToolDefinition(
            id = ToolIds.PDF_EDIT_SIGN,
            titleRes = R.string.tool_pdf_edit_sign_title,
            subtitleRes = R.string.tool_pdf_edit_sign_desc,
            keywordsRes = R.string.tool_pdf_edit_sign_kw,
            iconRes = R.drawable.ic_edit,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = false,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_IMAGES_TO_PDF,
            titleRes = R.string.tool_pdf_images_to_pdf_title,
            subtitleRes = R.string.tool_pdf_images_to_pdf_desc,
            keywordsRes = R.string.tool_pdf_images_to_pdf_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.PDF_MERGE,
            titleRes = R.string.tool_pdf_merge_title,
            subtitleRes = R.string.tool_pdf_merge_desc,
            keywordsRes = R.string.tool_pdf_merge_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_SPLIT,
            titleRes = R.string.tool_pdf_split_title,
            subtitleRes = R.string.tool_pdf_split_desc,
            keywordsRes = R.string.tool_pdf_split_kw,
            iconRes = R.drawable.ic_cut,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_LOCK_UNLOCK,
            titleRes = R.string.tool_pdf_lock_unlock_title,
            subtitleRes = R.string.tool_pdf_lock_unlock_desc,
            keywordsRes = R.string.tool_pdf_lock_unlock_kw,
            iconRes = R.drawable.ic_lock,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.PDF_TO_WORD,
            titleRes = R.string.tool_pdf_to_word_title,
            subtitleRes = R.string.tool_pdf_to_word_desc,
            keywordsRes = R.string.tool_pdf_to_word_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.WORD_TO_PDF,
            titleRes = R.string.tool_word_to_pdf_title,
            subtitleRes = R.string.tool_word_to_pdf_desc,
            keywordsRes = R.string.tool_word_to_pdf_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = WORD_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_TO_IMAGES,
            titleRes = R.string.tool_pdf_to_images_title,
            subtitleRes = R.string.tool_pdf_to_images_desc,
            keywordsRes = R.string.tool_pdf_to_images_kw,
            iconRes = R.drawable.ic_file_image,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_OCR_SEARCHABLE,
            titleRes = R.string.tool_pdf_ocr_title,
            subtitleRes = R.string.tool_pdf_ocr_desc,
            keywordsRes = R.string.tool_pdf_ocr_kw,
            iconRes = R.drawable.ic_scanner,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_WATERMARK,
            titleRes = R.string.tool_pdf_watermark_title,
            subtitleRes = R.string.tool_pdf_watermark_desc,
            keywordsRes = R.string.tool_pdf_watermark_kw,
            iconRes = R.drawable.ic_brush_watermark,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_CROP_MARGINS,
            titleRes = R.string.tool_pdf_crop_title,
            subtitleRes = R.string.tool_pdf_crop_desc,
            keywordsRes = R.string.tool_pdf_crop_kw,
            iconRes = R.drawable.ic_crop,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_REMOVE_BLANK,
            titleRes = R.string.tool_pdf_remove_blank_title,
            subtitleRes = R.string.tool_pdf_remove_blank_desc,
            keywordsRes = R.string.tool_pdf_remove_blank_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.PDF_EXTRACT_IMAGES,
            titleRes = R.string.tool_pdf_extract_images_title,
            subtitleRes = R.string.tool_pdf_extract_images_desc,
            keywordsRes = R.string.tool_pdf_extract_images_kw,
            iconRes = R.drawable.ic_file_image,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = PDF_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),
        ToolDefinition(
            id = ToolIds.MARKDOWN_TO_PDF,
            titleRes = R.string.tool_markdown_to_pdf_title,
            subtitleRes = R.string.tool_markdown_to_pdf_desc,
            keywordsRes = R.string.tool_markdown_to_pdf_kw,
            iconRes = R.drawable.ic_file_pdf,
            category = ToolCategory.PDF,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = MARKDOWN_EXTENSIONS,
            tvSupported = true,
            phase = 2
        ),

        // ── Image Tools (8) ────────────────────────────────────────────────
        ToolDefinition(
            id = ToolIds.IMG_EXACT_SIZE,
            titleRes = R.string.tool_img_exact_size_title,
            subtitleRes = R.string.tool_img_exact_size_desc,
            keywordsRes = R.string.tool_img_exact_size_kw,
            iconRes = R.drawable.ic_compress_image,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.IMG_RESIZE,
            titleRes = R.string.tool_img_resize_title,
            subtitleRes = R.string.tool_img_resize_desc,
            keywordsRes = R.string.tool_img_resize_kw,
            iconRes = R.drawable.ic_crop,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.IMG_REMOVE_BG,
            titleRes = R.string.tool_img_remove_bg_title,
            subtitleRes = R.string.tool_img_remove_bg_desc,
            keywordsRes = R.string.tool_img_remove_bg_kw,
            iconRes = R.drawable.ic_canvas_edit,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 3
        ),
        ToolDefinition(
            id = ToolIds.IMG_CONVERT,
            titleRes = R.string.tool_img_convert_title,
            subtitleRes = R.string.tool_img_convert_desc,
            keywordsRes = R.string.tool_img_convert_kw,
            iconRes = R.drawable.ic_file_image,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.IMG_OCR_COPY_TEXT,
            titleRes = R.string.tool_img_ocr_title,
            subtitleRes = R.string.tool_img_ocr_desc,
            keywordsRes = R.string.tool_img_ocr_kw,
            iconRes = R.drawable.ic_scanner,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 3
        ),
        ToolDefinition(
            id = ToolIds.IMG_QR_SCAN,
            titleRes = R.string.tool_img_qr_scan_title,
            subtitleRes = R.string.tool_img_qr_scan_desc,
            keywordsRes = R.string.tool_img_qr_scan_kw,
            iconRes = R.drawable.ic_scanner,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 3
        ),
        ToolDefinition(
            id = ToolIds.IMG_COLLAGE,
            titleRes = R.string.tool_img_collage_title,
            subtitleRes = R.string.tool_img_collage_desc,
            keywordsRes = R.string.tool_img_collage_kw,
            iconRes = R.drawable.ic_photo_video,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 3
        ),
        ToolDefinition(
            id = ToolIds.IMG_REMOVE_LOCATION,
            titleRes = R.string.tool_img_remove_location_title,
            subtitleRes = R.string.tool_img_remove_location_desc,
            keywordsRes = R.string.tool_img_remove_location_kw,
            iconRes = R.drawable.ic_exif_cleaner,
            category = ToolCategory.IMAGE,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = false,
            phase = 1
        ),

        // ── Video Tools (7) ────────────────────────────────────────────────
        ToolDefinition(
            id = ToolIds.VID_TRIM,
            titleRes = R.string.tool_vid_trim_title,
            subtitleRes = R.string.tool_vid_trim_desc,
            keywordsRes = R.string.tool_vid_trim_kw,
            iconRes = R.drawable.ic_cut,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_JOIN,
            titleRes = R.string.tool_vid_join_title,
            subtitleRes = R.string.tool_vid_join_desc,
            keywordsRes = R.string.tool_vid_join_kw,
            iconRes = R.drawable.ic_file_video,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_CROP,
            titleRes = R.string.tool_vid_crop_title,
            subtitleRes = R.string.tool_vid_crop_desc,
            keywordsRes = R.string.tool_vid_crop_kw,
            iconRes = R.drawable.ic_crop,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_ROTATE,
            titleRes = R.string.tool_vid_rotate_title,
            subtitleRes = R.string.tool_vid_rotate_desc,
            keywordsRes = R.string.tool_vid_rotate_kw,
            iconRes = R.drawable.ic_rotate_right,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_REMOVE_AUDIO,
            titleRes = R.string.tool_vid_remove_audio_title,
            subtitleRes = R.string.tool_vid_remove_audio_desc,
            keywordsRes = R.string.tool_vid_remove_audio_kw,
            iconRes = R.drawable.ic_mic_off,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_SPEED,
            titleRes = R.string.tool_vid_speed_title,
            subtitleRes = R.string.tool_vid_speed_desc,
            keywordsRes = R.string.tool_vid_speed_kw,
            iconRes = R.drawable.ic_speed,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),
        ToolDefinition(
            id = ToolIds.VID_TO_GIF,
            titleRes = R.string.tool_vid_to_gif_title,
            subtitleRes = R.string.tool_vid_to_gif_desc,
            keywordsRes = R.string.tool_vid_to_gif_kw,
            iconRes = R.drawable.ic_gif,
            category = ToolCategory.VIDEO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 4
        ),

        // ── Audio Tools (7) ────────────────────────────────────────────────
        ToolDefinition(
            id = ToolIds.AUD_VIDEO_TO_MP3,
            titleRes = R.string.tool_aud_video_to_mp3_title,
            subtitleRes = R.string.tool_aud_video_to_mp3_desc,
            keywordsRes = R.string.tool_aud_video_to_mp3_kw,
            iconRes = R.drawable.ic_audio_track,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.AUD_CUT,
            titleRes = R.string.tool_aud_cut_title,
            subtitleRes = R.string.tool_aud_cut_desc,
            keywordsRes = R.string.tool_aud_cut_kw,
            iconRes = R.drawable.ic_cut,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = AUDIO_EXTENSIONS,
            tvSupported = true,
            phase = 5
        ),
        ToolDefinition(
            id = ToolIds.AUD_CONVERT,
            titleRes = R.string.tool_aud_convert_title,
            subtitleRes = R.string.tool_aud_convert_desc,
            keywordsRes = R.string.tool_aud_convert_kw,
            iconRes = R.drawable.ic_file_audio,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = AUDIO_EXTENSIONS + VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.AUD_JOIN,
            titleRes = R.string.tool_aud_join_title,
            subtitleRes = R.string.tool_aud_join_desc,
            keywordsRes = R.string.tool_aud_join_kw,
            iconRes = R.drawable.ic_music,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = AUDIO_EXTENSIONS,
            tvSupported = true,
            phase = 5
        ),
        ToolDefinition(
            id = ToolIds.AUD_REMOVE_SILENCE,
            titleRes = R.string.tool_aud_remove_silence_title,
            subtitleRes = R.string.tool_aud_remove_silence_desc,
            keywordsRes = R.string.tool_aud_remove_silence_kw,
            iconRes = R.drawable.ic_mic_off,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = AUDIO_EXTENSIONS,
            tvSupported = true,
            phase = 5
        ),
        ToolDefinition(
            id = ToolIds.AUD_SPEED_PITCH,
            titleRes = R.string.tool_aud_speed_pitch_title,
            subtitleRes = R.string.tool_aud_speed_pitch_desc,
            keywordsRes = R.string.tool_aud_speed_pitch_kw,
            iconRes = R.drawable.ic_speed,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = AUDIO_EXTENSIONS,
            tvSupported = true,
            phase = 5
        ),
        ToolDefinition(
            id = ToolIds.AUD_VOICE_CLEANER,
            titleRes = R.string.tool_aud_voice_cleaner_title,
            subtitleRes = R.string.tool_aud_voice_cleaner_desc,
            keywordsRes = R.string.tool_aud_voice_cleaner_kw,
            iconRes = R.drawable.ic_mic,
            category = ToolCategory.AUDIO,
            inputMode = ToolInputMode.SINGLE_FILE,
            allowedExtensions = AUDIO_EXTENSIONS + VIDEO_EXTENSIONS,
            tvSupported = true,
            phase = 5
        ),

        // ── Existing UFM Utilities (4) ─────────────────────────────────────
        ToolDefinition(
            id = ToolIds.UTIL_SCANNER,
            titleRes = R.string.tool_util_scanner_title,
            subtitleRes = R.string.tool_util_scanner_desc,
            keywordsRes = R.string.tool_util_scanner_kw,
            iconRes = R.drawable.ic_scanner,
            category = ToolCategory.UTILITY,
            inputMode = ToolInputMode.NONE,
            allowedExtensions = emptySet(),
            tvSupported = false,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.UTIL_GIF_CREATOR,
            titleRes = R.string.tool_util_gif_creator_title,
            subtitleRes = R.string.tool_util_gif_creator_desc,
            keywordsRes = R.string.tool_util_gif_creator_kw,
            iconRes = R.drawable.ic_gif,
            category = ToolCategory.UTILITY,
            inputMode = ToolInputMode.MULTI_FILE,
            allowedExtensions = IMAGE_EXTENSIONS,
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.UTIL_ANALYZER,
            titleRes = R.string.tool_util_analyzer_title,
            subtitleRes = R.string.tool_util_analyzer_desc,
            keywordsRes = R.string.tool_util_analyzer_kw,
            iconRes = R.drawable.ic_tools_hub,
            category = ToolCategory.UTILITY,
            inputMode = ToolInputMode.NONE,
            allowedExtensions = emptySet(),
            tvSupported = true,
            phase = 1
        ),
        ToolDefinition(
            id = ToolIds.UTIL_VAULT,
            titleRes = R.string.tool_util_vault_title,
            subtitleRes = R.string.tool_util_vault_desc,
            keywordsRes = R.string.tool_util_vault_kw,
            iconRes = R.drawable.ic_security_lock,
            category = ToolCategory.UTILITY,
            inputMode = ToolInputMode.NONE,
            allowedExtensions = emptySet(),
            tvSupported = true,
            phase = 1
        )
    )

    fun findById(id: String): ToolDefinition? = allTools.firstOrNull { it.id == id }
}
