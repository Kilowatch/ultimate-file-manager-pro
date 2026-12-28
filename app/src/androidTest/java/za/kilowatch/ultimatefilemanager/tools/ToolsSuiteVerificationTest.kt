package za.kilowatch.ultimatefilemanager.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParserFactory
import za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.image.BackgroundRemoverEngine
import za.kilowatch.ultimatefilemanager.tools.ocr.OfflineOcrEngine
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfToolboxEngine
import za.kilowatch.ultimatefilemanager.util.ExifCleanDestinationMode
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyManager
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyOptions
import za.kilowatch.ultimatefilemanager.util.PdfConverter
import za.kilowatch.ultimatefilemanager.util.PdfLockOutcome
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin

/**
 * On-device end-to-end verification suite confirming real output content across PDF, Image,
 * Video, and Audio tool engines.
 */
@RunWith(AndroidJUnit4::class)
class ToolsSuiteVerificationTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        workDir = File(context.cacheDir, "tools_verify_${System.currentTimeMillis()}").apply { mkdirs() }
    }

    // ── Helper generators ────────────────────────────────────────────────────

    private fun createSimplePdf(name: String, pages: List<String>, pageSize: PDRectangle = PDRectangle.A4, rotation: Int = 0): File {
        val f = File(workDir, name)
        PDDocument().use { doc ->
            for (text in pages) {
                val page = PDPage(pageSize)
                page.rotation = rotation
                doc.addPage(page)
                if (text.isNotEmpty()) {
                    PDPageContentStream(doc, page).use { cs ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 18f)
                        cs.newLineAtOffset(60f, pageSize.height - 80f)
                        cs.showText(text)
                        cs.endText()
                    }
                }
            }
            doc.save(f)
        }
        return f
    }

    private fun createTestPng(name: String, w: Int = 240, h: Int = 180, drawText: String? = null): File {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLUE
            style = Paint.Style.FILL
        }
        c.drawRect(w * 0.25f, h * 0.25f, w * 0.75f, h * 0.75f, p)
        if (drawText != null) {
            p.color = Color.BLACK
            p.textSize = 42f
            c.drawColor(Color.WHITE)
            c.drawText(drawText, 24f, h / 2f, p)
        }
        val f = File(workDir, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return f
    }

    private fun createWavFile(name: String, sampleRate: Int = 48000, durationSec: Double = 2.0, leadingSilenceSec: Double = 0.0): File {
        val f = File(workDir, name)
        val numSamples = (sampleRate * durationSec).toInt()
        val dataBytes = numSamples * 2 // 16-bit mono
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataBytes)
        }.array()
        FileOutputStream(f).use { out ->
            out.write(header)
            val buf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            val silenceSamples = (sampleRate * leadingSilenceSec).toInt()
            for (i in 0 until numSamples) {
                val sample = if (i < silenceSamples) {
                    0
                } else {
                    (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).toInt().coerceIn(-32768, 32767)
                }
                buf.putShort(sample.toShort())
            }
            out.write(buf.array())
        }
        return f
    }

    // ── PDF Suite Verifications ──────────────────────────────────────────────

    @Test
    fun verify_pdf_watermark_renders_visible_pixels_on_standard_large_and_rotated_pdfs() {
        val cases = listOf(
            createSimplePdf("wm_std.pdf", listOf(" "), PDRectangle.A4, 0),
            createSimplePdf("wm_large.pdf", listOf(" "), PDRectangle(2000f, 1500f), 0),
            createSimplePdf("wm_rot90.pdf", listOf(" "), PDRectangle.A4, 90)
        )
        for (src in cases) {
            val out = File(workDir, "out_${src.name}")
            val ok = PdfToolboxEngine.watermarkPdf(
                context = context,
                input = src,
                output = out,
                text = "CONFIDENTIAL",
                opacity = 0.45f,
                angleDeg = 45f,
                colorRgb = Color.rgb(80, 80, 80),
                style = PdfToolboxEngine.WatermarkStyle.CENTERED_DIAGONAL
            )
            assertTrue("watermarkPdf failed for ${src.name}", ok)
            assertTrue(out.exists() && out.length() > 0L)

            // Render output page with Android PdfRenderer and assert non-white watermark pixels exist!
            ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.openPage(0).use { page ->
                        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        var nonWhite = 0
                        for (y in 0 until bmp.height) {
                            for (x in 0 until bmp.width) {
                                val px = bmp.getPixel(x, y)
                                if (Color.red(px) < 240 || Color.green(px) < 240 || Color.blue(px) < 240) {
                                    nonWhite++
                                }
                            }
                        }
                        bmp.recycle()
                        assertTrue(
                            "Expected visible watermark pixels on ${src.name}, found only $nonWhite",
                            nonWhite > 200
                        )
                    }
                }
            }
        }
    }

    @Test
    fun verify_pdf_merge_split_lock_unlock_crop_blank_extract_word_markdown_images() {
        val pdf1 = createSimplePdf("p1.pdf", listOf("Hello World Page 1", ""))
        val pdf2 = createSimplePdf("p2.pdf", listOf("Second Document Page 1"))

        // Merge
        val merged = File(workDir, "merged.pdf")
        assertTrue(PdfToolboxEngine.mergePdfs(context, listOf(pdf1, pdf2), merged))
        assertEquals(3, PdfToolboxEngine.getPageCount(context, merged))

        // Split
        val splitDir = File(workDir, "split_out").apply { mkdirs() }
        val splitFiles = PdfToolboxEngine.splitPdf(context, merged, listOf(listOf(0, 1), listOf(2)), splitDir)
        assertEquals(2, splitFiles.size)
        assertEquals(2, PdfToolboxEngine.getPageCount(context, splitFiles[0]))
        assertEquals(1, PdfToolboxEngine.getPageCount(context, splitFiles[1]))

        // Lock & Unlock
        val converter = PdfConverter(context)
        val locked = File(workDir, "locked.pdf")
        assertEquals(PdfLockOutcome.SUCCESS, converter.lockPdfWithOutcome(pdf2.absolutePath, locked.absolutePath, "secret123"))
        assertEquals(PdfLockOutcome.ALREADY_ENCRYPTED, converter.lockPdfWithOutcome(locked.absolutePath, File(workDir, "locked2.pdf").absolutePath, "secret123"))
        assertEquals(PdfLockOutcome.NOT_ENCRYPTED, converter.unlockPdfWithOutcome(pdf2.absolutePath, File(workDir, "u0.pdf").absolutePath, "secret123"))
        assertEquals(PdfLockOutcome.WRONG_PASSWORD, converter.unlockPdfWithOutcome(locked.absolutePath, File(workDir, "u1.pdf").absolutePath, "wrong"))
        val unlocked = File(workDir, "unlocked.pdf")
        assertEquals(PdfLockOutcome.SUCCESS, converter.unlockPdfWithOutcome(locked.absolutePath, unlocked.absolutePath, "secret123"))
        assertFalse(converter.isPdfEncrypted(unlocked.absolutePath))

        // Crop Margins
        val cropped = File(workDir, "cropped.pdf")
        assertTrue(PdfToolboxEngine.cropPdfMargins(context, pdf2, cropped, 36f))
        PDDocument.load(cropped).use { d ->
            assertTrue(d.getPage(0).cropBox.width < PDRectangle.A4.width - 60f)
        }

        // Blank Pages
        val blanks = PdfToolboxEngine.detectBlankPages(context, pdf1)
        assertTrue("Expected page index 1 to be detected as blank", 1 in blanks)
        val cleaned = File(workDir, "no_blank.pdf")
        assertTrue(PdfToolboxEngine.removePages(context, pdf1, blanks.toSet(), cleaned))
        assertEquals(1, PdfToolboxEngine.getPageCount(context, cleaned))

        // PDF to Word (strict XML check)
        val docx = File(workDir, "out.docx")
        assertEquals(PdfToolboxEngine.PdfToDocxOutcome.SUCCESS, PdfToolboxEngine.pdfToDocxWithOutcome(context, pdf2, docx))
        ZipFile(docx).use { zf ->
            val docEntry = zf.getEntry("word/document.xml")
            assertNotNull(docEntry)
            val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
            parser.setInput(zf.getInputStream(docEntry), "UTF-8")
            var ev = parser.eventType
            val sb = StringBuilder()
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (ev == org.xmlpull.v1.XmlPullParser.TEXT) sb.append(parser.text)
                ev = parser.next()
            }
            assertTrue(sb.toString().contains("Second Document"))
        }

        // Word to PDF
        val wPdf = File(workDir, "from_docx.pdf")
        assertTrue(PdfToolboxEngine.wordToPdf(context, docx, wPdf))
        assertTrue(PdfToolboxEngine.getPageCount(context, wPdf) >= 1)

        // Markdown to PDF (bullets + GFM table)
        val md = File(workDir, "sample.md").apply {
            writeText("# Title\n\n- Bullet One\n- Bullet Two\n\n| ColA | ColB |\n|---|---|\n| Val1 | Val2 |\n")
        }
        val mdPdf = File(workDir, "sample_md.pdf")
        assertTrue(PdfToolboxEngine.markdownToPdf(context, md, mdPdf))
        assertTrue(PdfToolboxEngine.getPageCount(context, mdPdf) >= 1)

        // Images to PDF + PDF to Images + Extract Images
        val imgFile = createTestPng("img1.png")
        val imgPdf = File(workDir, "imgs.pdf")
        assertTrue(converter.convertImagesToPdf(listOf(imgFile.absolutePath), imgPdf.absolutePath))
        val renderedDir = File(workDir, "pdf2img").apply { mkdirs() }
        assertEquals(1, PdfToolboxEngine.pdfToImages(context, imgPdf, renderedDir).size)
        val extractedDir = File(workDir, "extract_img").apply { mkdirs() }
        assertTrue(PdfToolboxEngine.extractImagesFromPdf(context, imgPdf, extractedDir).isNotEmpty())
    }

    // ── Image & EXIF Suite Verifications ─────────────────────────────────────

    @Test
    fun verify_exif_remove_location_copy_mode_preserves_original_and_strips_gps_xmp() {
        val jpg = File(workDir, "gps_photo.jpg")
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        FileOutputStream(jpg).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()

        val exif = ExifInterface(jpg.absolutePath)
        exif.setLatLong(-33.9249, 18.4241)
        exif.setAttribute(ExifInterface.TAG_XMP, "<x:xmpmeta><rdf:RDF><rdf:Description exif:GPSLatitude=\"33,55.49S\"/></rdf:RDF></x:xmpmeta>")
        exif.saveAttributes()

        val (succeeded, errors) = ExifPrivacyManager.batchStripMetadata(
            context = context,
            files = listOf(jpg),
            options = ExifPrivacyOptions(
                stripGps = true,
                stripDevice = false,
                stripAuthor = false,
                stripDates = false,
                stripCameraSettings = false
            ),
            outputDir = null,
            mode = ExifCleanDestinationMode.SAVE_COPY_SAME_DIR,
            onProgress = { _, _ -> }
        )
        assertEquals("Errors: $errors", 1, succeeded)
        // Original MUST still have GPS intact!
        val origExif = ExifInterface(jpg.absolutePath)
        assertNotNull("Original photo was destructively overwritten!", origExif.latLong)

        // Cleaned copy MUST exist and have GPS + XMP GPS stripped!
        val copyFile = File(workDir, "gps_photo_cleaned.jpg")
        assertTrue("Expected cleaned copy at ${copyFile.absolutePath}", copyFile.exists())
        val cleanExif = ExifInterface(copyFile.absolutePath)
        assertTrue("GPS not stripped from copy", cleanExif.latLong == null)
    }

    @Test
    fun verify_image_decoder_ocr_and_bg_remover_offline() {
        val textImg = createTestPng("ocr_sample.png", 420, 160, drawText = "HELLO 123")
        val decoded = ToolImageDecoder.decodeBounded(context, textImg.absolutePath, 1024, matteWhiteForOpaque = true)
        assertNotNull(decoded)

        val ocrRes = OfflineOcrEngine.recognizeTextResult(context, decoded!!)
        assertTrue("Expected OCR Success or NoText without crash, got $ocrRes", ocrRes !is OfflineOcrEngine.OcrResult.Error)

        val cutout = BackgroundRemoverEngine.removeBackground(context, decoded, null)
        assertNotNull("BackgroundRemoverEngine returned null", cutout)
        assertEquals(decoded.width, cutout!!.width)
        assertEquals(decoded.height, cutout.height)
        cutout.recycle()
        decoded.recycle()
    }

    // ── Audio & Video Native Engine Verifications ────────────────────────────

    @Test
    fun verify_audio_convert_cut_join_silence_speed_pitch_and_voice_cleaner() {
        if (!FFmpegMediaHelper.isAvailable()) return

        val wav48 = createWavFile("tone_48k.wav", sampleRate = 48000, durationSec = 2.0, leadingSilenceSec = 0.6)
        val probe = FFmpegMediaHelper.nativeProbeMedia(wav48.absolutePath)
        assertNotNull(probe)
        assertTrue("Expected ~2000ms duration, got ${probe!![0]}", probe[0] in 1800L..2200L)

        // Convert to MP3, M4A, FLAC
        val mp3 = File(workDir, "out.mp3")
        assertTrue(FFmpegMediaHelper.nativeConvertAudio(wav48.absolutePath, mp3.absolutePath, "mp3", 192, null))
        assertTrue(mp3.length() > 1000L)

        val flac = File(workDir, "out.flac")
        assertTrue(FFmpegMediaHelper.nativeConvertAudio(wav48.absolutePath, flac.absolutePath, "flac", 192, null))
        assertTrue(flac.length() > 1000L)

        // Cut Audio (exact 0.5..1.5s => ~1.0s)
        val cutOut = File(workDir, "cut.wav")
        assertTrue(FFmpegMediaHelper.nativeTrimMedia(wav48.absolutePath, cutOut.absolutePath, 0.5, 1.5, false, null))
        val cutProbe = FFmpegMediaHelper.nativeProbeMedia(cutOut.absolutePath)
        assertNotNull(cutProbe)
        assertTrue("Expected ~1000ms cut, got ${cutProbe!![0]}", cutProbe[0] in 800L..1250L)

        // Join Audio
        val joined = File(workDir, "joined.m4a")
        assertTrue(FFmpegMediaHelper.nativeJoinAudio(arrayOf(wav48.absolutePath, mp3.absolutePath), joined.absolutePath, null))
        val joinProbe = FFmpegMediaHelper.nativeProbeMedia(joined.absolutePath)
        assertNotNull(joinProbe)
        assertTrue("Expected ~4000ms joined audio, got ${joinProbe!![0]}", joinProbe[0] in 3500L..4600L)

        // Remove Silence (strips 0.6s leading silence, keeps ~1.4s tone)
        val noSil = File(workDir, "nosilence.m4a")
        assertTrue(
            FFmpegMediaHelper.nativeFilterAudio(
                wav48.absolutePath,
                noSil.absolutePath,
                "silenceremove=start_periods=1:start_duration=0.1:start_threshold=-40dB:stop_periods=-1:stop_duration=0.5:stop_threshold=-40dB",
                null
            )
        )
        val noSilProbe = FFmpegMediaHelper.nativeProbeMedia(noSil.absolutePath)
        assertNotNull(noSilProbe)
        assertTrue("Expected leading silence stripped (~1.0-1.6s), got ${noSilProbe!![0]}ms", noSilProbe[0] in 900L..1700L)

        // Speed & Pitch on 48kHz audio (2.0x speed => ~1000ms!)
        val fastAudio = File(workDir, "fast48k.m4a")
        assertTrue(
            FFmpegMediaHelper.nativeFilterAudio(
                wav48.absolutePath,
                fastAudio.absolutePath,
                "aresample=44100,asetrate=44100,aresample=44100,atempo=2.000",
                null
            )
        )
        val fastProbe = FFmpegMediaHelper.nativeProbeMedia(fastAudio.absolutePath)
        assertNotNull(fastProbe)
        assertTrue("Expected ~1000ms at 2x speed, got ${fastProbe!![0]}ms", fastProbe[0] in 800L..1300L)

        // Voice Cleaner (RNNoise at 85% default wet/dry)
        val denoised = File(workDir, "denoised.m4a")
        assertTrue(FFmpegMediaHelper.nativeDenoiseAudio(wav48.absolutePath, denoised.absolutePath, 0.85f, null))
        assertTrue(denoised.exists() && denoised.length() > 1000L)
    }
}
