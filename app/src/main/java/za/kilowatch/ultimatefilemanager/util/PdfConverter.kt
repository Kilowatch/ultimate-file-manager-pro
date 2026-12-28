// ── PDF Generation Logic (PDFBox) ──────────────────────────────
package za.kilowatch.ultimatefilemanager.util

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import java.io.File
import java.io.IOException

enum class PdfLockOutcome {
    SUCCESS,
    ALREADY_ENCRYPTED,
    NOT_ENCRYPTED,
    WRONG_PASSWORD,
    INVALID_FILE,
    IO_ERROR
}

/**
 * Service to handle PDF conversion using PDFBox-Android.
 *
 * - Decodes image with inSampleSize so the longest side never exceeds MAX_DIM,
 *   preventing the "Canvas: trying to draw too large bitmap" crash on large photos.
 * - Reads EXIF orientation and rotates the bitmap accordingly so the PDF is
 *   always upright regardless of how the camera stored the file.
 * - Encodes with JPEGFactory at 85% quality — much faster than LosslessFactory.
 */
class PdfConverter(private val context: Context) {

    companion object {
        /** Maximum pixel dimension (width or height) for the decoded bitmap. */
        private const val MAX_DIM = 2000
    }

    init {
        PDFBoxResourceLoader.init(context)
    }

    private fun openInput(path: String): java.io.InputStream? {
        return if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, path)) {
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(context, path)
        } else {
            try { File(path).inputStream() } catch (_: Exception) { null }
        }
    }

    private fun openOutput(path: String): java.io.OutputStream? {
        return if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(context, path)) {
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openOutputStream(context, path)
        } else {
            try { File(path).outputStream() } catch (_: Exception) { null }
        }
    }

    fun convertImageToPdf(imageFile: File, outputFile: File, password: String?): Boolean {
        return convertImageToPdf(imageFile.absolutePath, outputFile.absolutePath, password)
    }

    fun convertImageToPdf(sourcePath: String, outputPath: String, password: String?): Boolean {
        val document = PDDocument()
        return try {
            val bitmap = decodeOrientedImage(sourcePath) ?: return false
            val image = JPEGFactory.createFromImage(document, bitmap, 0.85f)
            bitmap.recycle()

            val (pageWidth, pageHeight) = computeA4ProportionalSize(image.width, image.height)
            val page = PDPage(PDRectangle(pageWidth, pageHeight))
            document.addPage(page)

            PDPageContentStream(document, page).use { cs ->
                cs.drawImage(image, 0f, 0f, pageWidth, pageHeight)
            }

            if (!password.isNullOrEmpty()) {
                val ap = AccessPermission()
                val spp = StandardProtectionPolicy(password, password, ap)
                spp.setEncryptionKeyLength(256)
                document.protect(spp)
            }

            val out = openOutput(outputPath) ?: return false
            out.use { stream -> document.save(stream) }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            try { document.close() } catch (_: Exception) {}
        }
    }

    private fun computeA4ProportionalSize(imgW: Int, imgH: Int): Pair<Float, Float> {
        val w = imgW.coerceAtLeast(1).toFloat()
        val h = imgH.coerceAtLeast(1).toFloat()
        val maxW = if (w > h) PDRectangle.A4.height else PDRectangle.A4.width
        val maxH = if (w > h) PDRectangle.A4.width else PDRectangle.A4.height
        val scale = minOf(maxW / w, maxH / h)
        return Pair(w * scale, h * scale)
    }

    fun convertTextToPdf(textFile: File, outputFile: File, password: String?): Boolean {
        return convertTextToPdf(textFile.absolutePath, outputFile.absolutePath, password)
    }

    fun convertTextToPdf(sourcePath: String, outputPath: String, password: String?): Boolean {
        return try {
            PDFBoxResourceLoader.init(context)
            val content = openInput(sourcePath)?.use { stream ->
                try {
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } catch (_: Exception) {
                    openInput(sourcePath)?.use { s2 -> s2.bufferedReader(Charsets.ISO_8859_1).readText() } ?: ""
                }
            } ?: return false

            val document = PDDocument()
            val font     = PDType1Font.HELVETICA
            val fontSize = 10f
            val leading  = fontSize * 1.4f

            // A4 page in points
            val pageWidth  = PDRectangle.A4.width
            val pageHeight = PDRectangle.A4.height
            val marginX    = 40f
            val marginTop  = 40f
            val marginBot  = 40f
            val usableWidth = pageWidth - 2 * marginX

            // Approximate chars per line (Helvetica 10pt â‰ˆ 5.6 pts/char average)
            val charsPerLine = (usableWidth / (fontSize * 0.56f)).toInt().coerceAtLeast(40)

            // Word-wrap all lines
            val wrappedLines = mutableListOf<String>()
            for (rawLine in content.lines()) {
                if (rawLine.isEmpty()) { wrappedLines.add(""); continue }
                var remaining = rawLine
                while (remaining.length > charsPerLine) {
                    val breakAt = remaining.lastIndexOf(' ', charsPerLine).let {
                        if (it <= 0) charsPerLine else it
                    }
                    wrappedLines.add(remaining.substring(0, breakAt))
                    remaining = remaining.substring(breakAt).trimStart()
                }
                wrappedLines.add(remaining)
            }

            // Render lines across pages
            val linesPerPage = ((pageHeight - marginTop - marginBot) / leading).toInt()
            var lineIndex = 0

            while (lineIndex < wrappedLines.size) {
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                val cs = PDPageContentStream(document, page)
                cs.beginText()
                cs.setFont(font, fontSize)
                cs.setLeading(leading)
                cs.newLineAtOffset(marginX, pageHeight - marginTop - fontSize)

                var linesOnPage = 0
                while (lineIndex < wrappedLines.size && linesOnPage < linesPerPage) {
                    var line = wrappedLines[lineIndex]
                        .replace("\\", "\\\\")
                        .replace("(", "\\(")
                        .replace(")", "\\)")
                    // Replace characters outside WinAnsiEncoding (emoji, etc.) with a space
                    line = line.map { if (it.code in 32..126 || it.code in 160..255) it else ' ' }.joinToString("")
                    cs.showText(line)
                    cs.newLine()
                    lineIndex++
                    linesOnPage++
                }

                cs.endText()
                cs.close()
            }

            // Handle empty file edge case
            if (document.numberOfPages == 0) document.addPage(PDPage(PDRectangle.A4))

            if (!password.isNullOrEmpty()) {
                val ap  = AccessPermission()
                val spp = StandardProtectionPolicy(password, password, ap)
                spp.setEncryptionKeyLength(256)
                document.protect(spp)
            }

            val out = openOutput(outputPath) ?: return false
            out.use { stream ->
                document.save(stream)
            }
            document.close()
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Combines one or more image files into a single multi-page PDF with optional 256-bit password protection.
     */
    fun convertImagesToPdf(
        sourcePaths: List<String>,
        outputPath: String,
        password: String? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): Boolean {
        if (sourcePaths.isEmpty()) return false
        val document = PDDocument()
        return try {
            val total = sourcePaths.size
            for ((idx, sourcePath) in sourcePaths.withIndex()) {
                if (isCancelled?.invoke() == true) return false
                val bitmap = decodeOrientedImage(sourcePath) ?: continue
                val image = JPEGFactory.createFromImage(document, bitmap, 0.85f)
                bitmap.recycle()

                val (pageWidth, pageHeight) = computeA4ProportionalSize(image.width, image.height)
                val page = PDPage(PDRectangle(pageWidth, pageHeight))
                document.addPage(page)

                PDPageContentStream(document, page).use { cs ->
                    cs.drawImage(image, 0f, 0f, pageWidth, pageHeight)
                }
                onProgress?.invoke(idx + 1, total)
            }

            if (document.numberOfPages == 0) return false

            if (!password.isNullOrEmpty()) {
                val ap = AccessPermission()
                val spp = StandardProtectionPolicy(password, password, ap)
                spp.setEncryptionKeyLength(256)
                document.protect(spp)
            }

            val out = openOutput(outputPath) ?: return false
            out.use { stream -> document.save(stream) }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            try { document.close() } catch (_: Exception) {}
        }
    }

    fun isPdfEncrypted(sourcePath: String): Boolean {
        return try {
            openInput(sourcePath)?.use { stream ->
                PDDocument.load(stream).use { it.isEncrypted }
            } ?: false
        } catch (_: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Encrypts an existing PDF with 256-bit AES password protection, returning a typed [PdfLockOutcome].
     */
    fun lockPdfWithOutcome(sourcePath: String, outputPath: String, password: String): PdfLockOutcome {
        if (password.isEmpty()) return PdfLockOutcome.INVALID_FILE
        return try {
            val input = openInput(sourcePath) ?: return PdfLockOutcome.INVALID_FILE
            input.use { stream ->
                PDDocument.load(stream).use { doc ->
                    if (doc.isEncrypted) return PdfLockOutcome.ALREADY_ENCRYPTED
                    val ap = AccessPermission()
                    val spp = StandardProtectionPolicy(password, password, ap)
                    spp.setEncryptionKeyLength(256)
                    doc.protect(spp)
                    val out = openOutput(outputPath) ?: return PdfLockOutcome.IO_ERROR
                    out.use { outStream -> doc.save(outStream) }
                }
            }
            PdfLockOutcome.SUCCESS
        } catch (_: InvalidPasswordException) {
            PdfLockOutcome.ALREADY_ENCRYPTED
        } catch (e: IOException) {
            e.printStackTrace()
            PdfLockOutcome.IO_ERROR
        } catch (e: Exception) {
            e.printStackTrace()
            PdfLockOutcome.INVALID_FILE
        }
    }

    /**
     * Permanently removes password protection from an encrypted PDF after verifying [password],
     * returning a typed [PdfLockOutcome].
     */
    fun unlockPdfWithOutcome(sourcePath: String, outputPath: String, password: String): PdfLockOutcome {
        return try {
            val input = openInput(sourcePath) ?: return PdfLockOutcome.INVALID_FILE
            input.use { stream ->
                PDDocument.load(stream, password).use { doc ->
                    if (!doc.isEncrypted) return PdfLockOutcome.NOT_ENCRYPTED
                    doc.isAllSecurityToBeRemoved = true
                    val out = openOutput(outputPath) ?: return PdfLockOutcome.IO_ERROR
                    out.use { outStream -> doc.save(outStream) }
                }
            }
            PdfLockOutcome.SUCCESS
        } catch (_: InvalidPasswordException) {
            PdfLockOutcome.WRONG_PASSWORD
        } catch (e: IOException) {
            e.printStackTrace()
            PdfLockOutcome.IO_ERROR
        } catch (e: Exception) {
            e.printStackTrace()
            PdfLockOutcome.INVALID_FILE
        }
    }

    /**
     * Encrypts an existing PDF with 256-bit AES password protection.
     */
    fun lockPdf(sourcePath: String, outputPath: String, password: String): Boolean {
        return lockPdfWithOutcome(sourcePath, outputPath, password) == PdfLockOutcome.SUCCESS
    }

    /**
     * Permanently removes password protection from an encrypted PDF after verifying [password].
     * Returns false if password is wrong or IO fails.
     */
    fun unlockPdf(sourcePath: String, outputPath: String, password: String): Boolean {
        return unlockPdfWithOutcome(sourcePath, outputPath, password) == PdfLockOutcome.SUCCESS
    }

    private fun decodeOrientedImage(sourcePath: String): Bitmap? {
        return ToolImageDecoder.decodeBounded(
            context = context,
            pathOrUri = sourcePath,
            maxDim = MAX_DIM,
            matteWhiteForOpaque = true
        )
    }
}
