package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.TransferErrorCategory
import za.kilowatch.ultimatefilemanager.util.TransferOutcomeTracker

/**
 * Truthful UFMStandard outcome presenter for Copy, Move, Delete, Rename, and Create Folder.
 *
 * - All succeeded: delegates to [onSuccessFeedback] with [successMessage].
 * - All skipped (0 succeeded, 0 failed): delegates to [onSuccessFeedback] with skipped notice.
 * - Partial or all failed: immediately shows a UFMStandard glass dialog (Mobile & TV) with
 *   explicit counts and up to 15 failed items with localized reasons ("...and N more" if larger).
 */
object TransferResultDialogHelper {

    fun localizeCategory(context: Context, category: TransferErrorCategory): String {
        return when (category) {
            TransferErrorCategory.READ_ONLY_SETTING -> context.getString(R.string.transfer_err_readonly_setting)
            TransferErrorCategory.READ_ONLY_SERVER -> context.getString(R.string.transfer_err_readonly_server)
            TransferErrorCategory.PERMISSION_DENIED -> context.getString(R.string.transfer_err_permission_denied)
            TransferErrorCategory.SIZE_MISMATCH -> context.getString(R.string.transfer_err_size_mismatch)
            TransferErrorCategory.STALE_HANDLE -> context.getString(R.string.transfer_err_stale_handle)
            TransferErrorCategory.NOT_FOUND -> context.getString(R.string.transfer_err_not_found)
            TransferErrorCategory.NETWORK_IO -> context.getString(R.string.transfer_err_network_io)
            TransferErrorCategory.UNKNOWN -> context.getString(R.string.transfer_err_unknown)
        }
    }

    fun showOutcome(
        context: Context,
        operationLabel: String,
        successMessage: String,
        tracker: TransferOutcomeTracker,
        onSuccessFeedback: (String) -> Unit
    ) {
        when {
            tracker.failedCount > 0 -> {
                val title = if (tracker.succeededCount > 0) {
                    context.getString(R.string.transfer_result_partial_title, operationLabel)
                } else {
                    context.getString(R.string.transfer_result_failed_title, operationLabel)
                }

                val summaryHeader = when {
                    tracker.succeededCount == 0 ->
                        context.getString(R.string.transfer_result_all_failed_summary, tracker.failedCount)
                    tracker.skippedCount > 0 ->
                        context.getString(
                            R.string.transfer_result_summary_with_skipped,
                            tracker.succeededCount,
                            tracker.failedCount,
                            tracker.skippedCount
                        )
                    else ->
                        context.getString(
                            R.string.transfer_result_summary,
                            tracker.succeededCount,
                            tracker.failedCount
                        )
                }

                val (preview, overflow) = tracker.failurePreview(TransferOutcomeTracker.MAX_PREVIEW_ITEMS)
                val body = buildString {
                    append(summaryHeader)
                    if (preview.isNotEmpty()) {
                        append("\n\n")
                        preview.forEachIndexed { idx, item ->
                            val reason = localizeCategory(context, item.category)
                            append("• ")
                            append(item.name)
                            append(" — ")
                            append(reason)
                            if (idx < preview.lastIndex) append('\n')
                        }
                        if (overflow > 0) {
                            append('\n')
                            append(context.getString(R.string.transfer_result_more_items, overflow))
                        }
                    }
                }

                UfmDialogHelper.showConfirmation(
                    context = context,
                    title = title,
                    message = body,
                    iconRes = R.drawable.ic_warning,
                    positiveText = context.getString(R.string.btn_ok),
                    negativeText = null,
                    onPositive = {}
                )
            }
            tracker.isAllSkipped -> {
                onSuccessFeedback(context.getString(R.string.transfer_skipped_only, tracker.skippedCount))
            }
            tracker.succeededCount > 0 -> {
                onSuccessFeedback(successMessage)
            }
        }
    }
}
