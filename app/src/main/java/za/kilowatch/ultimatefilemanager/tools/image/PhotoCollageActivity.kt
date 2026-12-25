package za.kilowatch.ultimatefilemanager.tools.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.model.CollageLayoutTemplates
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.FileOutputStream

class PhotoCollageActivity : AppCompatActivity() {

    private var isTv = false
    private val selectedPaths = mutableListOf<String>()
    private var templateIndex = 0
    private var spacingPx = 12
    private var radiusPx = 16
    private var previewBitmap: Bitmap? = null
    private var previewJob: kotlinx.coroutines.Job? = null

    private lateinit var imgCollagePreview: ImageView
    private lateinit var seekSpacing: SeekBar
    private lateinit var seekRadius: SeekBar

    private val pickPhotos = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) {
            selectedPaths.clear()
            selectedPaths.addAll(uris.take(9).map { it.toString() })
            templateIndex = 0
            renderPreview()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_photo_collage_tv else R.layout.activity_photo_collage)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgCollagePreview = findViewById(R.id.imgCollagePreview)
        seekSpacing = findViewById(R.id.seekSpacing)
        seekRadius = findViewById(R.id.seekRadius)

        findViewById<View>(R.id.btnPickPhotos).setOnClickListener { pickPhotos.launch("image/*") }
        findViewById<View>(R.id.btnCycleLayout).setOnClickListener {
            if (selectedPaths.size >= 2) {
                val templates = CollageLayoutTemplates.templatesForCount(selectedPaths.size)
                templateIndex = (templateIndex + 1) % templates.size
                renderPreview()
            }
        }
        findViewById<View>(R.id.btnSave).setOnClickListener { saveCollage() }

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                spacingPx = seekSpacing.progress
                radiusPx = seekRadius.progress
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) { renderPreview() }
        }
        seekSpacing.setOnSeekBarChangeListener(seekListener)
        seekRadius.setOnSeekBarChangeListener(seekListener)

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let {
            selectedPaths.addAll(it.take(9))
            if (selectedPaths.size >= 2) renderPreview()
        }
    }

    override fun onDestroy() {
        previewJob?.cancel()
        imgCollagePreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        super.onDestroy()
    }

    private fun renderPreview() {
        if (selectedPaths.size < 2) return
        previewJob?.cancel()
        previewJob = lifecycleScope.launch(Dispatchers.IO) {
            val bmp = buildCollageBitmap(1080)
            withContext(Dispatchers.Main) {
                if (bmp != null) {
                    val old = previewBitmap
                    imgCollagePreview.setImageBitmap(bmp)
                    previewBitmap = bmp
                    old?.recycle()
                }
            }
        }
    }

    private fun saveCollage() {
        if (selectedPaths.size < 2) {
            Toast.makeText(this, getString(R.string.tool_error_min_files, 2), Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bmp = buildCollageBitmap(2048) ?: return@launch
            try {
                val outDir = ToolFileStagingHelper.defaultOutputDirectory(this@PhotoCollageActivity, selectedPaths.firstOrNull())
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, "collage_${System.currentTimeMillis()}.jpg")
                FileOutputStream(outFile).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
                ToolFileStagingHelper.notifyMediaScanner(this@PhotoCollageActivity, listOf(outFile))
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PhotoCollageActivity, getString(R.string.tool_success_saved, outFile.absolutePath), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PhotoCollageActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                bmp.recycle()
            }
        }
    }

    private fun buildCollageBitmap(canvasSize: Int): Bitmap? {
        val count = selectedPaths.size.coerceIn(2, 9)
        val templates = CollageLayoutTemplates.templatesForCount(count)
        val template = templates[templateIndex % templates.size]
        val scale = canvasSize / 1080f
        val pad = spacingPx * scale
        val rad = radiusPx * scale

        val out = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        for (i in 0 until minOf(count, template.cells.size)) {
            val cell = template.cells[i]
            val dst = RectF(
                cell.left * canvasSize + pad,
                cell.top * canvasSize + pad,
                cell.right * canvasSize - pad,
                cell.bottom * canvasSize - pad
            )
            if (dst.width() <= 1f || dst.height() <= 1f) continue
            val photo = decodeBounded(selectedPaths[i], canvasSize) ?: continue
            val src = centerCropRect(photo.width, photo.height, dst.width() / dst.height())
            canvas.save()
            val clip = Path().apply { addRoundRect(dst, rad, rad, Path.Direction.CW) }
            canvas.clipPath(clip)
            canvas.drawBitmap(photo, src, dst, paint)
            canvas.restore()
            photo.recycle()
        }
        return out
    }

    private fun centerCropRect(srcW: Int, srcH: Int, targetAspect: Float): Rect {
        val srcAspect = srcW.toFloat() / srcH.coerceAtLeast(1)
        return if (srcAspect > targetAspect) {
            val newW = (srcH * targetAspect).toInt()
            val x = (srcW - newW) / 2
            Rect(x, 0, x + newW, srcH)
        } else {
            val newH = (srcW / targetAspect).toInt()
            val y = (srcH - newH) / 2
            Rect(0, y, srcW, y + newH)
        }
    }

    private fun decodeBounded(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ToolFileStagingHelper.openInput(this, path)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return ToolFileStagingHelper.openInput(this, path)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
