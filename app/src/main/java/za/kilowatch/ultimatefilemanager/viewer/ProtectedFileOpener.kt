package za.kilowatch.ultimatefilemanager.viewer

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager
import za.kilowatch.ultimatefilemanager.storage.ProtectedStagingPolicy
import za.kilowatch.ultimatefilemanager.ui.ProtectedAccessDialog
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Centralized entry-point coordinator for opening files across Standalone, Tabbed, Twin Window,
 * Search, Storage Analyzer, and Categories.
 */
object ProtectedFileOpener {

    private const val PROGRESS_UI_THROTTLE_MS = 60L

    fun openFile(
        activity: Activity,
        scope: CoroutineScope,
        file: File,
        transitionView: View? = null,
        onRequestSaf: (() -> Unit)? = null,
        onFallbackExternal: (File) -> Unit
    ) {
        if (!ProtectedFileStagingManager.isProtectedOrUnreadable(activity, file)) {
            if (!FileViewerRouter.openFile(activity, file, transitionView)) {
                onFallbackExternal(file)
            }
            return
        }

        var stagingJob: Job? = null
        var progressDialog: AlertDialog? = null
        var progressIndicator: LinearProgressIndicator? = null
        var txtBytes: TextView? = null
        val lastProgressPostMs = AtomicLong(0L)

        fun dismissProgressSafely() {
            val d = progressDialog
            progressDialog = null
            if (d != null) {
                runCatching {
                    if (d.isShowing) d.dismiss()
                }
            }
        }

        fun showProgressDialog(fileName: String) {
            if (progressDialog != null || activity.isFinishing || activity.isDestroyed) return
            val isTv = DeviceUtils.isTvDevice(activity)
            val layoutRes = if (isTv) {
                R.layout.dialog_protected_staging_progress_tv
            } else {
                R.layout.dialog_protected_staging_progress
            }
            val view = LayoutInflater.from(activity).inflate(layoutRes, null)
            view.findViewById<TextView>(R.id.txtStagingFileName).text = fileName
            progressIndicator = view.findViewById(R.id.progressStaging)
            txtBytes = view.findViewById(R.id.txtStagingBytes)
            val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelStaging)

            val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
                .setView(view)
                .setCancelable(false)
                .create()
            btnCancel.setOnClickListener {
                stagingJob?.cancel()
                dismissProgressSafely()
                Toast.makeText(activity, R.string.protected_staging_cancelled, Toast.LENGTH_SHORT).show()
            }
            dialog.show()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (isTv) btnCancel.requestFocus()
            progressDialog = dialog
        }

        stagingJob = scope.launch {
            var delayTimerJob: Job? = null
            try {
                // Resolve authorized backend off main thread (allows lazy local ADB reconnect)
                val resolved = withContext(Dispatchers.IO) {
                    ProtectedFileStagingManager.resolveAuthorizedBackend(activity, file)
                }

                if (resolved == null) {
                    ProtectedAccessDialog.showPermissionGuidance(
                        activity = activity,
                        path = file.absolutePath,
                        wasRevoked = false,
                        onRequestSaf = onRequestSaf
                    )
                    return@launch
                }

                val (backend, safUri) = resolved
                val estimatedSize = withContext(Dispatchers.IO) {
                    val directLen = try { file.length() } catch (_: Exception) { 0L }
                    if (directLen > 0L) directLen
                    else ProtectedFileStagingManager.getOriginalFileSize(activity, file.absolutePath, backend, safUri)
                }

                if (ProtectedStagingPolicy.shouldShowProgressImmediately(estimatedSize)) {
                    showProgressDialog(file.name)
                } else {
                    delayTimerJob = launch {
                        delay(ProtectedStagingPolicy.PROGRESS_DELAY_MS)
                        showProgressDialog(file.name)
                    }
                }

                val isBuiltIn = FileViewerRouter.canOpenInternally(file.extension.lowercase()) ||
                    FileViewerRouter.isDotConfigFile(file.name)

                val result = ProtectedFileStagingManager.stageFile(
                    context = activity,
                    originalPath = file.absolutePath,
                    backend = backend,
                    safUri = safUri,
                    isBuiltInViewer = isBuiltIn,
                    onProgress = { copied, total ->
                        val now = System.currentTimeMillis()
                        val prev = lastProgressPostMs.get()
                        if (copied < total && (now - prev) < PROGRESS_UI_THROTTLE_MS) return@stageFile
                        lastProgressPostMs.set(now)
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (progressDialog?.isShowing == true) {
                                if (total > 0L) {
                                    progressIndicator?.isIndeterminate = false
                                    progressIndicator?.max = 100
                                    progressIndicator?.progress = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                                    txtBytes?.text = activity.getString(
                                        R.string.protected_staging_progress_bytes,
                                        Formatter.formatShortFileSize(activity, copied),
                                        Formatter.formatShortFileSize(activity, total)
                                    )
                                } else {
                                    txtBytes?.text = Formatter.formatShortFileSize(activity, copied)
                                }
                            }
                        }
                    }
                )

                delayTimerJob?.cancel()
                dismissProgressSafely()

                if (activity.isFinishing || activity.isDestroyed) return@launch

                result.fold(
                    onSuccess = { handle ->
                        val handled = FileViewerRouter.openProtectedStagedFile(
                            context = activity,
                            handle = handle,
                            transitionView = transitionView
                        )
                        if (!handled) {
                            ProtectedFileStagingManager.markAsExternalApp(activity, handle.stagedFile.absolutePath)
                            onFallbackExternal(handle.stagedFile)
                        }
                    },
                    onFailure = { err ->
                        when (err) {
                            is ProtectedFileStagingManager.InsufficientStorageException -> {
                                Toast.makeText(
                                    activity,
                                    R.string.protected_staging_insufficient_space,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            is SecurityException -> {
                                ProtectedAccessDialog.showPermissionGuidance(
                                    activity = activity,
                                    path = file.absolutePath,
                                    wasRevoked = true,
                                    onRequestSaf = onRequestSaf
                                )
                            }
                            else -> {
                                Toast.makeText(
                                    activity,
                                    activity.getString(
                                        R.string.protected_staging_failed,
                                        err.localizedMessage ?: "I/O error"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.protected_staging_failed, e.localizedMessage ?: "Permission denied"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                delayTimerJob?.cancel()
                dismissProgressSafely()
            }
        }
    }
}
