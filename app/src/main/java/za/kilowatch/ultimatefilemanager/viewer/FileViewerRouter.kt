package za.kilowatch.ultimatefilemanager.viewer

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.CheckBox
import android.webkit.MimeTypeMap
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager
import za.kilowatch.ultimatefilemanager.util.MimeTypeHelper

/**
 * Central routing helper that dispatches file opens to built-in viewer activities.
 * When external apps can also handle the file, shows a premium choice dialog.
 * Returns false for unsupported types so callers can fall back to ACTION_VIEW.
 */
object FileViewerRouter {

    // ── Plain text / code ────────────────────────────────────────────────────
    // NOTE: keep in sync with LanguageRegistry.kt — every extension that
    // supports syntax highlighting must be listed here so the file is
    // routed to TextViewerActivity.
    val TEXT_EXTENSIONS = setOf(
        // Core text
        "txt", "log", "rtf",
        // Config / data
        "json", "xml", "yaml", "yml", "toml", "properties", "ini", "cfg", "conf",
        "xsd", "xsl", "xslt", "plist", "svg",
        // Web
        "html", "htm", "xhtml", "css", "scss", "less", "sass",
        "js", "mjs", "cjs", "jsx", "tsx",
        // Scripting
        "py", "pyw", "pyx", "pxd", "pyi", "rb", "erb", "rhtml", "rxml", "rjs",
        "rake", "gemspec", "php", "phtml", "php3", "php4", "php5", "php7", "phps", "phpt",
        "pl", "pm", "t", "pod", "lua", "wlua",
        // Shell
        "sh", "bash", "zsh", "ksh", "csh", "tcsh", "bat",
        // JVM
        "java", "jav", "jsh", "kt", "kts", "ktm", "gradle",
        "cs", "csx",
        // C-family
        "c", "h", "cpp", "hpp", "cc", "hh", "cxx", "hxx", "cp", "cx",
        "c++", "h++",
        // Modern
        "go", "rs", "rlib", "swift", "swiftmodule", "dart",
        // Data
        "sql", "ddl", "dml", "pks", "pkb", "fnc", "prc", "trg", "vw",
        // Playlists / Media lists
        "m3u", "m3u8",
        // Docs
        "md", "markdown", "mdown", "mdwn"
    )

    // ── DAT (auto-detect text vs binary) ─────────────────────────────────────
    val DAT_EXTENSIONS = setOf("dat")

    // ── Subtitles ─────────────────────────────────────────────────────────────
    val SUBTITLE_EXTENSIONS = setOf(
        "srt", "vtt", "ass", "ssa", "sub", "lrc", "smi", "sami", "ttml", "sbv", "dfxp"
    )

    // ── Presentations (OOXML, Legacy PPT, OpenDocument ODP) ──────────────────
    val PRESENTATION_EXTENSIONS = setOf(
        "pptx", "pptm", "ppsx", "potx", "potm",
        "ppt", "pps", "pot",
        "odp", "fodp", "otp"
    )

    // ── Office OOXML (ZIP-based, POI XWPF/XSSF/XSLF) ────────────────────────
    private val OFFICE_OOXML_EXTENSIONS = setOf(
        "docx", "docm", "dotx", "dotm",
        "vsdx"
    )

    // ── Office legacy binary (POI HWPF/HSSF/HSLF) ───────────────────────────
    private val OFFICE_LEGACY_EXTENSIONS = setOf(
        "doc", "dot"
    )

    // ── Spreadsheet ──────────────────────────────────────────────────────────
    private val SPREADSHEET_EXTENSIONS = setOf(
        "xls", "xlsx", "csv", "xlsm", "xltx", "xltm", "xlt", "xlsb"
    )

    // ── Camera RAW (canonical 27-extension set used app-wide) ────────────────
    val RAW_EXTENSIONS = setOf(
        "dng", "cr2", "cr3", "crw", "nef", "nrw", "arw", "srf", "sr2",
        "raf", "rw2", "orf", "pef", "ptx", "srw", "x3f", "erf",
        "kdc", "dcr", "k25", "mrw", "mos", "mef", "3fr", "rwl", "iiq", "raw"
    )

    // ── Images ───────────────────────────────────────────────────────────────
    val IMAGE_EXTENSIONS = setOf(
        // Common lossy
        "jpg", "jpeg",
        // Lossless / transparency
        "png", "apng",
        // Animated
        "gif", "webp",
        // Modern compressed & HDR
        "heic", "heif", "hif", "avif", "avifs", "jxl", "hdr", "exr",
        // Legacy & Bitmaps
        "bmp", "ico", "cur", "ani", "wbmp", "pcx", "pbm", "pgm", "ppm", "pnm",
        // Vector
        "svg", "svgz", "wmf", "emf",
        // Professional & Textures
        "tiff", "tif", "tga", "targa", "dds",
        // Design & Graphics projects
        "psd", "psb", "ai", "xcf", "kra", "clip",
        // Stereoscopic 3D
        "mpo", "jps", "pns"
    ) + RAW_EXTENSIONS

    // ── PDF ──────────────────────────────────────────────────────────────────
    private val PDF_EXTENSIONS = setOf("pdf")

    // ── EPUB (e-books) ────────────────────────────────────────────────────────
    private val EPUB_EXTENSIONS = setOf("epub")

    // ── Archives ─────────────────────────────────────────────────────────────
    private val ZIP_EXTENSIONS = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.SUPPORTED_ARCHIVE_EXTENSIONS
    private val PACKAGE_EXTENSIONS = za.kilowatch.ultimatefilemanager.util.ApkIconHelper.PACKAGE_EXTENSIONS

    // ── Audio ─────────────────────────────────────────────────────────────────
    val AUDIO_EXTENSIONS = setOf(
        // Standard Web & Mobile Audio
        "mp3", "wav", "ogg", "oga", "m4a", "m4b", "m4p", "aac", "flac", "alac", "opus", "wma",
        // Surround & Cinema Audio
        "eac3", "ec3", "ac3", "dts", "dtshd", "truehd", "thd", "mka",
        // Audiophile, Lossless & Voice
        "aiff", "aif", "aifc", "ape", "wv", "amr", "awb", "voc", "au", "snd", "qcp", "ra", "ram",
        // MIDI & Trackers
        "mid", "midi", "kar", "rmi", "mod", "xm", "it", "s3m"
    )

    // ── Video ─────────────────────────────────────────────────────────────────
    val VIDEO_EXTENSIONS = setOf(
        // Standard Web & Media containers
        "mp4", "mkv", "avi", "mov", "wmv", "webm", "flv", "3gp", "ts",
        // Motion JPEG
        "mjpeg", "mjpg", "mjp",
        // Apple & Mobile video
        "m4v", "qt", "3g2", "3gp2",
        // Camcorder & Transport streams
        "m2ts", "mts", "m2t", "tp", "trp",
        // DVD & MPEG streams
        "vob", "evo", "mpg", "mpeg", "mpe", "m1v", "m2v", "mpv",
        // Flash, Ogg & Windows Media
        "f4v", "ogv", "ogm", "rm", "rmvb", "asf", "wm",
        // Professional, Broadcast & Camcorder
        "mxf", "dv", "divx", "xvid", "mk3d"
    )

    val DOWNLOAD_EXTENSIONS: Set<String> = setOf("torrent")

    /** All extensions this router can handle internally. */
    val ALL_SUPPORTED: Set<String> = TEXT_EXTENSIONS + SUBTITLE_EXTENSIONS +
        PRESENTATION_EXTENSIONS + DAT_EXTENSIONS +
        OFFICE_OOXML_EXTENSIONS + OFFICE_LEGACY_EXTENSIONS + SPREADSHEET_EXTENSIONS +
        IMAGE_EXTENSIONS + PDF_EXTENSIONS + EPUB_EXTENSIONS + ZIP_EXTENSIONS +
        AUDIO_EXTENSIONS + VIDEO_EXTENSIONS + PACKAGE_EXTENSIONS + DOWNLOAD_EXTENSIONS

    fun canOpenInternally(extension: String): Boolean =
        extension.lowercase() in ALL_SUPPORTED

    /**
     * True when [name] is a dot-config dotfile that should be treated as text:
     * a filename starting with "." that either has no further dot (an
     * extensionless dotfile like `.htaccess`, `.gitignore`) or belongs to the
     * `.env.*` family (e.g. `.env.local`, `.env.production`).
     *
     * Case-insensitive and matched on the full filename — NOT the extension —
     * because `.env` resolves to extension "env" and `.env.local` to "local".
     */
    fun isDotConfigFile(name: String): Boolean =
        DocumentThumbnailPolicy.isDotConfigFile(name)

    fun isAudio(extension: String): Boolean = extension.lowercase() in AUDIO_EXTENSIONS
    fun isVideo(extension: String): Boolean = extension.lowercase() in VIDEO_EXTENSIONS

    /** Canonical set of document & readable file extensions eligible for first-page thumbnails. */
    val DOCUMENT_THUMBNAIL_EXTENSIONS: Set<String> = DocumentThumbnailPolicy.DOCUMENT_THUMBNAIL_EXTENSIONS

    fun isDocumentThumbnailSupported(extension: String, fileName: String = ""): Boolean =
        DocumentThumbnailPolicy.isDocumentThumbnailSupported(extension, fileName)

    fun getDocumentThumbnailCategory(extension: String, fileName: String = ""): DocumentThumbCategory? =
        DocumentThumbnailPolicy.getCategory(extension, fileName)


    /**
     * Opens the file. If a built-in viewer is available AND external apps exist,
     * shows a premium choice dialog. Otherwise opens directly.
     * @param transitionView Optional view whose bounds are used as the shared element
     *    for the enter transition into [ImageViewerActivity]. Pass null to skip.
     * @return true if handled (dialog shown or viewer launched), false if caller should fall back.
     */
    fun openFile(context: Context, file: File, transitionView: android.view.View? = null, isNetwork: Boolean = false, onCancel: (() -> Unit)? = null): Boolean {
        val ext = file.extension.lowercase()
        if (ext == "torrent") {
            val intent = Intent(context, za.kilowatch.ultimatefilemanager.download.DownloadManagerActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = try {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                } catch (_: Exception) {
                    Uri.fromFile(file)
                }
                putExtra("extra_torrent_path", file.absolutePath)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            return true
        }

        if (ext !in ALL_SUPPORTED && !isDotConfigFile(file.name)) {
            if (hasExternalHandler(context, file)) {
                showOpenWithDialog(context, file, isNetwork = isNetwork, onCancel = onCancel)
                return true
            } else if (context is androidx.fragment.app.FragmentActivity) {
                val sheet = OpenAsBottomSheet.newInstance(file.absolutePath, file.name, isNetwork)
                sheet.onCancelCallback = onCancel
                sheet.show(context.supportFragmentManager, OpenAsBottomSheet.TAG)
                return true
            }
            return false
        }

        // Check for saved default preference (local vs network context)
        val defaultAction = DefaultOpenManager.getDefaultAction(context, ext, isNetwork = isNetwork)
        if (defaultAction != DefaultOpenManager.Action.ASK) {
            when (defaultAction) {
                DefaultOpenManager.Action.INTERNAL -> {
                    // Forward transitionView so the shared element animation still fires
                    openInBuiltInViewer(context, file, transitionView)
                    return true
                }
                DefaultOpenManager.Action.EXTERNAL -> {
                    val preferred = DefaultOpenManager.getPreferredPackage(context, ext, isNetwork = isNetwork)
                    openWithExternalApp(
                        context, file,
                        preferredPackage = preferred,
                        // If the user chose EXTERNAL but we don't know which app yet,
                        // keep remember=true so the callback saves it this time.
                        remember = preferred == null,
                        extension = ext,
                        isNetwork = isNetwork
                    )
                    return true
                }
                DefaultOpenManager.Action.PLAYER -> {
                    openInPlayer(context, file)
                    return true
                }
                DefaultOpenManager.Action.SLIDESHOW -> {
                    openInSlideShow(context, file)
                    return true
                }
                else -> {} // ASK is excluded by the outer check; other actions are no-ops
            }
        }

        // Check if external apps can handle this file
        val hasExternalApps = hasExternalHandler(context, file)

        if (hasExternalApps) {
            // Show choice dialog
            showOpenWithDialog(context, file, isNetwork = isNetwork, onCancel = onCancel)
        } else {
            // No external apps — open directly in built-in viewer
            openInBuiltInViewer(context, file, transitionView)
        }
        return true
    }

    /**
     * Opens a staged protected file through the standard routing flow (respecting DefaultOpenManager,
     * built-in viewers, and Open With external apps) while carrying original-path metadata for
     * display, save-back, and immediate cleanup on built-in viewer finish.
     */
    fun openProtectedStagedFile(
        context: Context,
        handle: za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.StagedFileHandle,
        transitionView: android.view.View? = null
    ): Boolean {
        if (stagedHandlesByPath.size >= 32) {
            stagedHandlesByPath.clear()
        }
        stagedHandlesByPath[handle.stagedFile.absolutePath] = handle
        return openFile(context, handle.stagedFile, transitionView = transitionView)
    }

    private val stagedHandlesByPath = java.util.concurrent.ConcurrentHashMap<
        String,
        za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.StagedFileHandle
    >()

    private fun resolveProtectedExtras(file: File): Triple<String?, String?, String?> {
        stagedHandlesByPath.remove(file.absolutePath)?.let { h ->
            return Triple(h.originalPath, h.backend.name, h.stagedFile.absolutePath)
        }
        val protectedOrig = za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager
            .getOriginalPathForStagedPath(file.absolutePath)
        if (protectedOrig != null) {
            val backendName = za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager
                .getBackendForStagedPath(file.absolutePath)?.name
            return Triple(protectedOrig, backendName, file.absolutePath)
        }
        val rootOrig = za.kilowatch.ultimatefilemanager.storage.RootStagingManager
            .getOriginalPathForStagedPath(file.absolutePath)
        if (rootOrig != null) {
            return Triple(rootOrig, za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.ProtectedBackend.ROOT.name, file.absolutePath)
        }
        return Triple(null, null, null)
    }

    /**
     * Opens the file directly in the appropriate built-in viewer (no dialog).
     */
    fun openInBuiltInViewer(
        context: Context,
        file: File,
        transitionView: android.view.View? = null,
        contentUri: Uri? = null,
        startInEditMode: Boolean = false,
        isExternal: Boolean = false
    ) {
        val ext = file.extension.lowercase()
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, file)
        val effectiveContentUri = contentUri ?: if (isSaf) {
            (file as? za.kilowatch.ultimatefilemanager.storage.SafFile)?.documentUri ?: za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(context, file.absolutePath)
        } else null

        if (ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS || ext == "svg" || ext == "svgz") {
            openInPlayer(context, file, effectiveContentUri, isExternal)
            return
        }

        val intent = when (ext) {
            in IMAGE_EXTENSIONS -> Intent(context, ImageViewerActivity::class.java)
            in PDF_EXTENSIONS   -> Intent(context, PdfViewerActivity::class.java)
            in EPUB_EXTENSIONS  -> Intent(context, EpubViewerActivity::class.java)
            in PRESENTATION_EXTENSIONS -> Intent(context, PresentationViewerActivity::class.java)
            "zip" -> Intent(context, ZipViewerActivity::class.java)
            "7z", in ZIP_EXTENSIONS -> Intent(context, SevenZipViewerActivity::class.java)
            in SPREADSHEET_EXTENSIONS -> Intent(context, SpreadsheetViewerActivity::class.java)
            in SUBTITLE_EXTENSIONS, in TEXT_EXTENSIONS, in DAT_EXTENSIONS, in OFFICE_OOXML_EXTENSIONS, in OFFICE_LEGACY_EXTENSIONS ->
                textViewerIntent(context)
            in PACKAGE_EXTENSIONS ->
                Intent(context, za.kilowatch.ultimatefilemanager.ui.PackageInstallerActivity::class.java).apply {
                    data = effectiveContentUri ?: contentUri ?: Uri.fromFile(file)
                }
            // Dot-config dotfiles (e.g. .env, .htaccess) have a misleading or
            // empty extension, so route them to the text viewer by filename.
            else -> if (isDotConfigFile(file.name)) {
                textViewerIntent(context)
            } else {
                return
            }
        }
        intent.putExtra(EXTRA_FILE_PATH, file.absolutePath)
        val (protectedOrigPath, protectedBackend, protectedStagedPath) = resolveProtectedExtras(file)
        intent.putExtra(
            EXTRA_FILE_NAME,
            if (protectedOrigPath != null) File(protectedOrigPath).name else file.name
        )
        if (protectedOrigPath != null) {
            intent.putExtra(EXTRA_PROTECTED_ORIGINAL_PATH, protectedOrigPath)
            if (protectedBackend != null) intent.putExtra(EXTRA_PROTECTED_BACKEND, protectedBackend)
            if (protectedStagedPath != null) intent.putExtra(EXTRA_PROTECTED_STAGED_PATH, protectedStagedPath)
        }
        if (effectiveContentUri != null) {
            intent.putExtra(EXTRA_CONTENT_URI, effectiveContentUri.toString())
        }
        if (startInEditMode) {
            intent.putExtra(EXTRA_START_IN_EDIT_MODE, true)
        }
        if (isExternal) {
            intent.putExtra(EXTRA_IS_EXTERNAL_OPEN, true)
        }

        // Launch directly without an unmatched shared-element transition: ImageViewerActivity
        // does not register a target transitionName, and running makeSceneTransitionAnimation
        // without one hides the source icon and flashes the window backdrop before the image opens.
        context.startActivity(intent)
    }

    /** Intent for the built-in plain-text / code viewer. */
    private fun textViewerIntent(context: Context): Intent =
        Intent(context, TextViewerActivity::class.java)

    /**
     * Opens the file in UFMPlayerActivity (ExoPlayer). The initial media file launches
     * immediately without blocking the main looper on filesystem scans; sibling tracks
     * are discovered asynchronously on Dispatchers.IO in the background.
     */
    fun openInPlayer(
        context: Context,
        file: File,
        contentUri: Uri? = null,
        isExternal: Boolean = false,
        forceOpen: Boolean = false
    ) {
        val ext = file.extension.lowercase()
        val isSvg = ext == "svg" || ext == "svgz"
        if (!forceOpen && ext !in AUDIO_EXTENSIONS && ext !in VIDEO_EXTENSIONS && !isSvg) return

        val paths = listOf(file.absolutePath)
        val cacheKey = PlaylistCache.put(paths)
        val (protectedOrigPath, protectedBackend, protectedStagedPath) = resolveProtectedExtras(file)
        val intent = Intent(context, UFMPlayerActivity::class.java).apply {
            putExtra(EXTRA_FILE_PATH, file.absolutePath)
            putExtra("initialPath", file.absolutePath)
            putExtra("initialSize", file.length())
            putExtra("playlistCacheKey", cacheKey)
            putExtra("playlistDir", file.parent ?: "") // fallback scan dir
            if (contentUri != null) putExtra(EXTRA_CONTENT_URI, contentUri.toString())
            if (isExternal) putExtra(EXTRA_IS_EXTERNAL_OPEN, true)
            if (protectedOrigPath != null) {
                putExtra(EXTRA_PROTECTED_ORIGINAL_PATH, protectedOrigPath)
                if (protectedBackend != null) putExtra(EXTRA_PROTECTED_BACKEND, protectedBackend)
                if (protectedStagedPath != null) putExtra(EXTRA_PROTECTED_STAGED_PATH, protectedStagedPath)
            }
        }
        context.startActivity(intent)
    }

    /**
     * Opens the file in SlideShowActivity. If [filesToConsider] is provided (e.g. from an
     * existing in-memory directory list), it is used as the initial playlist; otherwise,
     * the activity starts immediately with the tapped image and discovers siblings
     * asynchronously on Dispatchers.IO to prevent main thread ANRs.
     */
    fun openInSlideShow(context: Context, file: File, filesToConsider: List<File>? = null) {
        val paths = filesToConsider?.map { it.absolutePath } ?: listOf(file.absolutePath)
        val cacheKey = PlaylistCache.put(paths)
        val intent = Intent(context, SlideShowActivity::class.java).apply {
            putExtra(EXTRA_FILE_PATH, file.absolutePath)
            putExtra("initialPath", file.absolutePath)
            putExtra("playlistCacheKey", cacheKey)
            putExtra("playlistDir", file.parent ?: "") // fallback scan dir
        }
        context.startActivity(intent)
    }

    /**
     * Checks whether any external application can open this file type.
     */
    private fun hasExternalHandler(context: Context, file: File): Boolean {
        return try {
            val ext = file.extension.lowercase()
            val mimeType = MimeTypeHelper.getOrFallback(ext)
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, file)
            val uri: Uri = if (isSaf) {
                (file as? za.kilowatch.ultimatefilemanager.storage.SafFile)?.documentUri ?: za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(context, file.absolutePath) ?: Uri.parse(file.absolutePath)
            } else {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            val activities = context.packageManager.queryIntentActivities(
                intent, PackageManager.MATCH_DEFAULT_ONLY
            )
            activities.isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Shows a premium-styled "Open with" dialog letting the user choose
     * between UFM's built-in viewer or an external app.
     */
    fun showOpenWithDialog(context: Context, file: File, isNetwork: Boolean = false, onCancel: (() -> Unit)? = null) {
        if (context !is Activity) {
            openInBuiltInViewer(context, file)
            return
        }

        val dp = { px: Int -> (px * context.resources.displayMetrics.density).toInt() }

        // ── Theme-aware colors ──
        val bgColor      = ContextCompat.getColor(context, R.color.tv_dialog_background)
        val textPrimary  = ContextCompat.getColor(context, R.color.tv_text_primary)
        val textSecondary= ContextCompat.getColor(context, R.color.tv_text_secondary)

        // ── Dialog background ──
        val dialogBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(bgColor)
        }

        // ── Root layout ──
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = dialogBg
            setPadding(dp(24), dp(28), dp(24), dp(20))
        }

        // ── Title ──
        val title = TextView(context).apply {
            text = context.getString(R.string.open_with_1)
            textSize = 22f
            setTextColor(textPrimary)
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(title, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        // ── Filename subtitle ──
        val subtitle = TextView(context).apply {
            text = file.name
            textSize = 13f
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        root.addView(subtitle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(24) })

        // ── Remember toggle ──
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(context)
        val checkbox = com.google.android.material.materialswitch.MaterialSwitch(context).apply {
            isClickable = false
            isFocusable = false
        }
        val rememberLabel = TextView(context).apply {
            text = context.getString(R.string.remember_my_choice)
            textSize = 14f
            if (isTv) {
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_button_text_selector))
                isDuplicateParentStateEnabled = true
            } else {
                setTextColor(textSecondary)
            }
        }
        val rememberRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            if (isTv) {
                setBackgroundResource(R.drawable.selector_tv_button)
            } else {
                val outValue = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                    setBackgroundResource(outValue.resourceId)
                }
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { checkbox.isChecked = !checkbox.isChecked }
            addView(
                rememberLabel,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            )
            addView(
                checkbox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(rememberRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(16)
        })

        val ext = file.extension.lowercase()
        val isVideo = ext in VIDEO_EXTENSIONS
        val isAudio = ext in AUDIO_EXTENSIONS
        val isSvg = ext == "svg" || ext == "svgz"
        val isImage = ext in IMAGE_EXTENSIONS && !isSvg

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(root)
            .setCancelable(true)
            .create()

        // ── UFM Viewer (shown for images, documents, text, etc. — NOT audio/video/svg) ──
        if (!isVideo && !isAudio && !isSvg) {
            val ufmBtn = createChoiceButton(
                context, dp,
                icon = "📂",
                label = context.getString(R.string.ufm_viewer),
                description = context.getString(R.string.open_with_builtin_viewer),
                gradientColors = intArrayOf(
                    Color.parseColor("#0284C7"),
                    Color.parseColor("#0369A1")
                )
            ) {
                if (checkbox.isChecked) {
                    DefaultOpenManager.setDefaultAction(context, ext, isNetwork = isNetwork, DefaultOpenManager.Action.INTERNAL)
                }
                dialog.dismiss()
                openInBuiltInViewer(context, file)
            }
            root.addView(ufmBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        // ── UFM Slide Show (shown for non-SVG Images on local and SAF storage) ──
        if (isImage && !isNetwork) {
            val slideShowBtn = createChoiceButton(
                context, dp,
                icon = "🖼️",
                label = context.getString(R.string.ufm_slideshow),
                description = context.getString(R.string.ufm_slideshow_desc),
                gradientColors = intArrayOf(
                    Color.parseColor("#8B5CF6"),
                    Color.parseColor("#6D28D9")
                )
            ) {
                if (checkbox.isChecked) {
                    DefaultOpenManager.setDefaultAction(context, ext, isNetwork = isNetwork, DefaultOpenManager.Action.SLIDESHOW)
                }
                dialog.dismiss()
                openInSlideShow(context, file)
            }
            root.addView(slideShowBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        // ── UFM Media Player (shown for audio, video, and animated SVG/SVGZ) ──
        if (isVideo || isAudio || isSvg) {
            val playerBtn = createChoiceButton(
                context, dp,
                icon = "▶️",
                label = context.getString(R.string.ufm_media_player),
                description = context.getString(R.string.ufm_media_player_desc),
                gradientColors = intArrayOf(
                    Color.parseColor("#10B981"),
                    Color.parseColor("#059669")
                )
            ) {
                if (checkbox.isChecked) {
                    DefaultOpenManager.setDefaultAction(context, ext, isNetwork = isNetwork, DefaultOpenManager.Action.PLAYER)
                }
                dialog.dismiss()
                openInPlayer(context, file)
            }
            root.addView(playerBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        // ── External apps button — theme-aware neutral ──
        val externalBtn = createChoiceButton(
            context, dp,
            icon = "🔗",
            label = context.getString(R.string.external_app),
            description = context.getString(R.string.choose_another_app_to_open),
            gradientColors = intArrayOf(bgColor, bgColor),
            labelColor = textPrimary,
            descColor = textSecondary
        ) {
            val remember = checkbox.isChecked
            if (remember) {
                DefaultOpenManager.setDefaultAction(context, ext, isNetwork = isNetwork, DefaultOpenManager.Action.EXTERNAL)
            }
            dialog.dismiss()
            openWithExternalApp(context, file,
                preferredPackage = null,
                remember = remember,
                extension = ext,
                isNetwork = isNetwork
            )
        }
        root.addView(externalBtn)

        // ── Open As... (Universal modality chooser) ──
        val openAsBtn = createChoiceButton(
            context, dp,
            icon = "⚡",
            label = context.getString(R.string.open_as),
            description = context.getString(R.string.open_as_desc),
            gradientColors = intArrayOf(bgColor, bgColor),
            labelColor = textPrimary,
            descColor = textSecondary
        ) {
            dialog.dismiss()
            if (context is androidx.fragment.app.FragmentActivity) {
                val sheet = OpenAsBottomSheet.newInstance(file.absolutePath, file.name, isNetwork)
                sheet.onCancelCallback = onCancel
                sheet.show(context.supportFragmentManager, OpenAsBottomSheet.TAG)
            }
        }
        root.addView(openAsBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        if (onCancel != null) {
            dialog.setOnCancelListener { onCancel.invoke() }
        }

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()

        // Set dialog width
        dialog.window?.setLayout(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /**
     * Creates a premium choice button with gradient background, icon, label and description.
     */
    private fun createChoiceButton(
        context: Context,
        dp: (Int) -> Int,
        icon: String,
        label: String,
        description: String,
        gradientColors: IntArray,
        labelColor: Int = Color.WHITE,
        descColor: Int = Color.parseColor("#AAFFFFFF"),
        onClick: () -> Unit
    ): LinearLayout {
        val btnBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            colors = gradientColors
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
        }

        val focusedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            // FR-05: the focused fill. `#FBBF24` is byte-identical to
            // ufmFocusFill's default (#FFFBBF24 in both day and night), so with
            // the mode OFF this is the same colour it has always been.
            setColor(ColorblindPalette.focusFill(context))
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = btnBg
            setPadding(dp(16), dp(16), dp(16), dp(16))
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true

            // Icon
            val iconView = TextView(this.context).apply {
                text = icon
                textSize = 28f
            }
            addView(iconView, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = Gravity.CENTER_VERTICAL
            })

            // Text container
            val textContainer = LinearLayout(this.context).apply {
                orientation = LinearLayout.VERTICAL
            }

            val labelView = TextView(this.context).apply {
                text = label
                textSize = 16f
                setTextColor(labelColor)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
            textContainer.addView(labelView)

            val descView = TextView(this.context).apply {
                text = description
                textSize = 12f
                setTextColor(descColor)
            }
            textContainer.addView(descView)

            addView(textContainer, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // Arrow
            val arrow = TextView(this.context).apply {
                text = "›"
                textSize = 24f
                setTextColor(descColor)
            }
            addView(arrow)

            // TV focus states: yellow bg, black text when focused
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    background = focusedBg
                    labelView.setTextColor(Color.parseColor("#0F0F0F"))
                    descView.setTextColor(Color.parseColor("#333333"))
                    arrow.setTextColor(Color.parseColor("#333333"))
                } else {
                    background = btnBg
                    labelView.setTextColor(labelColor)
                    descView.setTextColor(descColor)
                    arrow.setTextColor(descColor)
                }
            }

            setOnClickListener { onClick() }
        }
    }

    /**
     * Opens the file with an external app.
     *
     * If [preferredPackage] is set and still installed, launches directly into that app.
     * Otherwise shows the system chooser, and -- when [remember] is true -- registers a
     * one-shot broadcast receiver so the chosen component is persisted for future opens.
     */
    /**
     * If [path] is a media item opened through UFM's own SAF provider on a network share or online
     * storage root (`net:<shareId>/<remote>` or `os:<storageId>/<remote>`), returns the
     * [NetworkShare] + remote path so it can be handed to an external player via the
     * local HTTP proxy (fast random-access reader) instead of the SAF content URI,
     * which external players cannot sustain on the FUSE path.
     */
    private fun resolveSafShareForExternal(context: Context, path: String): Pair<za.kilowatch.ultimatefilemanager.network.NetworkShare, String>? {
        return za.kilowatch.ultimatefilemanager.network.OnlineSafDoc.resolveSafShare(context, path)
    }

    /**
     * Opens a SAF-backed network media file in an external player via the local HTTP proxy.
     * The size stat and proxy registration run on a background thread (review fix:
     * previously they ran synchronously on the main thread via [getFileSizeSync]),
     * then the chooser is launched on the main looper. Falls back to the SAF content
     * URI if the proxy cannot be prepared.
     */
    private fun launchExternalViaProxy(
        context: Context,
        share: za.kilowatch.ultimatefilemanager.network.NetworkShare,
        remotePath: String,
        mimeType: String,
        ext: String,
        preferredPackage: String?,
        fallbackUri: Uri,
        fileSizeHint: Long = -1L
    ) {
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            var resolvedSize = fileSizeHint
            val chosenUri = runCatching {
                val remoteSize = if (fileSizeHint > 0L) {
                    fileSizeHint
                } else if (share.host == za.kilowatch.ultimatefilemanager.network.RCloneShareClient.RCLONE_HOST_MARKER) {
                    za.kilowatch.ultimatefilemanager.network.RCloneShareClient.getFileSizeSync(share, remotePath)
                } else if (share.type == za.kilowatch.ultimatefilemanager.network.ShareType.SMB) {
                    za.kilowatch.ultimatefilemanager.network.SmbShareClient.getFileSize(share, remotePath) ?: -1L
                } else {
                    val openedHandle = when (share.type) {
                        za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.SFTP, za.kilowatch.ultimatefilemanager.network.ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openRandomAccessFile(share, remotePath)
                        za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3, za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.openRandomAccessFile(share, remotePath)
                        else -> null
                    }
                    val size = openedHandle?.size ?: -1L
                    runCatching { openedHandle?.close() }
                    size
                }
                resolvedSize = remoteSize
                val url = za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer.register(share, remotePath, mimeType, remoteSize)
                if (url.isNotBlank()) Uri.parse(url) else fallbackUri
            }.getOrElse { fallbackUri }
            val fileName = remotePath.substringAfterLast('/').ifBlank { "media" }
            val resolvedMime = MediaIntentHelper.normalizeMediaMimeType(ext, mimeType)
            mainHandler.post {
                val pm = context.packageManager
                if (preferredPackage != null && runCatching { pm.getPackageInfo(preferredPackage, 0); true }.getOrDefault(false)) {
                    val direct = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(chosenUri, resolvedMime)
                        setPackage(preferredPackage)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        MediaIntentHelper.attachMediaExtras(this, fileName, resolvedSize, resolvedMime)
                    }
                    if (runCatching { context.startActivity(direct) }.isSuccess) return@post
                }
                za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                    context = context,
                    uri = chosenUri,
                    mimeType = resolvedMime,
                    fileName = fileName,
                    file = null,
                    isNetwork = true,
                    forceChooser = true
                )
            }
        }.apply {
            isDaemon = true
            name = "ufm-ext-proxy"
        }.start()
    }

    private fun openWithExternalApp(
        context: Context,
        file: File,
        preferredPackage: String? = null,
        remember: Boolean = false,
        extension: String = file.extension,
        isNetwork: Boolean = false
    ) {
        val tag = "UFM.ExternalApp"
        val ext = extension.lowercase()
        android.util.Log.d(tag, "openWithExternalApp: ext=$ext preferred=$preferredPackage remember=$remember isNetwork=$isNetwork")
        // -- Build URI --
        val mimeType: String
        val uri: Uri
        try {
            mimeType = MimeTypeHelper.getOrFallback(ext)
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, file)
            uri = if (isSaf) {
                (file as? za.kilowatch.ultimatefilemanager.storage.SafFile)?.documentUri ?: za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(context, file.absolutePath) ?: Uri.parse(file.absolutePath)
            } else if (!isNetwork && (ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS)) {
                za.kilowatch.ultimatefilemanager.viewer.openwith.MediaStoreUriResolver.resolve(context, file, mimeType)
                    ?: FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            } else {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
            android.util.Log.d(tag, "  uri=$uri  mime=$mimeType")
        } catch (e: Exception) {
            android.util.Log.e(tag, "  Failed to build URI: ${e.message}", e)
            return
        }

        // -- 0. SAF added-location media: hand external players a local HTTP proxy URL
        //        (served from the fast random-access reader) instead of the SAF content URI,
        //        which the FUSE/proxy path cannot sustain for external players.
        var effectiveUri = uri
        if ((ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS) &&
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, file)
        ) {
            resolveSafShareForExternal(context, file.absolutePath)?.let { (share, remotePath) ->
                launchExternalViaProxy(context, share, remotePath, mimeType, ext, preferredPackage, uri, file.length())
                return
            }
        }

        val resolvedMime = MediaIntentHelper.normalizeMediaMimeType(ext, mimeType)

        // Delegate to unified OpenWithManager
        // If this file was staged for viewing, mark it as external so built-in cleanup won't delete it
        stagedHandlesByPath.remove(file.absolutePath)
        za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.markAsExternalApp(context, file.absolutePath)

        za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
            context = context,
            file = file,
            uri = effectiveUri,
            mimeType = resolvedMime,
            fileName = file.name,
            isNetwork = isNetwork,
            forceChooser = (preferredPackage == null)
        )
    }

    const val EXTRA_FILE_PATH = "extra_file_path"
    const val EXTRA_FILE_NAME = "extra_file_name"
    const val EXTRA_IS_VIDEO  = "extra_is_video"
    /** Used to wire the shared element return transition in [ImageViewerActivity]. */
    const val EXTRA_TRANSITION_NAME = "extra_transition_name"
    /** When true, [TextViewerActivity] starts in edit mode immediately. */
    const val EXTRA_START_IN_EDIT_MODE = "extra_start_in_edit_mode"
    /** Optional original content:// URI when file was opened from external app / provider. */
    const val EXTRA_CONTENT_URI = "extra_content_uri"
    /** Indicates the viewer was opened from an external application. */
    const val EXTRA_IS_EXTERNAL_OPEN = "extra_is_external_open"
    /** Original protected path when opening a staged copy from Android/data, Android/obb, or /data. */
    const val EXTRA_PROTECTED_ORIGINAL_PATH = "extra_protected_original_path"
    /** ProtectedBackend enum name used to stage & save back the protected file. */
    const val EXTRA_PROTECTED_BACKEND = "extra_protected_backend"
    /** Local staged cache path for immediate cleanup on built-in viewer close. */
    const val EXTRA_PROTECTED_STAGED_PATH = "extra_protected_staged_path"
}
