package za.kilowatch.ultimatefilemanager.recycle

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.lang.ref.WeakReference

/**
 * Shared helper for displaying a transient "Moved to Recycle Bin" Snackbar with an Undo action.
 *
 * - Duration: 5s on Mobile, 8s on Android TV.
 * - On Android TV, the Undo action button is D-pad focusable with standard yellow focus fill
 *   and dark text (respecting [ColorblindPalette]), restoring its original background on blur.
 * - Restores using `skipExisting = true` and `NonCancellable` IO so a tab switch never aborts
 *   a multi-file Undo mid-batch, and conflicting files are skipped and reported clearly.
 */
object RecycleBinUndoHelper {

    private const val DURATION_MOBILE_MS = 5000
    private const val DURATION_TV_MS = 8000

    private var activeSnackbarRef: WeakReference<Snackbar>? = null

    fun showUndoSnackbar(
        anchorView: View,
        lifecycleOwner: LifecycleOwner,
        movedIds: List<Long>,
        message: String,
        onRestored: () -> Unit = {}
    ) {
        if (movedIds.isEmpty()) return
        val context = anchorView.context
        val isTv = DeviceUtils.isTvDevice(context)
        val durationMs = if (isTv) DURATION_TV_MS else DURATION_MOBILE_MS
        var undoStarted = false

        activeSnackbarRef?.get()?.let { existing ->
            if (existing.isShownOrQueued) {
                existing.dismiss()
            }
        }

        val snackbar = Snackbar.make(anchorView, message, durationMs)
            .setBackgroundTint(ContextCompat.getColor(context, R.color.ufm_surface_variant))
            .setTextColor(ContextCompat.getColor(context, R.color.ufm_text_primary))
            .setActionTextColor(ContextCompat.getColor(context, R.color.ufm_primary))
            .setAction(context.getString(R.string.action_undo)) {
                if (undoStarted) return@setAction
                undoStarted = true
                lifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO + NonCancellable) {
                        RecycleBinManager.restoreByIdsDetailed(movedIds, skipExisting = true)
                    }
                    val feedback = when {
                        result.totalCount == 0 ->
                            context.getString(R.string.recycle_bin_undo_missing)
                        result.conflictCount > 0 && result.failedCount > 0 ->
                            context.getString(
                                R.string.recycle_bin_undo_conflict_and_failed,
                                result.succeededCount,
                                result.totalCount,
                                result.conflictCount,
                                result.failedCount
                            )
                        result.conflictCount > 0 ->
                            context.getString(
                                R.string.recycle_bin_undo_conflict,
                                result.succeededCount,
                                result.totalCount,
                                result.conflictCount
                            )
                        result.failedCount > 0 && result.succeededCount > 0 ->
                            context.getString(
                                R.string.recycle_bin_restored_partial,
                                result.succeededCount,
                                result.totalCount,
                                result.failedCount
                            )
                        result.succeededCount > 0 ->
                            context.getString(R.string.recycle_bin_restored_count, result.succeededCount)
                        else ->
                            context.getString(R.string.recycle_bin_undo_failed)
                    }
                    val isLong = result.conflictCount > 0 || result.failedCount > 0
                    // Show feedback before invoking onRestored() so callers that recreate() don't kill the Snackbar.
                    showFeedbackSnackbar(anchorView, feedback, isLong = isLong)
                    if (result.succeededCount > 0) {
                        onRestored()
                    }
                }
            }

        if (isTv) {
            styleTvActionButton(snackbar)
        }

        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                if (activeSnackbarRef?.get() === transientBottomBar) {
                    activeSnackbarRef = null
                }
            }
        })

        activeSnackbarRef = WeakReference(snackbar)
        snackbar.show()
    }

    fun showUndoSnackbar(
        fragment: Fragment,
        movedIds: List<Long>,
        message: String,
        onRestored: () -> Unit = {}
    ) {
        if (!fragment.isAdded || movedIds.isEmpty()) return
        val rootView = fragment.view ?: return
        showUndoSnackbar(
            anchorView = rootView,
            lifecycleOwner = fragment.viewLifecycleOwner,
            movedIds = movedIds,
            message = message,
            onRestored = {
                if (fragment.isAdded) onRestored()
            }
        )
    }

    private fun styleTvActionButton(snackbar: Snackbar) {
        val actionBtn = snackbar.view.findViewById<Button>(com.google.android.material.R.id.snackbar_action)
            ?: return
        val ctx = actionBtn.context
        val originalBg = actionBtn.background
        val defaultTextColor = ContextCompat.getColor(ctx, R.color.ufm_primary)
        val focusBgColor = ColorblindPalette.focusFill(ctx)
        val focusTextColor = ColorblindPalette.focusFillText(ctx)
        val cornerPx = 8f * ctx.resources.displayMetrics.density

        actionBtn.isFocusable = true
        actionBtn.isFocusableInTouchMode = false
        actionBtn.setTextColor(defaultTextColor)
        actionBtn.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                val bg = GradientDrawable().apply {
                    setColor(focusBgColor)
                    cornerRadius = cornerPx
                }
                v.background = bg
                (v as Button).setTextColor(focusTextColor)
            } else {
                v.background = originalBg
                (v as Button).setTextColor(defaultTextColor)
            }
        }
    }

    private fun showFeedbackSnackbar(anchorView: View, message: String, isLong: Boolean) {
        val ctx = anchorView.context
        val act = ctx as? Activity
        if (act != null && (act.isFinishing || act.isDestroyed)) return
        if (!anchorView.isAttachedToWindow) return
        Snackbar.make(anchorView, message, if (isLong) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
            .setBackgroundTint(ContextCompat.getColor(ctx, R.color.ufm_surface_variant))
            .setTextColor(ContextCompat.getColor(ctx, R.color.ufm_text_primary))
            .show()
    }
}
