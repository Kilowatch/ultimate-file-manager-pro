package za.kilowatch.ultimatefilemanager.tools.image

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.FloatBuffer
import java.util.Collections

/**
 * 100% offline on-device background removal powered by ONNX Runtime and pre-bundled U²-Net-P (`u2netp.onnx`).
 */
object BackgroundRemoverEngine {

    private const val MODEL_ASSET = "models/u2netp.onnx"
    private const val MODEL_MIN_BYTES = 1_000_000L
    private const val INPUT_SIZE = 320

    @Volatile
    private var cachedEnv: OrtEnvironment? = null

    @Volatile
    private var cachedSession: OrtSession? = null

    data class RemovalOutput(
        val cutout: Bitmap,
        val alphaMask: Bitmap
    )

    @Synchronized
    private fun ensureModelFile(context: Context): File {
        val modelsDir = File(context.applicationContext.filesDir, "models")
        if (!modelsDir.exists()) modelsDir.mkdirs()

        val modelFile = File(modelsDir, "u2netp.onnx")
        if (modelFile.exists() && modelFile.length() >= MODEL_MIN_BYTES) {
            return modelFile
        }

        val tmpFile = File(modelsDir, "u2netp.onnx.tmp")
        try {
            if (tmpFile.exists()) tmpFile.delete()
            context.applicationContext.assets.open(MODEL_ASSET).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }
            val extractedLen = tmpFile.length()
            if (extractedLen < MODEL_MIN_BYTES) {
                tmpFile.delete()
                throw IOException("Extracted u2netp.onnx is incomplete ($extractedLen bytes)")
            }
            if (modelFile.exists()) modelFile.delete()
            if (!tmpFile.renameTo(modelFile)) {
                tmpFile.copyTo(modelFile, overwrite = true)
                tmpFile.delete()
            }
            return modelFile
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    @Synchronized
    private fun getSession(context: Context): Pair<OrtEnvironment, OrtSession> {
        val existingEnv = cachedEnv
        val existingSession = cachedSession
        if (existingEnv != null && existingSession != null) {
            return existingEnv to existingSession
        }
        val env = OrtEnvironment.getEnvironment()
        val modelFile = ensureModelFile(context)
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        val session = env.createSession(modelFile.absolutePath, opts)
        cachedEnv = env
        cachedSession = session
        return env to session
    }

    /**
     * Runs U²-Net-P inference and returns both the transparent ARGB foreground [RemovalOutput.cutout]
     * (preserving any existing source alpha) and the full-resolution [RemovalOutput.alphaMask].
     */
    fun removeBackgroundWithMask(
        context: Context,
        source: Bitmap
    ): RemovalOutput {
        val (env, session) = getSession(context)
        val scaled = Bitmap.createScaledBitmap(source, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        if (scaled !== source) scaled.recycle()

        // U2-Net normalization: mean=(0.485, 0.456, 0.406), std=(0.229, 0.224, 0.225), NCHW
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val inputData = FloatArray(3 * planeSize)
        val meanR = 0.485f; val meanG = 0.456f; val meanB = 0.406f
        val stdR = 0.229f; val stdG = 0.224f; val stdB = 0.225f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            inputData[i] = (r - meanR) / stdR
            inputData[planeSize + i] = (g - meanG) / stdG
            inputData[2 * planeSize + i] = (b - meanB) / stdB
        }

        val inputName = session.inputNames.iterator().next()
        val shape = longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())

        val maskSmall = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), shape).use { tensor ->
            session.run(Collections.singletonMap(inputName, tensor)).use { results ->
                @Suppress("UNCHECKED_CAST")
                val out4d = results[0].value as Array<Array<Array<FloatArray>>>
                val matte = out4d[0][0]
                var minV = Float.MAX_VALUE
                var maxV = -Float.MAX_VALUE
                for (y in 0 until INPUT_SIZE) {
                    for (x in 0 until INPUT_SIZE) {
                        val v = matte[y][x]
                        if (v < minV) minV = v
                        if (v > maxV) maxV = v
                    }
                }
                val diff = maxV - minV
                val isDegenerate = diff < 0.05f
                val maskPixels = IntArray(planeSize)
                var idx = 0
                for (y in 0 until INPUT_SIZE) {
                    for (x in 0 until INPUT_SIZE) {
                        val rawVal = matte[y][x]
                        val norm = if (isDegenerate) {
                            // Avoid amplifying tiny background noise or zeroing uniform foreground
                            rawVal.coerceIn(0f, 1f)
                        } else {
                            ((rawVal - minV) / diff).coerceIn(0f, 1f)
                        }
                        val a = (norm * 255f).toInt().coerceIn(0, 255)
                        maskPixels[idx++] = Color.argb(a, 255, 255, 255)
                    }
                }
                maskSmall.setPixels(maskPixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            }
        }

        val maskFull = Bitmap.createScaledBitmap(maskSmall, source.width, source.height, true)
        maskSmall.recycle()

        val w = source.width
        val h = source.height
        val srcPx = IntArray(w * h)
        val mskPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)
        maskFull.getPixels(mskPx, 0, w, 0, 0, w, h)

        val cutoutPx = IntArray(w * h)
        for (i in srcPx.indices) {
            val maskAlpha = (mskPx[i] ushr 24) and 0xFF
            val srcAlpha = (srcPx[i] ushr 24) and 0xFF
            val finalAlpha = (maskAlpha * srcAlpha) / 255
            val rgb = srcPx[i] and 0x00FFFFFF
            cutoutPx[i] = (finalAlpha shl 24) or rgb
        }

        val cutout = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cutout.setPixels(cutoutPx, 0, w, 0, 0, w, h)
        return RemovalOutput(cutout = cutout, alphaMask = maskFull)
    }

    /**
     * Composites a transparent foreground [cutout] over [backgroundColor] (or returns a fresh copy
     * if [backgroundColor] is null).
     */
    fun applyBackground(cutout: Bitmap, backgroundColor: Int?): Bitmap {
        if (backgroundColor == null) {
            return cutout.copy(Bitmap.Config.ARGB_8888, false)
        }
        val composited = Bitmap.createBitmap(cutout.width, cutout.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composited)
        canvas.drawColor(backgroundColor)
        canvas.drawBitmap(cutout, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        return composited
    }

    /**
     * Produces a foreground cutout Bitmap of the same dimensions as [source].
     * If [backgroundColor] is null, background pixels are transparent (ARGB PNG);
     * otherwise the cutout is composited over [backgroundColor].
     */
    fun removeBackground(
        context: Context,
        source: Bitmap,
        backgroundColor: Int? = null
    ): Bitmap {
        val output = removeBackgroundWithMask(context, source)
        output.alphaMask.recycle()
        if (backgroundColor == null) return output.cutout
        val composited = applyBackground(output.cutout, backgroundColor)
        output.cutout.recycle()
        return composited
    }
}
