package za.kilowatch.ultimatefilemanager.tools.image

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.nio.FloatBuffer
import java.util.Collections

/**
 * 100% offline on-device background removal powered by ONNX Runtime and pre-bundled U²-Net-P (`u2netp.onnx`).
 */
object BackgroundRemoverEngine {

    private const val MODEL_ASSET = "models/u2netp.onnx"
    private const val INPUT_SIZE = 320

    @Volatile
    private var cachedEnv: OrtEnvironment? = null

    @Volatile
    private var cachedSession: OrtSession? = null

    @Synchronized
    private fun getSession(context: Context): Pair<OrtEnvironment, OrtSession> {
        val existingEnv = cachedEnv
        val existingSession = cachedSession
        if (existingEnv != null && existingSession != null) {
            return existingEnv to existingSession
        }
        val env = OrtEnvironment.getEnvironment()
        val modelBytes = context.applicationContext.assets.open(MODEL_ASSET).use { it.readBytes() }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        val session = env.createSession(modelBytes, opts)
        cachedEnv = env
        cachedSession = session
        return env to session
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
                val range = (maxV - minV).takeIf { it > 1e-6f } ?: 1f
                val maskPixels = IntArray(planeSize)
                var idx = 0
                for (y in 0 until INPUT_SIZE) {
                    for (x in 0 until INPUT_SIZE) {
                        val norm = ((matte[y][x] - minV) / range).coerceIn(0f, 1f)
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
        maskFull.recycle()

        val cutoutPx = IntArray(w * h)
        for (i in srcPx.indices) {
            val alpha = (mskPx[i] ushr 24) and 0xFF
            val rgb = srcPx[i] and 0x00FFFFFF
            cutoutPx[i] = (alpha shl 24) or rgb
        }

        val cutout = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cutout.setPixels(cutoutPx, 0, w, 0, 0, w, h)

        if (backgroundColor == null) return cutout

        val composited = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composited)
        canvas.drawColor(backgroundColor)
        canvas.drawBitmap(cutout, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        cutout.recycle()
        return composited
    }
}
