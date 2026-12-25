package za.kilowatch.ultimatefilemanager.tools.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.googlecode.tesseract.android.ResultIterator
import com.googlecode.tesseract.android.TessBaseAPI
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.FileOutputStream

/**
 * 100% offline on-device OCR engine backed by pre-bundled Tesseract 5 (`eng.traineddata`).
 * Extracts `assets/tessdata/eng.traineddata` to `filesDir/tessdata/` once on first use.
 */
object OfflineOcrEngine {

    private const val TAG = "OfflineOcrEngine"
    private const val TESSDATA_ASSET = "tessdata/eng.traineddata"
    private const val LANG = "eng"

    data class WordBox(
        val text: String,
        val boundingBox: Rect,
        val confidence: Float
    )

    @Synchronized
    fun ensureTessData(context: Context): File {
        val dataDir = File(context.filesDir, "tesseract")
        val tessDir = File(dataDir, "tessdata")
        if (!tessDir.exists()) tessDir.mkdirs()

        val trainedData = File(tessDir, "$LANG.traineddata")
        if (!trainedData.exists() || trainedData.length() < 100_000L) {
            context.assets.open(TESSDATA_ASSET).use { input ->
                FileOutputStream(trainedData).use { output ->
                    input.copyTo(output)
                }
            }
        }
        return dataDir
    }

    /**
     * Extracts plain UTF-8 text from [bitmap] offline.
     */
    fun extractText(context: Context, bitmap: Bitmap): String {
        val dataDir = ensureTessData(context)
        val tess = TessBaseAPI()
        return try {
            if (!tess.init(dataDir.absolutePath, LANG)) {
                GoRoLog.e(TAG, "Tesseract init failed for ${dataDir.absolutePath}")
                return ""
            }
            tess.setImage(bitmap)
            (tess.utF8Text ?: "").trim()
        } catch (e: Exception) {
            GoRoLog.e(TAG, "OCR extractText failed", e)
            ""
        } finally {
            try {
                tess.recycle()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Extracts word-level text and pixel bounding boxes from [bitmap] for searchable PDF overlay.
     */
    fun extractWordBoxes(context: Context, bitmap: Bitmap): List<WordBox> {
        val dataDir = ensureTessData(context)
        val tess = TessBaseAPI()
        val words = mutableListOf<WordBox>()
        return try {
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
        } catch (e: Exception) {
            GoRoLog.e(TAG, "OCR extractWordBoxes failed", e)
            emptyList()
        } finally {
            try {
                tess.recycle()
            } catch (_: Exception) {
            }
        }
    }
}
