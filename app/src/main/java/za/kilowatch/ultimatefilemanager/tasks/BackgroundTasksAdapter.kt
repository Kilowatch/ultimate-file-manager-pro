package za.kilowatch.ultimatefilemanager.tasks

import android.content.Context
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.LinearProgressIndicator
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette

class BackgroundTasksAdapter(
    private val isTv: Boolean,
    private val onPause: (BackgroundTaskState) -> Unit,
    private val onResume: (BackgroundTaskState) -> Unit,
    private val onCancel: (BackgroundTaskState) -> Unit,
    private val onResolveConflict: (BackgroundTaskState) -> Unit,
    private val onRetry: (BackgroundTaskState) -> Unit,
    private val onDismiss: (BackgroundTaskState) -> Unit
) : ListAdapter<BackgroundTaskListItem, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is BackgroundTaskListItem.Header -> VIEW_TYPE_HEADER
        is BackgroundTaskListItem.Task -> VIEW_TYPE_TASK
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> {
                val view = inflater.inflate(R.layout.item_background_task_header, parent, false)
                HeaderViewHolder(view)
            }
            else -> {
                val layoutRes = if (isTv) R.layout.item_background_task_tv else R.layout.item_background_task
                val view = inflater.inflate(layoutRes, parent, false)
                TaskViewHolder(view)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is BackgroundTaskListItem.Header -> (holder as HeaderViewHolder).bind(item)
            is BackgroundTaskListItem.Task -> (holder as TaskViewHolder).bindFull(item.state)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_PROGRESS) && holder is TaskViewHolder) {
            val item = getItem(position)
            if (item is BackgroundTaskListItem.Task) {
                holder.bindProgressOnly(item.state)
                return
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    fun findPositionForTask(taskId: String): Int {
        for (i in 0 until itemCount) {
            val item = getItem(i)
            if (item is BackgroundTaskListItem.Task && item.state.id == taskId) {
                return i
            }
        }
        return RecyclerView.NO_POSITION
    }

    inner class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvHeader: TextView = itemView.findViewById(R.id.tvGroupHeader)

        fun bind(header: BackgroundTaskListItem.Header) {
            val ctx = itemView.context
            val title = when (header.group) {
                TaskGroup.ATTENTION -> ctx.getString(R.string.background_tasks_group_attention)
                TaskGroup.ACTIVE -> ctx.getString(R.string.background_tasks_group_active)
                TaskGroup.PAUSED -> ctx.getString(R.string.background_tasks_group_paused)
                TaskGroup.HISTORY -> ctx.getString(R.string.background_tasks_group_history)
            }
            tvHeader.text = "$title (${header.count})"
            ViewCompat.setAccessibilityHeading(tvHeader, true)
        }
    }

    inner class TaskViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivTaskIcon)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvTaskTitle)
        private val tvTypeAndDest: TextView = itemView.findViewById(R.id.tvTaskTypeAndDest)
        private val tvStatusBadge: TextView = itemView.findViewById(R.id.tvStatusBadge)
        private val progressBar: LinearProgressIndicator = itemView.findViewById(R.id.progressBar)
        private val tvProgressMeta: TextView = itemView.findViewById(R.id.tvProgressMeta)
        private val tvSpeedEta: TextView = itemView.findViewById(R.id.tvSpeedEta)
        private val tvError: TextView = itemView.findViewById(R.id.tvErrorMessage)
        private val btnPrimary: Button = itemView.findViewById(R.id.btnPrimaryAction)
        private val btnSecondary: Button = itemView.findViewById(R.id.btnSecondaryAction)

        fun bindFull(state: BackgroundTaskState) {
            val ctx = itemView.context
            val safe = redactLocalized(ctx, state)

            ivIcon.setImageResource(iconForType(safe.type))
            tvTitle.text = safe.title

            val typeLabel = typeLabel(ctx, safe.type)
            val dest = safe.destinationLabel.ifBlank { safe.subtitle }
            tvTypeAndDest.text = if (dest.isNotBlank()) "$typeLabel • $dest" else typeLabel

            tvStatusBadge.text = statusLabel(ctx, safe.status)
            tvStatusBadge.setTextColor(statusColor(ctx, safe.status))
            applyStatusBadgeIcon(ctx, safe.status)

            bindProgressOnly(safe, alreadyRedacted = true)

            if (!safe.errorMessage.isNullOrBlank() &&
                (safe.status == BackgroundTaskStatus.FAILED || safe.status == BackgroundTaskStatus.CANCELLED)
            ) {
                tvError.visibility = View.VISIBLE
                tvError.text = safe.errorMessage
            } else {
                tvError.visibility = View.GONE
            }

            bindActions(ctx, safe)
        }

        fun bindProgressOnly(state: BackgroundTaskState, alreadyRedacted: Boolean = false) {
            val ctx = itemView.context
            val safe = if (alreadyRedacted) state else redactLocalized(ctx, state)

            if (safe.status == BackgroundTaskStatus.RUNNING && safe.indeterminate) {
                if (!progressBar.isIndeterminate) progressBar.isIndeterminate = true
            } else {
                if (progressBar.isIndeterminate) progressBar.isIndeterminate = false
                progressBar.setProgressCompat(safe.progressPercent, false)
            }

            val metaParts = buildList {
                if (safe.currentItemName.isNotBlank() && !safe.isVaultSensitive) {
                    add(safe.currentItemName)
                }
                if (safe.totalBytes > 0L) {
                    val done = Formatter.formatShortFileSize(ctx, safe.bytesProcessed)
                    val total = Formatter.formatShortFileSize(ctx, safe.totalBytes)
                    add("$done / $total (${safe.progressPercent}%)")
                } else if (safe.totalItems > 0) {
                    add(ctx.getString(R.string.background_tasks_items_progress, safe.itemsProcessed, safe.totalItems))
                } else if (!safe.indeterminate) {
                    add("${safe.progressPercent}%")
                }
            }
            val metaText = metaParts.joinToString(" • ")
            tvProgressMeta.text = metaText
            tvProgressMeta.visibility = if (metaText.isEmpty()) View.GONE else View.VISIBLE

            val speedEtaParts = buildList {
                if (safe.status == BackgroundTaskStatus.RUNNING && safe.speedBytesPerSec > 0L) {
                    add("${Formatter.formatShortFileSize(ctx, safe.speedBytesPerSec)}/s")
                }
                if (safe.status == BackgroundTaskStatus.RUNNING && safe.etaMs > 0L) {
                    add(ctx.getString(R.string.background_tasks_eta, formatDuration(safe.etaMs)))
                }
            }
            tvSpeedEta.text = speedEtaParts.joinToString(" • ")
            tvSpeedEta.visibility = if (speedEtaParts.isEmpty()) View.GONE else View.VISIBLE
        }

        private fun applyStatusBadgeIcon(ctx: Context, status: BackgroundTaskStatus) {
            val iconRes = when (status) {
                BackgroundTaskStatus.COMPLETED ->
                    ColorblindPalette.statusIconOr(ctx, ColorblindPalette.StatusKind.SUCCESS, R.drawable.ic_check_circle)
                BackgroundTaskStatus.FAILED ->
                    ColorblindPalette.statusIconOr(ctx, ColorblindPalette.StatusKind.ERROR, R.drawable.ic_warning_badge)
                BackgroundTaskStatus.WAITING_CONFLICT ->
                    ColorblindPalette.statusIconOr(ctx, ColorblindPalette.StatusKind.WARNING, R.drawable.ic_warning_badge)
                else -> 0
            }
            tvStatusBadge.setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
        }

        private fun styleSecondaryTvButton(ctx: Context, destructive: Boolean) {
            if (!isTv) return
            if (destructive) {
                btnSecondary.setBackgroundResource(R.drawable.selector_tv_button_danger)
                btnSecondary.setTextColor(ctx.getColor(android.R.color.white))
            } else {
                btnSecondary.setBackgroundResource(R.drawable.selector_tv_button_yellow)
                btnSecondary.setTextColor(ctx.getColorStateList(R.color.tv_button_text_selector))
            }
        }

        private fun bindActions(ctx: Context, state: BackgroundTaskState) {
            val safeTitle = state.title
            when (state.status) {
                BackgroundTaskStatus.RUNNING -> {
                    if (state.supportsPause) {
                        val label = ctx.getString(R.string.background_tasks_action_pause)
                        btnPrimary.visibility = View.VISIBLE
                        btnPrimary.text = label
                        btnPrimary.contentDescription = "$label: $safeTitle"
                        btnPrimary.isEnabled = true
                        btnPrimary.isFocusable = true
                        btnPrimary.setOnClickListener { onPause(state) }
                    } else {
                        btnPrimary.visibility = View.GONE
                        btnPrimary.setOnClickListener(null)
                    }
                    val cancelLabel = ctx.getString(R.string.background_tasks_action_cancel)
                    styleSecondaryTvButton(ctx, destructive = true)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = cancelLabel
                    btnSecondary.contentDescription = "$cancelLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onCancel(state) }
                }

                BackgroundTaskStatus.PAUSING -> {
                    val hadFocus = btnPrimary.hasFocus()
                    val label = ctx.getString(R.string.background_tasks_status_pausing)
                    btnPrimary.visibility = View.VISIBLE
                    btnPrimary.text = label
                    btnPrimary.contentDescription = "$label: $safeTitle"
                    btnPrimary.isEnabled = false
                    btnPrimary.isFocusable = false
                    btnPrimary.setOnClickListener(null)

                    val cancelLabel = ctx.getString(R.string.background_tasks_action_cancel)
                    styleSecondaryTvButton(ctx, destructive = true)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = cancelLabel
                    btnSecondary.contentDescription = "$cancelLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onCancel(state) }
                    if (hadFocus && isTv) btnSecondary.requestFocus()
                }

                BackgroundTaskStatus.PAUSED -> {
                    if (state.supportsResume) {
                        val label = ctx.getString(R.string.background_tasks_action_resume)
                        btnPrimary.visibility = View.VISIBLE
                        btnPrimary.text = label
                        btnPrimary.contentDescription = "$label: $safeTitle"
                        btnPrimary.isEnabled = true
                        btnPrimary.isFocusable = true
                        btnPrimary.setOnClickListener { onResume(state) }
                    } else {
                        btnPrimary.visibility = View.GONE
                        btnPrimary.setOnClickListener(null)
                    }
                    val cancelLabel = ctx.getString(R.string.background_tasks_action_cancel)
                    styleSecondaryTvButton(ctx, destructive = true)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = cancelLabel
                    btnSecondary.contentDescription = "$cancelLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onCancel(state) }
                }

                BackgroundTaskStatus.WAITING_CONFLICT -> {
                    val label = ctx.getString(R.string.background_tasks_action_resolve)
                    btnPrimary.visibility = View.VISIBLE
                    btnPrimary.text = label
                    btnPrimary.contentDescription = "$label: $safeTitle"
                    btnPrimary.isEnabled = true
                    btnPrimary.isFocusable = true
                    btnPrimary.setOnClickListener { onResolveConflict(state) }

                    val cancelLabel = ctx.getString(R.string.background_tasks_action_cancel)
                    styleSecondaryTvButton(ctx, destructive = true)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = cancelLabel
                    btnSecondary.contentDescription = "$cancelLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onCancel(state) }
                }

                BackgroundTaskStatus.FAILED -> {
                    val hadFocus = btnPrimary.hasFocus()
                    if (state.supportsRetry) {
                        val label = ctx.getString(R.string.background_tasks_action_retry)
                        btnPrimary.visibility = View.VISIBLE
                        btnPrimary.text = label
                        btnPrimary.contentDescription = "$label: $safeTitle"
                        btnPrimary.isEnabled = true
                        btnPrimary.isFocusable = true
                        btnPrimary.setOnClickListener { onRetry(state) }
                    } else {
                        btnPrimary.visibility = View.GONE
                        btnPrimary.setOnClickListener(null)
                    }
                    val dismissLabel = ctx.getString(R.string.background_tasks_action_dismiss)
                    styleSecondaryTvButton(ctx, destructive = false)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = dismissLabel
                    btnSecondary.contentDescription = "$dismissLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onDismiss(state) }
                    if (hadFocus && !state.supportsRetry && isTv) btnSecondary.requestFocus()
                }

                BackgroundTaskStatus.COMPLETED,
                BackgroundTaskStatus.CANCELLED -> {
                    val hadFocus = btnPrimary.hasFocus()
                    btnPrimary.visibility = View.GONE
                    btnPrimary.setOnClickListener(null)
                    val dismissLabel = ctx.getString(R.string.background_tasks_action_dismiss)
                    styleSecondaryTvButton(ctx, destructive = false)
                    btnSecondary.visibility = View.VISIBLE
                    btnSecondary.text = dismissLabel
                    btnSecondary.contentDescription = "$dismissLabel: $safeTitle"
                    btnSecondary.isEnabled = true
                    btnSecondary.setOnClickListener { onDismiss(state) }
                    if (hadFocus && isTv) btnSecondary.requestFocus()
                }
            }
        }
    }

    private fun redactLocalized(ctx: Context, state: BackgroundTaskState): BackgroundTaskState {
        return BackgroundTaskRedactor.redactIfNeeded(
            state = state,
            vaultUnlocked = BackgroundTaskRegistry.isVaultUnlocked(),
            forNotification = false,
            redactedTitle = ctx.getString(R.string.background_tasks_vault_redacted_title),
            redactedSubtitle = ctx.getString(R.string.background_tasks_vault_redacted_subtitle)
        )
    }

    private fun iconForType(type: BackgroundTaskType): Int = when (type) {
        BackgroundTaskType.COPY -> R.drawable.ic_copy
        BackgroundTaskType.MOVE -> R.drawable.ic_move
        BackgroundTaskType.DELETE -> R.drawable.ic_delete
        BackgroundTaskType.EXTRACT -> R.drawable.ic_extract
        BackgroundTaskType.COMPRESS -> R.drawable.ic_compress
        BackgroundTaskType.NETWORK_UPLOAD,
        BackgroundTaskType.NETWORK_DOWNLOAD,
        BackgroundTaskType.NETWORK_COPY,
        BackgroundTaskType.NETWORK_MOVE -> R.drawable.ic_cloud
        BackgroundTaskType.DOWNLOAD -> R.drawable.ic_download
        BackgroundTaskType.VAULT_ENCRYPT,
        BackgroundTaskType.VAULT_DECRYPT -> R.drawable.ic_security_lock
    }

    private fun typeLabel(ctx: Context, type: BackgroundTaskType): String = when (type) {
        BackgroundTaskType.COPY -> ctx.getString(R.string.background_tasks_type_copy)
        BackgroundTaskType.MOVE -> ctx.getString(R.string.background_tasks_type_move)
        BackgroundTaskType.DELETE -> ctx.getString(R.string.background_tasks_type_delete)
        BackgroundTaskType.EXTRACT -> ctx.getString(R.string.background_tasks_type_extract)
        BackgroundTaskType.COMPRESS -> ctx.getString(R.string.background_tasks_type_compress)
        BackgroundTaskType.NETWORK_UPLOAD -> ctx.getString(R.string.background_tasks_type_upload)
        BackgroundTaskType.NETWORK_DOWNLOAD -> ctx.getString(R.string.background_tasks_type_download_net)
        BackgroundTaskType.NETWORK_COPY -> ctx.getString(R.string.background_tasks_type_net_copy)
        BackgroundTaskType.NETWORK_MOVE -> ctx.getString(R.string.background_tasks_type_net_move)
        BackgroundTaskType.DOWNLOAD -> ctx.getString(R.string.background_tasks_type_download)
        BackgroundTaskType.VAULT_ENCRYPT -> ctx.getString(R.string.background_tasks_type_vault_encrypt)
        BackgroundTaskType.VAULT_DECRYPT -> ctx.getString(R.string.background_tasks_type_vault_decrypt)
    }

    private fun statusLabel(ctx: Context, status: BackgroundTaskStatus): String = when (status) {
        BackgroundTaskStatus.RUNNING -> ctx.getString(R.string.background_tasks_status_running)
        BackgroundTaskStatus.PAUSING -> ctx.getString(R.string.background_tasks_status_pausing)
        BackgroundTaskStatus.PAUSED -> ctx.getString(R.string.background_tasks_status_paused)
        BackgroundTaskStatus.WAITING_CONFLICT -> ctx.getString(R.string.background_tasks_status_conflict)
        BackgroundTaskStatus.COMPLETED -> ctx.getString(R.string.background_tasks_status_completed)
        BackgroundTaskStatus.FAILED -> ctx.getString(R.string.background_tasks_status_failed)
        BackgroundTaskStatus.CANCELLED -> ctx.getString(R.string.background_tasks_status_cancelled)
    }

    private fun statusColor(ctx: Context, status: BackgroundTaskStatus): Int = when (status) {
        BackgroundTaskStatus.COMPLETED -> ColorblindPalette.statusSuccess(ctx)
        BackgroundTaskStatus.FAILED -> ColorblindPalette.statusError(ctx)
        BackgroundTaskStatus.WAITING_CONFLICT,
        BackgroundTaskStatus.PAUSING,
        BackgroundTaskStatus.PAUSED -> ColorblindPalette.statusWarning(ctx)
        BackgroundTaskStatus.RUNNING,
        BackgroundTaskStatus.CANCELLED -> if (isTv) {
            ctx.getColor(R.color.tv_text_primary)
        } else {
            ctx.getColor(R.color.mobile_card_text_primary)
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(1L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_TASK = 1
        private const val PAYLOAD_PROGRESS = "progress"

        private val DIFF = object : DiffUtil.ItemCallback<BackgroundTaskListItem>() {
            override fun areItemsTheSame(
                oldItem: BackgroundTaskListItem,
                newItem: BackgroundTaskListItem
            ): Boolean = when {
                oldItem is BackgroundTaskListItem.Header && newItem is BackgroundTaskListItem.Header ->
                    oldItem.group == newItem.group
                oldItem is BackgroundTaskListItem.Task && newItem is BackgroundTaskListItem.Task ->
                    oldItem.state.id == newItem.state.id
                else -> false
            }

            override fun areContentsTheSame(
                oldItem: BackgroundTaskListItem,
                newItem: BackgroundTaskListItem
            ): Boolean = oldItem == newItem

            override fun getChangePayload(
                oldItem: BackgroundTaskListItem,
                newItem: BackgroundTaskListItem
            ): Any? {
                if (oldItem is BackgroundTaskListItem.Task && newItem is BackgroundTaskListItem.Task) {
                    val o = oldItem.state
                    val n = newItem.state
                    if (o.type == n.type &&
                        o.isVaultSensitive == n.isVaultSensitive &&
                        o.status == n.status &&
                        o.title == n.title &&
                        o.subtitle == n.subtitle &&
                        o.destinationLabel == n.destinationLabel &&
                        o.errorMessage == n.errorMessage &&
                        o.supportsPause == n.supportsPause &&
                        o.supportsResume == n.supportsResume &&
                        o.supportsRetry == n.supportsRetry &&
                        o.conflictInfo == n.conflictInfo
                    ) {
                        return PAYLOAD_PROGRESS
                    }
                }
                return null
            }
        }
    }
}
