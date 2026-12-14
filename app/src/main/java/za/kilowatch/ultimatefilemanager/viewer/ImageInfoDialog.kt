package za.kilowatch.ultimatefilemanager.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * UFMStandard glass dialog presenting file details and EXIF metadata (Feature 2).
 *
 * Gracefully hides any unavailable fields, supports tap-to-copy GPS, "Open in Maps",
 * and a shortcut to UFM's [ExifToolsActivity] on Mobile.
 */
object ImageInfoDialog {

    fun show(
        activity: AppCompatActivity,
        file: File,
        contentUriOverride: Uri? = null,
        isNetwork: Boolean = false,
        displayPathOverride: String? = null,
        fallbackWidth: Int = 0,
        fallbackHeight: Int = 0,
        onDismiss: (() -> Unit)? = null
    ) {
        activity.lifecycleScope.launch {
            val info = try {
                ImageInfoExtractor.extract(
                    context = activity,
                    file = file,
                    contentUriOverride = contentUriOverride,
                    isNetwork = isNetwork,
                    displayPathOverride = displayPathOverride,
                    fallbackWidth = fallbackWidth,
                    fallbackHeight = fallbackHeight
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    onDismiss?.invoke()
                }
                return@launch
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            showDialog(activity, file, info, onDismiss)
        }
    }

    private fun showDialog(
        activity: AppCompatActivity,
        file: File,
        info: ImageMetadataInfo,
        onDismiss: (() -> Unit)?
    ) {
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_image_info_tv else R.layout.dialog_image_info
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)
        val rowsContainer = view.findViewById<LinearLayout>(R.id.layoutMetadataRows)

        val labelColor = ContextCompat.getColor(
            activity,
            if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary
        )
        val valueColor = ContextCompat.getColor(
            activity,
            if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary
        )
        val density = activity.resources.displayMetrics.density

        fun addRow(labelRes: Int, value: String?) {
            if (value.isNullOrBlank()) return
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
            }
            val lbl = TextView(activity).apply {
                text = activity.getString(labelRes)
                setTextColor(labelColor)
                textSize = if (isTv) 13f else 12f
            }
            val valTv = TextView(activity).apply {
                text = value
                setTextColor(valueColor)
                textSize = if (isTv) 16f else 14f
                setTextIsSelectable(!isTv)
            }
            row.addView(lbl)
            row.addView(valTv)
            rowsContainer.addView(row)
        }

        addRow(R.string.image_info_file_name, info.fileName)
        addRow(R.string.image_info_path, info.displayPath)
        addRow(R.string.image_info_resolution, info.resolution)
        addRow(R.string.image_info_file_size, info.fileSize)
        addRow(R.string.image_info_date_taken, info.dateTaken)
        addRow(R.string.image_info_date_modified, info.dateModified)

        if (info.hasAnyExif) {
            val sectionHeader = TextView(activity).apply {
                text = activity.getString(R.string.image_info_section_exif)
                setTextColor(labelColor)
                textSize = if (isTv) 14f else 12f
                setPadding(0, (14 * density).toInt(), 0, (4 * density).toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            rowsContainer.addView(sectionHeader)

            addRow(R.string.image_info_camera, info.cameraMakeModel)
            addRow(R.string.image_info_aperture, info.aperture)
            addRow(R.string.image_info_shutter_speed, info.shutterSpeed)
            addRow(R.string.image_info_iso, info.iso)
            addRow(R.string.image_info_focal_length, info.focalLength)
            addRow(R.string.image_info_gps, info.gpsDisplay)
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        // GPS Actions
        val gpsRow = view.findViewById<View>(R.id.layoutGpsActions)
        if (info.gpsDisplay != null && info.gpsLat != null && info.gpsLon != null) {
            gpsRow.visibility = View.VISIBLE
            view.findViewById<View>(R.id.btnCopyGps)?.setOnClickListener {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("GPS", info.gpsDisplay))
                Toast.makeText(activity, R.string.viewer_gps_copied, Toast.LENGTH_SHORT).show()
            }
            view.findViewById<View>(R.id.btnOpenMaps)?.setOnClickListener {
                val label = Uri.encode(info.fileName)
                val geoUri = Uri.parse("geo:${info.gpsLat},${info.gpsLon}?q=${info.gpsLat},${info.gpsLon}($label)")
                val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
                try {
                    activity.startActivity(mapIntent)
                } catch (_: Exception) {
                    Toast.makeText(activity, R.string.viewer_no_maps_app, Toast.LENGTH_SHORT).show()
                }
            }
        }

        // EXIF Tools shortcut (Mobile local/SAF images)
        val btnExifTools = view.findViewById<View>(R.id.btnOpenExifTools)
        if (!isTv && info.canOpenExifTools) {
            btnExifTools.visibility = View.VISIBLE
            btnExifTools.setOnClickListener {
                dialog.dismiss()
                activity.startActivity(
                    Intent(activity, ExifToolsActivity::class.java).apply {
                        putStringArrayListExtra(
                            ExifToolsActivity.EXTRA_FILE_PATHS,
                            arrayListOf(file.absolutePath)
                        )
                    }
                )
            }
        }

        val btnClose = view.findViewById<View>(R.id.btnClose)
        btnClose?.setOnClickListener { dialog.dismiss() }

        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss.invoke() }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            btnClose?.requestFocus()
        }
    }
}
