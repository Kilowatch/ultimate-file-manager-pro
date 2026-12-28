package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure Kotlin policy & classifier for first-page document and readable file thumbnails.
 * Kept free of Android framework / android.util.Log imports so plain-JUnit tests run cleanly.
 */
enum class DocumentThumbCategory {
    PDF,
    PRESENTATION,
    SPREADSHEET,
    WORD_DOC,
    EPUB,
    TEXT_PROSE,
    TEXT_CODE
}

object DocumentThumbnailPolicy {

    const val MAX_REMOTE_BINARY_DOC_BYTES: Long = 20L * 1024 * 1024 // 20 MB
    const val MAX_REMOTE_TEXT_BYTES: Int = 64 * 1024 // 64 KB head-only stream
    const val MAX_LOCAL_TEXT_BYTES: Int = 8 * 1024 // 8 KB head-only read
    const val MAX_LOCAL_CSV_BYTES: Int = 16 * 1024 // 16 KB bounded CSV read
    const val MAX_XML_ENTRY_BYTES: Int = 512 * 1024 // 512 KB XML bomb guard

    val PDF_EXTENSIONS: Set<String> = setOf("pdf")

    val PRESENTATION_EXTENSIONS: Set<String> = setOf(
        "pptx", "pptm", "ppsx", "potx", "potm",
        "ppt", "pps", "pot",
        "odp", "fodp", "otp"
    )

    val SPREADSHEET_EXTENSIONS: Set<String> = setOf(
        "xls", "xlsx", "csv", "xlsm", "xltx", "xltm", "xlt", "xlsb"
    )

    val WORD_DOC_EXTENSIONS: Set<String> = setOf(
        "docx", "docm", "dotx", "dotm",
        "doc", "dot",
        "rtf", "vsdx"
    )

    val EPUB_EXTENSIONS: Set<String> = setOf("epub")

    val TEXT_PROSE_EXTENSIONS: Set<String> = setOf(
        "txt", "log",
        "md", "markdown", "mdown", "mdwn",
        "html", "htm", "xhtml",
        // Subtitles
        "srt", "vtt", "ass", "ssa", "sub", "lrc", "smi", "sami", "ttml", "sbv", "dfxp",
        // Playlists
        "m3u", "m3u8",
        // DAT (auto-checked for UTF-8 vs binary at render time)
        "dat"
    )

    val TEXT_CODE_EXTENSIONS: Set<String> = setOf(
        // Config / data (note: "svg" intentionally omitted — handled by image pipeline)
        "json", "xml", "yaml", "yml", "toml", "properties", "ini", "cfg", "conf",
        "xsd", "xsl", "xslt", "plist",
        // Web
        "css", "scss", "less", "sass",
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
        "sql", "ddl", "dml", "pks", "pkb", "fnc", "prc", "trg", "vw"
    )

    /**
     * All extensions eligible for first-page document / readable thumbnails.
     * Explicitly excludes images (including svg/svgz), videos, audio, APKs, archives, and torrents.
     */
    val DOCUMENT_THUMBNAIL_EXTENSIONS: Set<String> =
        PDF_EXTENSIONS +
            PRESENTATION_EXTENSIONS +
            SPREADSHEET_EXTENSIONS +
            WORD_DOC_EXTENSIONS +
            EPUB_EXTENSIONS +
            TEXT_PROSE_EXTENSIONS +
            TEXT_CODE_EXTENSIONS

    fun isDotConfigFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.length > 1 && lower.startsWith(".") &&
            (!lower.substring(1).contains('.') || lower.startsWith(".env."))
    }

    fun isDocumentThumbnailSupported(extension: String, fileName: String = ""): Boolean {
        val ext = extension.lowercase()
        if (ext.isNotEmpty() && ext in DOCUMENT_THUMBNAIL_EXTENSIONS) return true
        return fileName.isNotEmpty() && isDotConfigFile(fileName)
    }

    fun getCategory(extension: String, fileName: String = ""): DocumentThumbCategory? {
        val ext = extension.lowercase()
        return when {
            ext in PDF_EXTENSIONS -> DocumentThumbCategory.PDF
            ext in PRESENTATION_EXTENSIONS -> DocumentThumbCategory.PRESENTATION
            ext in SPREADSHEET_EXTENSIONS -> DocumentThumbCategory.SPREADSHEET
            ext in WORD_DOC_EXTENSIONS -> DocumentThumbCategory.WORD_DOC
            ext in EPUB_EXTENSIONS -> DocumentThumbCategory.EPUB
            ext in TEXT_PROSE_EXTENSIONS -> DocumentThumbCategory.TEXT_PROSE
            ext in TEXT_CODE_EXTENSIONS -> DocumentThumbCategory.TEXT_CODE
            fileName.isNotEmpty() && isDotConfigFile(fileName) -> DocumentThumbCategory.TEXT_CODE
            else -> null
        }
    }

    /**
     * True for plain-text / CSV / code / subtitle / dot-config formats that can be rendered
     * from a small head-only byte stream (<= 64 KB) without downloading the entire remote file.
     */
    fun isHeadStreamableText(extension: String, fileName: String = ""): Boolean {
        val ext = extension.lowercase()
        if (ext == "csv" || ext == "rtf") return true
        val cat = getCategory(ext, fileName)
        return cat == DocumentThumbCategory.TEXT_PROSE || cat == DocumentThumbCategory.TEXT_CODE
    }

    /**
     * Heuristic check to detect binary payloads (e.g. binary .dat files) before rendering text.
     * Returns true if the buffer is empty, contains NUL bytes, or has >10% non-printable control bytes.
     */
    fun isLikelyBinaryData(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val sampleLen = minOf(bytes.size, 4096)
        var controlCount = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D && b != 0x0C) {
                controlCount++
            }
        }
        return controlCount * 10 > sampleLen
    }
}
