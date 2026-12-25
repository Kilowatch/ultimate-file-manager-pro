package za.kilowatch.ultimatefilemanager.download

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R

/**
 * RecyclerView adapter for active, queued, scheduled, paused, failed, and completed transfers.
 * Supports stable IDs, granular PAYLOAD_PROGRESS updates (preserving Android TV D-pad focus),
 * per-segment progress visualization ([SegmentedProgressView]), priority/category/connection badges,
 * and click + long-press / overflow actions.
 */
class DownloadTransferAdapter(
    private val isTv: Boolean,
    private val onPauseResumeClicked: (DownloadTransferManager.TransferItem) -> Unit,
    private val onCancelClicked: (DownloadTransferManager.TransferItem) -> Unit,
    private val onItemClicked: ((DownloadTransferManager.TransferItem) -> Unit)? = null,
    private val onMoreClicked: ((DownloadTransferManager.TransferItem) -> Unit)? = null
) : RecyclerView.Adapter<DownloadTransferAdapter.TransferViewHolder>() {

    companion object {
        const val PAYLOAD_PROGRESS = "payload_progress"
    }

    private val items = mutableListOf<DownloadTransferManager.TransferItem>()

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = fnv1a64(items[position].id)

    private fun fnv1a64(str: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (c in str) {
            hash = hash xor c.code.toLong()
            hash *= 0x100000001b3L
        }
        return hash
    }

    fun submitList(newItems: List<DownloadTransferManager.TransferItem>) {
        if (items.isEmpty() && newItems.isNotEmpty()) {
            items.addAll(newItems)
            notifyDataSetChanged()
            return
        }
        if (newItems.isEmpty()) {
            val count = items.size
            items.clear()
            notifyItemRangeRemoved(0, count)
            return
        }

        val oldIds = items.map { it.id }
        val newIds = newItems.map { it.id }

        if (oldIds != newIds) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
            return
        }

        for (i in newItems.indices) {
            items[i] = newItems[i]
            notifyItemChanged(i, PAYLOAD_PROGRESS)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TransferViewHolder {
        val layoutRes = if (isTv) R.layout.item_download_transfer_tv else R.layout.item_download_transfer
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return TransferViewHolder(view)
    }

    override fun onBindViewHolder(holder: TransferViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_PROGRESS)) {
            holder.bindProgressOnly(items[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onBindViewHolder(holder: TransferViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class TransferViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imgIcon: ImageView? = itemView.findViewById(R.id.imgTransferIcon)
        private val txtTitle: TextView? = itemView.findViewById(R.id.txtTransferTitle)
        private val txtSizeSpeed: TextView? = itemView.findViewById(R.id.txtTransferSizeSpeed)
        private val txtEtaPeers: TextView? = itemView.findViewById(R.id.txtTransferEtaPeers)
        private val txtBadges: TextView? = itemView.findViewById(R.id.txtTransferBadges)
        private val txtPercent: TextView? = itemView.findViewById(R.id.txtTransferPercent)
        private val progressBar: ProgressBar? = itemView.findViewById(R.id.progressTransfer)
        private val segmentedProgress: SegmentedProgressView? = itemView.findViewById(R.id.segmentedProgressTransfer)
        private val btnPauseResume: ImageView? = itemView.findViewById(R.id.btnTransferPauseResume)
        private val btnMore: ImageView? = itemView.findViewById(R.id.btnTransferMore)
        private val btnCancel: ImageView? = itemView.findViewById(R.id.btnTransferCancel)

        fun bind(item: DownloadTransferManager.TransferItem) {
            txtTitle?.text = item.title

            val iconRes = when (item.type) {
                DownloadTransferManager.TransferType.DIRECT_HTTP -> R.drawable.ic_link
                DownloadTransferManager.TransferType.TORRENT -> R.drawable.ic_file_torrent
                DownloadTransferManager.TransferType.MAGNET -> R.drawable.ic_magnet
            }
            imgIcon?.setImageResource(iconRes)

            if (isTv) {
                btnPauseResume?.isFocusable = false
                btnMore?.isFocusable = false
                btnCancel?.isFocusable = false
            }

            bindProgressOnly(item)

            itemView.setOnClickListener {
                if (onItemClicked != null) {
                    onItemClicked.invoke(item)
                } else if (item.state != DownloadTransferManager.TransferState.COMPLETED) {
                    onPauseResumeClicked(item)
                }
            }
            itemView.setOnLongClickListener {
                onMoreClicked?.invoke(item)
                onMoreClicked != null
            }
            btnPauseResume?.setOnClickListener { onPauseResumeClicked(item) }
            btnMore?.setOnClickListener { onMoreClicked?.invoke(item) }
            btnCancel?.setOnClickListener { onCancelClicked(item) }
        }

        fun bindProgressOnly(item: DownloadTransferManager.TransferItem) {
            val ctx = itemView.context
            txtTitle?.text = item.title

            val useSegmented = item.type == DownloadTransferManager.TransferType.DIRECT_HTTP &&
                item.state != DownloadTransferManager.TransferState.CHECKING &&
                item.totalBytes > 0L &&
                item.segments.isNotEmpty()

            if (useSegmented && segmentedProgress != null) {
                progressBar?.visibility = View.GONE
                segmentedProgress.visibility = View.VISIBLE
                segmentedProgress.setProgressState(item.segments, item.totalBytes, item.progressPercent)
            } else {
                segmentedProgress?.visibility = View.GONE
                progressBar?.visibility = View.VISIBLE
                progressBar?.isIndeterminate =
                    item.state == DownloadTransferManager.TransferState.DOWNLOADING && item.totalBytes <= 0L
                progressBar?.progress = item.progressPercent
            }

            txtPercent?.text = if (item.totalBytes <= 0L && item.state == DownloadTransferManager.TransferState.DOWNLOADING) {
                "…"
            } else {
                "${item.progressPercent}%"
            }

            val speedText = formatSpeed(item.speedBytesPerSec)
            val downloadedText = formatSize(item.downloadedBytes)
            val totalText = if (item.totalBytes > 0L) formatSize(item.totalBytes) else ""

            txtSizeSpeed?.text = when (item.state) {
                DownloadTransferManager.TransferState.DOWNLOADING -> {
                    if (totalText.isNotEmpty()) "$downloadedText / $totalText • $speedText"
                    else "$downloadedText • $speedText"
                }
                DownloadTransferManager.TransferState.CHECKING -> {
                    ctx.getString(R.string.download_state_checking_percent, item.progressPercent)
                }
                DownloadTransferManager.TransferState.QUEUED -> {
                    if (item.errorMessage != null) item.errorMessage!!
                    else if (totalText.isNotEmpty()) "${ctx.getString(R.string.download_state_queued)} • $downloadedText / $totalText"
                    else ctx.getString(R.string.download_state_queued)
                }
                DownloadTransferManager.TransferState.SCHEDULED -> {
                    if (totalText.isNotEmpty()) "${ctx.getString(R.string.download_state_scheduled)} • $totalText"
                    else ctx.getString(R.string.download_state_scheduled)
                }
                DownloadTransferManager.TransferState.PAUSED -> {
                    val label = ctx.getString(R.string.download_state_paused)
                    if (totalText.isNotEmpty()) "$label • $downloadedText / $totalText" else label
                }
                DownloadTransferManager.TransferState.QUEUED_WIFI -> {
                    ctx.getString(R.string.download_state_waiting_wifi)
                }
                DownloadTransferManager.TransferState.QUEUED_CHARGING -> {
                    ctx.getString(R.string.download_state_waiting_charging)
                }
                DownloadTransferManager.TransferState.QUEUED_BATTERY -> {
                    ctx.getString(R.string.download_state_waiting_battery)
                }
                DownloadTransferManager.TransferState.QUEUED_ROAMING -> {
                    ctx.getString(R.string.download_state_waiting_roaming)
                }
                DownloadTransferManager.TransferState.COMPLETED -> {
                    val label = ctx.getString(R.string.download_state_completed)
                    if (totalText.isNotEmpty()) "$label • $totalText" else label
                }
                DownloadTransferManager.TransferState.ERROR -> {
                    "${ctx.getString(R.string.download_state_error)}: ${item.errorMessage ?: ""}"
                }
            }

            txtEtaPeers?.text = when (item.state) {
                DownloadTransferManager.TransferState.DOWNLOADING -> {
                    if (item.type == DownloadTransferManager.TransferType.TORRENT ||
                        item.type == DownloadTransferManager.TransferType.MAGNET
                    ) {
                        if (item.speedBytesPerSec == 0L && item.connectedPeers == 0) {
                            if (item.totalPeers > 0) "Connecting… (${item.totalPeers} in swarm)"
                            else "Connecting to tracker & peers…"
                        } else {
                            val etaPart = if (item.etaSeconds > 0) "ETA: ${formatEta(item.etaSeconds)}" else "ETA: Calculating…"
                            val swarmPart = if (item.totalPeers > 0) " (${item.totalPeers} in swarm)" else ""
                            "$etaPart • Peers: ${item.connectedPeers}$swarmPart • Seeds: ${item.connectedSeeds}"
                        }
                    } else {
                        val connLabel = if (item.supportsRange && item.activeConnections > 0) {
                            ctx.getString(R.string.download_connections_badge, item.activeConnections)
                        } else {
                            ctx.getString(R.string.download_single_stream_badge)
                        }
                        if (item.etaSeconds > 0) "ETA: ${formatEta(item.etaSeconds)} • $connLabel"
                        else connLabel
                    }
                }
                DownloadTransferManager.TransferState.CHECKING -> ctx.getString(R.string.download_state_verifying_hint)
                DownloadTransferManager.TransferState.QUEUED -> ctx.getString(R.string.download_state_queued)
                DownloadTransferManager.TransferState.SCHEDULED -> ctx.getString(R.string.download_state_scheduled)
                DownloadTransferManager.TransferState.PAUSED -> ctx.getString(R.string.download_state_paused)
                DownloadTransferManager.TransferState.QUEUED_WIFI -> ctx.getString(R.string.download_state_waiting_wifi)
                DownloadTransferManager.TransferState.QUEUED_CHARGING -> ctx.getString(R.string.download_state_waiting_charging)
                DownloadTransferManager.TransferState.QUEUED_BATTERY -> ctx.getString(R.string.download_state_waiting_battery)
                DownloadTransferManager.TransferState.QUEUED_ROAMING -> ctx.getString(R.string.download_state_waiting_roaming)
                DownloadTransferManager.TransferState.COMPLETED -> ctx.getString(R.string.download_state_completed)
                DownloadTransferManager.TransferState.ERROR -> {
                    if (item.isExpiredLinkError()) ctx.getString(R.string.download_action_refresh_url)
                    else if (item.isValidatorMismatch) ctx.getString(R.string.download_details_validator_mismatch)
                    else ctx.getString(R.string.download_state_error)
                }
            }

            // Priority • Category • Speed Cap badges
            val badgeParts = mutableListOf<String>()
            if (item.priority == DownloadTransferManager.TransferPriority.HIGH) {
                badgeParts.add("▲ ${ctx.getString(R.string.download_priority_high)}")
            } else if (item.priority == DownloadTransferManager.TransferPriority.LOW) {
                badgeParts.add("▼ ${ctx.getString(R.string.download_priority_low)}")
            }
            if (item.category.isNotBlank() && item.category != DownloadCategoryMatcher.DownloadCategory.OTHER.name) {
                badgeParts.add(item.category.lowercase().replaceFirstChar { it.uppercase() })
            }
            if (item.speedLimitBytesPerSec > 0L) {
                badgeParts.add("Cap ${formatSpeed(item.speedLimitBytesPerSec)}")
            }
            if (badgeParts.isEmpty()) {
                txtBadges?.visibility = View.GONE
            } else {
                txtBadges?.visibility = View.VISIBLE
                txtBadges?.text = badgeParts.joinToString(" • ")
            }

            val showPlayIcon = item.state == DownloadTransferManager.TransferState.PAUSED ||
                item.state == DownloadTransferManager.TransferState.SCHEDULED ||
                item.state == DownloadTransferManager.TransferState.ERROR ||
                item.isConstraintQueued()

            btnPauseResume?.visibility = if (item.state == DownloadTransferManager.TransferState.COMPLETED) {
                View.GONE
            } else {
                View.VISIBLE
            }
            btnPauseResume?.setImageResource(if (showPlayIcon) R.drawable.ic_play else R.drawable.ic_pause)
            btnPauseResume?.contentDescription = ctx.getString(
                if (showPlayIcon) R.string.transfer_action_resume else R.string.transfer_action_pause
            )
        }

        private fun formatSize(bytes: Long): String {
            if (bytes < 0L) return "0 B"
            return when {
                bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
                bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }

        private fun formatSpeed(bytesPerSec: Long): String {
            return when {
                bytesPerSec >= 1024L * 1024L -> String.format("%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
                bytesPerSec >= 1024L -> String.format("%.0f KB/s", bytesPerSec / 1024.0)
                else -> "$bytesPerSec B/s"
            }
        }

        private fun formatEta(seconds: Long): String {
            if (seconds <= 0L) return "--"
            val hrs = seconds / 3600
            val mins = (seconds % 3600) / 60
            val secs = seconds % 60
            return when {
                hrs > 0 -> "${hrs}h ${mins}m"
                mins > 0 -> "${mins}m ${secs}s"
                else -> "${secs}s"
            }
        }
    }
}
