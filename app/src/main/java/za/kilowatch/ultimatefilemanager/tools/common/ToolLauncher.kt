package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.content.Intent
import android.widget.Toast
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.scanner.DocumentScannerActivity
import za.kilowatch.ultimatefilemanager.storage.StorageAnalyzerActivity
import za.kilowatch.ultimatefilemanager.storage.VaultActivity
import za.kilowatch.ultimatefilemanager.tools.audio.AudioConvertActivity
import za.kilowatch.ultimatefilemanager.tools.audio.AudioToolsActivity
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.image.BackgroundRemoverActivity
import za.kilowatch.ultimatefilemanager.tools.image.ImageOcrActivity
import za.kilowatch.ultimatefilemanager.tools.image.PhotoCollageActivity
import za.kilowatch.ultimatefilemanager.tools.image.PhotoQrScannerActivity
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfEditSignActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfLockUnlockActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfMergeSplitActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfPageToolsActivity
import za.kilowatch.ultimatefilemanager.tools.video.VideoToolsActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity
import za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity
import za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity

/**
 * Shared launcher for all Tools Hub tools (40 tools across PDF, Image, Video, Audio, and Utility).
 * Used by ToolsHubActivity, Main Menu pinned tool tiles (StorageBrowserActivity),
 * CustomTileActivity, and StorageTileActionHandler.
 */
object ToolLauncher {

    fun buildIntent(
        context: Context,
        toolId: String,
        preselectedPaths: ArrayList<String> = arrayListOf()
    ): Intent? = when (toolId) {
        // ── Existing / Extended Tools ──────────────────────────────────
        ToolIds.IMG_EXACT_SIZE -> Intent(context, ImageCompressActivity::class.java).apply {
            putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, preselectedPaths)
            putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_EXACT_SIZE)
        }
        ToolIds.IMG_RESIZE -> Intent(context, ImageCompressActivity::class.java).apply {
            putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, preselectedPaths)
            putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_RESIZE)
        }
        ToolIds.IMG_CONVERT -> Intent(context, ImageCompressActivity::class.java).apply {
            putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, preselectedPaths)
            putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_CONVERT)
        }
        ToolIds.IMG_REMOVE_LOCATION -> Intent(context, ExifToolsActivity::class.java).apply {
            putStringArrayListExtra(ExifToolsActivity.EXTRA_FILE_PATHS, preselectedPaths)
            putExtra(ExifToolsActivity.EXTRA_INITIAL_TAB, 1)
            putExtra(ExifToolsActivity.EXTRA_CLEAN_PRESET, ExifToolsActivity.PRESET_GPS_ONLY)
        }
        ToolIds.PDF_LOCK_UNLOCK -> Intent(context, PdfLockUnlockActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.AUD_VIDEO_TO_MP3 -> Intent(context, AudioConvertActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
            putExtra(AudioConvertActivity.EXTRA_DEFAULT_FORMAT, "mp3")
            putExtra(AudioConvertActivity.EXTRA_TITLE_OVERRIDE, context.getString(R.string.tool_aud_video_to_mp3_title))
        }
        ToolIds.AUD_CONVERT -> Intent(context, AudioConvertActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }

        // ── PDF Suite ──────────────────────────────────────────────────
        ToolIds.PDF_EDIT_SIGN -> Intent(context, PdfEditSignActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.PDF_MERGE -> Intent(context, PdfMergeSplitActivity::class.java).apply {
            putExtra(PdfMergeSplitActivity.EXTRA_MODE, PdfMergeSplitActivity.MODE_MERGE)
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.PDF_SPLIT -> Intent(context, PdfMergeSplitActivity::class.java).apply {
            putExtra(PdfMergeSplitActivity.EXTRA_MODE, PdfMergeSplitActivity.MODE_SPLIT)
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.PDF_IMAGES_TO_PDF,
        ToolIds.PDF_TO_WORD,
        ToolIds.WORD_TO_PDF,
        ToolIds.PDF_TO_IMAGES,
        ToolIds.PDF_OCR_SEARCHABLE,
        ToolIds.PDF_WATERMARK,
        ToolIds.PDF_CROP_MARGINS,
        ToolIds.PDF_REMOVE_BLANK,
        ToolIds.PDF_EXTRACT_IMAGES,
        ToolIds.MARKDOWN_TO_PDF -> Intent(context, PdfPageToolsActivity::class.java).apply {
            putExtra(PdfPageToolsActivity.EXTRA_TOOL_ID, toolId)
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }

        // ── Image Suite ────────────────────────────────────────────────
        ToolIds.IMG_REMOVE_BG -> Intent(context, BackgroundRemoverActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.IMG_OCR_COPY_TEXT -> Intent(context, ImageOcrActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.IMG_QR_SCAN -> Intent(context, PhotoQrScannerActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }
        ToolIds.IMG_COLLAGE -> Intent(context, PhotoCollageActivity::class.java).apply {
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }

        // ── Video Suite ────────────────────────────────────────────────
        ToolIds.VID_TRIM,
        ToolIds.VID_JOIN,
        ToolIds.VID_CROP,
        ToolIds.VID_ROTATE,
        ToolIds.VID_REMOVE_AUDIO,
        ToolIds.VID_SPEED,
        ToolIds.VID_TO_GIF -> Intent(context, VideoToolsActivity::class.java).apply {
            putExtra(VideoToolsActivity.EXTRA_TOOL_ID, toolId)
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }

        // ── Audio Suite ────────────────────────────────────────────────
        ToolIds.AUD_CUT,
        ToolIds.AUD_JOIN,
        ToolIds.AUD_REMOVE_SILENCE,
        ToolIds.AUD_SPEED_PITCH,
        ToolIds.AUD_VOICE_CLEANER -> Intent(context, AudioToolsActivity::class.java).apply {
            putExtra(AudioToolsActivity.EXTRA_TOOL_ID, toolId)
            putStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS, preselectedPaths)
        }

        // ── Existing UFM Utilities ─────────────────────────────────────
        ToolIds.UTIL_SCANNER -> Intent(context, DocumentScannerActivity::class.java)
        ToolIds.UTIL_GIF_CREATOR -> Intent(context, GifCreatorActivity::class.java).apply {
            putStringArrayListExtra(GifCreatorActivity.EXTRA_FILE_PATHS, preselectedPaths)
        }
        ToolIds.UTIL_ANALYZER -> Intent(context, StorageAnalyzerActivity::class.java)
        ToolIds.UTIL_VAULT -> Intent(context, VaultActivity::class.java)

        else -> null
    }

    fun launch(
        context: Context,
        toolId: String,
        preselectedPaths: ArrayList<String> = arrayListOf()
    ): Boolean {
        if (toolId == ToolIds.UTIL_SCANNER && DeviceUtils.isTvDevice(context)) return false
        val intent = buildIntent(context, toolId, preselectedPaths) ?: return false
        if (context !is android.app.Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ToolPreferencesManager.recordToolUsed(context, toolId)
        if (toolId == ToolIds.IMG_REMOVE_LOCATION && DeviceUtils.isTvDevice(context)) {
            Toast.makeText(context, R.string.tools_hub_mobile_optimized_badge, Toast.LENGTH_SHORT).show()
        }
        context.startActivity(intent)
        return true
    }
}
