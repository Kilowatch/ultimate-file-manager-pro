package za.kilowatch.ultimatefilemanager.tools.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.googlecode.tesseract.android.ResultIterator
import com.googlecode.tesseract.android.TessBaseAPI
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 100% offline on-device OCR engine backed by pre-bundled Tesseract 5 (`eng.traineddata`).
 * Extracts `assets/tessdata/eng.traineddata` to `filesDir/tesseract/tessdata/` atomically once on first use.
 */
object OfflineOcrEngine {

    private const val TAG = "OfflineOcrEngine"
    private const val TESSDATA_ASSET = "tessdata/eng.traineddata"
    private const val TESSDATA_MIN_BYTES = 4_000_000L
    private const val LANG = "eng"

    sealed class OcrResult {
        data class Success(val text: String) : OcrResult()
        object NoText : OcrResult()
        data class Error(val message: String) : OcrResult()
    }

    data class WordBox(
        val text: String,
        val boundingBox: Rect,
        val confidence: Float
    )

    @Synchronized
    fun ensureTessData(context: Context): File {
        val dataDir = File(context.applicationContext.filesDir, "tesseract")
        val tessDir = File(dataDir, "tessdata")
        if (!tessDir.exists()) tessDir.mkdirs()

        val trainedData = File(tessDir, "$LANG.traineddata")
        if (trainedData.exists() && trainedData.length() >= TESSDATA_MIN_BYTES) {
            return dataDir
        }

        val tmpFile = File(tessDir, "$LANG.traineddata.tmp")
        try {
            if (tmpFile.exists()) tmpFile.delete()
            context.applicationContext.assets.open(TESSDATA_ASSET).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (tmpFile.length() < TESSDATA_MIN_BYTES) {
                val len = tmpFile.length()
                tmpFile.delete()
                throw IOException("Extracted $LANG.traineddata is incomplete ($len bytes)")
            }
            if (trainedData.exists()) trainedData.delete()
            if (!tmpFile.renameTo(trainedData)) {
                tmpFile.copyTo(trainedData, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
        return dataDir
    }

    /**
     * Extracts plain UTF-8 text from [bitmap] offline, returning a structured [OcrResult]
     * so callers can distinguish engine initialization failures from genuinely blank images.
     */
    fun recognizeTextResult(
        context: Context,
        bitmap: Bitmap,
        isCancelled: () -> Boolean = { false }
    ): OcrResult {
        var tess: TessBaseAPI? = null
        return try {
            if (isCancelled()) return OcrResult.NoText
            val dataDir = ensureTessData(context)
            if (isCancelled()) return OcrResult.NoText

            tess = TessBaseAPI()
            if (!tess.init(dataDir.absolutePath, LANG)) {
                GoRoLog.e(TAG, "Tesseract init failed for ${dataDir.absolutePath}")
                return OcrResult.Error("Tesseract failed to initialize")
            }
            if (isCancelled()) {
                runCatching { tess.stop() }
                return OcrResult.NoText
            }
            tess.setImage(bitmap)
            if (isCancelled()) {
                runCatching { tess.stop() }
                return OcrResult.NoText
            }
            val text = (tess.utF8Text ?: "").trim()
            if (isCancelled()) {
                runCatching { tess.stop() }
                return OcrResult.NoText
            }
            if (text.isBlank()) OcrResult.NoText else OcrResult.Success(text)
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "OCR recognizeTextResult failed", t)
            OcrResult.Error(t.message ?: t.javaClass.simpleName)
        } finally {
            try {
                tess?.recycle()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Extracts plain UTF-8 text from [bitmap] offline.
     */
    fun extractText(context: Context, bitmap: Bitmap): String {
        return when (val res = recognizeTextResult(context, bitmap)) {
            is OcrResult.Success -> res.text
            else -> ""
        }
    }

    /**
     * Extracts word-level text and pixel bounding boxes from [bitmap] for searchable PDF overlay.
     */
    fun extractWordBoxes(context: Context, bitmap: Bitmap): List<WordBox> {
        var tess: TessBaseAPI? = null
        val words = mutableListOf<WordBox>()
        return try {
            val dataDir = ensureTessData(context)
            tess = TessBaseAPI()
            if (!tess.init(dataDir.absolutePath, LANG)) {
                GoRoLog.e(TAG, "Tesseract init failed for ${dataDir.absolutePath}")
                return emptyList()
            }
            tess.setImage(bitmap)
            // Trigger recognition before iterating
            tess.utF8Text
            val iterator: ResultIterator? = tess.resultIterator
            if (iterator != null) {
                iterator.begin()
                do {
                    val word = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                    val rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    val conf = iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    if (!word.isNullOrBlank() && rect != null && rect.width() > 0 && rect.height() > 0) {
                        words.add(WordBox(word, rect, conf))
                    }
                } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                iterator.delete()
            }
            words
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "OCR extractWordBoxes failed", t)
            emptyList()
        } finally {
            try {
                tess?.recycle()
            } catch (_: Exception) {
            }
        }
    }
}
