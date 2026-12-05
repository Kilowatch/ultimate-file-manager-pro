package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import android.content.Intent
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareEditActivity
import za.kilowatch.ultimatefilemanager.network.ShareType

/**
 * Presents the dedicated UFMStandard Read-Only dialog (distinct from writable
 * Paste / transfer confirmation dialogs) on both Mobile and Android TV.
 *
 * - When read-only is due to the UFM connection setting ([DestinationWritabilityChecker.WriteAccess.READ_ONLY_SETTING])
 *   for an editable network share (non-DLNA), offers "Edit Connection" alongside "OK".
 * - When read-only is enforced by the remote server / OS ([DestinationWritabilityChecker.WriteAccess.READ_ONLY_SERVER])
 *   or DLNA, shows an informational dialog with a single "OK" button.
 */
object ReadOnlyDialogHelper {

    fun showReadOnlyDialog(
        context: Context,
        share: NetworkShare?,
        access: DestinationWritabilityChecker.WriteAccess
    ) {
        val canEditShare = access == DestinationWritabilityChecker.WriteAccess.READ_ONLY_SETTING &&
            share != null &&
            share.type != ShareType.DLNA &&
            share.type != ShareType.TV

        if (canEditShare && share != null) {
            val shareLabel = share.name.ifBlank { share.host.ifBlank { "Network Share" } }
            UfmDialogHelper.showConfirmation(
                context = context,
                title = context.getString(R.string.dialog_readonly_connection_title),
                message = context.getString(R.string.dialog_readonly_connection_msg, shareLabel),
                iconRes = R.drawable.ic_lock,
                positiveText = context.getString(R.string.action_edit_connection),
                negativeText = context.getString(R.string.btn_ok),
                onPositive = {
                    val intent = Intent(context, NetworkShareEditActivity::class.java).apply {
                        putExtra(NetworkShareEditActivity.EXTRA_SHARE_ID, share.id)
                    }
                    context.startActivity(intent)
                }
            )
        } else {
            UfmDialogHelper.showConfirmation(
                context = context,
                title = context.getString(R.string.dialog_readonly_folder_title),
                message = context.getString(R.string.dialog_readonly_server_msg),
                iconRes = R.drawable.ic_lock,
                positiveText = context.getString(R.string.btn_ok),
                negativeText = null,
                onPositive = {}
            )
        }
    }
}
