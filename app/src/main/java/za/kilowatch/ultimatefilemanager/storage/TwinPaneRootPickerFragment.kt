package za.kilowatch.ultimatefilemanager.storage

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * In-pane Storage & Network Root Picker displayed inside [TwinWindowActivity]
 * when the user taps the top-left Back/Up arrow at a pane's storage root.
 * Operates strictly on the host pane without affecting the opposite pane or closing Twin Window.
 */
class TwinPaneRootPickerFragment : Fragment() {

    var onLocalSelected: ((mountPath: String, label: String) -> Unit)? = null
    var onNetworkSelected: ((shareId: String) -> Unit)? = null
    var onAppsSelected: (() -> Unit)? = null
    var onCloseTwinWindow: (() -> Unit)? = null

    private var recyclerView: RecyclerView? = null
    private var isTv = false

    sealed class PickerEntry {
        data class Header(val title: String) : PickerEntry()
        data class LocalVolume(val mountPath: String, val label: String, val subtitle: String, val iconRes: Int) : PickerEntry()
        data class NetworkShareEntry(val shareId: String, val name: String, val subtitle: String, val iconRes: Int) : PickerEntry()
        data class AppsEntry(val label: String) : PickerEntry()
    }

    companion object {
        private const val ARG_PANE_INDEX = "arg_pane_index"

        fun newInstance(paneIndex: Int): TwinPaneRootPickerFragment {
            return TwinPaneRootPickerFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_PANE_INDEX, paneIndex)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        isTv = DeviceUtils.isTvDevice(requireContext())
        val layoutRes = if (isTv) {
            R.layout.fragment_twin_pane_root_picker_tv
        } else {
            R.layout.fragment_twin_pane_root_picker
        }
        return inflater.inflate(layoutRes, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val btnClose = view.findViewById<View>(R.id.btnCloseTwin)
        btnClose?.setOnClickListener { onCloseTwinWindow?.invoke() }
        if (isTv && btnClose is ImageButton) {
            val focusText = ColorblindPalette.focusFillText(requireContext())
            val whiteText = ContextCompat.getColor(requireContext(), R.color.tv_text_primary)
            btnClose.setOnFocusChangeListener { _, hasFocus ->
                btnClose.imageTintList = android.content.res.ColorStateList.valueOf(
                    if (hasFocus) focusText else whiteText
                )
            }
        }

        val rv = view.findViewById<RecyclerView>(R.id.recyclerRootSources)
        recyclerView = rv
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = RootPickerAdapter(buildEntries())
        if (isTv) {
            rv.post { rv.requestFocus() }
        }
    }

    override fun onDestroyView() {
        recyclerView?.adapter = null
        recyclerView = null
        super.onDestroyView()
    }

    private fun buildEntries(): List<PickerEntry> {
        val ctx = requireContext()
        val entries = mutableListOf<PickerEntry>()

        // 1. Local & External Volumes
        val localVolumes = StorageBrowserActivity.getConnectedStorages(ctx, localOnly = true)
        if (localVolumes.isNotEmpty()) {
            entries.add(PickerEntry.Header(getString(R.string.twin_root_picker_section_local)))
            for (vol in localVolumes) {
                entries.add(
                    PickerEntry.LocalVolume(
                        mountPath = vol.mountPath,
                        label = vol.label,
                        subtitle = vol.mountPath,
                        iconRes = vol.iconRes
                    )
                )
            }
        }

        // 2. Network Shares (SMB, NFS, FTP, SFTP, WebDAV, etc.)
        val shares = NetworkShareRepository.getInstance(ctx).getAll()
            .filter { !it.isCredentialsStripped }
        if (shares.isNotEmpty()) {
            entries.add(PickerEntry.Header(getString(R.string.twin_root_picker_section_network)))
            for (share in shares) {
                entries.add(
                    PickerEntry.NetworkShareEntry(
                        shareId = share.id,
                        name = share.name,
                        subtitle = "${share.type.name} • ${share.host}",
                        iconRes = R.drawable.ic_network
                    )
                )
            }
        }

        // 3. Installed Apps
        entries.add(PickerEntry.AppsEntry(getString(R.string.twin_root_picker_apps)))
        return entries
    }

    private inner class RootPickerAdapter(
        private val items: List<PickerEntry>
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val TYPE_HEADER = 0
        private val TYPE_ITEM = 1

        override fun getItemViewType(position: Int): Int {
            return if (items[position] is PickerEntry.Header) TYPE_HEADER else TYPE_ITEM
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            return if (viewType == TYPE_HEADER) {
                val tv = TextView(ctx).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    val padH = (12 * resources.displayMetrics.density).toInt()
                    val padV = (8 * resources.displayMetrics.density).toInt()
                    setPadding(padH, padV, padH, padV / 2)
                    textSize = if (isTv) 13f else 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(
                        if (isTv) ContextCompat.getColor(ctx, R.color.tv_text_secondary)
                        else ColorblindPalette.focusAccent(ctx)
                    )
                }
                object : RecyclerView.ViewHolder(tv) {}
            } else {
                val dp = resources.displayMetrics.density
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = (6 * dp).toInt()
                    }
                    val padH = (12 * dp).toInt()
                    val padV = (10 * dp).toInt()
                    setPadding(padH, padV, padH, padV)
                    isFocusable = true
                    isClickable = true
                    if (isTv) {
                        setBackgroundResource(R.drawable.selector_tv_button_yellow)
                    } else {
                        setBackgroundResource(R.drawable.bg_glass_card)
                    }
                }
                val icon = ImageView(ctx).apply {
                    id = android.R.id.icon
                    val size = (24 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        marginEnd = (12 * dp).toInt()
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val textCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val title = TextView(ctx).apply {
                    id = android.R.id.text1
                    textSize = if (isTv) 16f else 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val subtitle = TextView(ctx).apply {
                    id = android.R.id.text2
                    textSize = if (isTv) 12f else 11f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                textCol.addView(title)
                textCol.addView(subtitle)
                row.addView(icon)
                row.addView(textCol)
                object : RecyclerView.ViewHolder(row) {}
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = items[position]
            if (item is PickerEntry.Header) {
                (holder.itemView as TextView).text = item.title
                return
            }

            val row = holder.itemView
            val ctx = row.context
            val icon = row.findViewById<ImageView>(android.R.id.icon)
            val title = row.findViewById<TextView>(android.R.id.text1)
            val subtitle = row.findViewById<TextView>(android.R.id.text2)

            when (item) {
                is PickerEntry.LocalVolume -> {
                    icon.setImageResource(item.iconRes)
                    title.text = item.label
                    subtitle.text = item.subtitle
                    subtitle.visibility = View.VISIBLE
                    row.setOnClickListener { onLocalSelected?.invoke(item.mountPath, item.label) }
                }
                is PickerEntry.NetworkShareEntry -> {
                    icon.setImageResource(item.iconRes)
                    title.text = item.name
                    subtitle.text = item.subtitle
                    subtitle.visibility = View.VISIBLE
                    row.setOnClickListener { onNetworkSelected?.invoke(item.shareId) }
                }
                is PickerEntry.AppsEntry -> {
                    icon.setImageResource(R.drawable.ic_apps)
                    title.text = item.label
                    subtitle.visibility = View.GONE
                    row.setOnClickListener { onAppsSelected?.invoke() }
                }
                is PickerEntry.Header -> Unit
            }

            if (isTv) {
                val focusText = ColorblindPalette.focusFillText(ctx)
                val primaryWhite = ContextCompat.getColor(ctx, R.color.tv_text_primary)
                val secondaryWhite = ContextCompat.getColor(ctx, R.color.tv_text_secondary)

                fun applyTvColors(focused: Boolean) {
                    title.setTextColor(if (focused) focusText else primaryWhite)
                    subtitle.setTextColor(if (focused) focusText else secondaryWhite)
                    icon.imageTintList = android.content.res.ColorStateList.valueOf(
                        if (focused) focusText else primaryWhite
                    )
                }

                applyTvColors(row.isFocused)
                row.setOnFocusChangeListener { _, hasFocus -> applyTvColors(hasFocus) }
            } else {
                val primaryColor = ContextCompat.getColor(ctx, R.color.mobile_text_primary)
                val secondaryColor = ContextCompat.getColor(ctx, R.color.mobile_text_secondary)
                title.setTextColor(primaryColor)
                subtitle.setTextColor(secondaryColor)
                icon.imageTintList = android.content.res.ColorStateList.valueOf(primaryColor)
            }
        }
    }
}
