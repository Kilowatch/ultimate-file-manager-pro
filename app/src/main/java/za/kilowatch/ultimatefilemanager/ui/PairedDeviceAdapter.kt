package za.kilowatch.ultimatefilemanager.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.PairedDevice

class PairedDeviceAdapter(
    private val isTvLayout: Boolean,
    private val onConnectClick: (PairedDevice, Boolean) -> Unit,
    private val onEditNameClick: (PairedDevice) -> Unit,
    private val onDeleteClick: (PairedDevice) -> Unit
) : ListAdapter<PairedDevice, PairedDeviceAdapter.ViewHolder>(DiffCallback) {

    object DiffCallback : DiffUtil.ItemCallback<PairedDevice>() {
        override fun areItemsTheSame(oldItem: PairedDevice, newItem: PairedDevice): Boolean =
            oldItem.deviceId == newItem.deviceId

        override fun areContentsTheSame(oldItem: PairedDevice, newItem: PairedDevice): Boolean =
            oldItem.name == newItem.name &&
                oldItem.lastIp == newItem.lastIp &&
                oldItem.isConnected == newItem.isConnected &&
                oldItem.isTv == newItem.isTv &&
                oldItem.manuallyDisconnected == newItem.manuallyDisconnected
    }

    fun setDevices(newDevices: List<PairedDevice>) {
        submitList(newDevices.map { it.copy() })
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val layoutId = if (isTvLayout) R.layout.item_paired_device_tv else R.layout.item_paired_device
        val view = LayoutInflater.from(parent.context).inflate(layoutId, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val txtDeviceName: TextView = itemView.findViewById(R.id.txtDeviceName)
        private val txtStatus: TextView = itemView.findViewById(R.id.txtStatus)
        private val btnConnect: Button = itemView.findViewById(R.id.btnConnect)
        private val btnDelete: View = itemView.findViewById(R.id.btnDelete)
        private val btnEditName: View = itemView.findViewById(R.id.btnEditName)
        private val imgIcon: ImageView = itemView.findViewById(R.id.imgDeviceIcon)

        fun bind(device: PairedDevice) {
            val ctx = itemView.context
            txtDeviceName.text = device.name
            val statusLabel = ctx.getString(
                if (device.isConnected) R.string.paired_status_connected else R.string.paired_status_disconnected
            )
            val ipOrId = device.lastIp.ifEmpty { device.deviceId }
            txtStatus.text = if (ipOrId.isNotEmpty()) "$ipOrId · $statusLabel" else statusLabel

            if (device.isTv) {
                imgIcon.setImageResource(R.drawable.ic_tv)
            } else {
                imgIcon.setImageResource(R.drawable.ic_phone)
            }

            val iconColor = if (device.isConnected) {
                za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.statusSuccess(ctx)
            } else {
                za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.statusError(ctx)
            }
            imgIcon.imageTintList = android.content.res.ColorStateList.valueOf(iconColor)

            if (!isTvLayout) {
                txtStatus.setTextColor(ctx.getColor(R.color.mobile_text_secondary))
            }

            if (device.isConnected) {
                btnConnect.setText(R.string.disconnect)
                (btnConnect as? com.google.android.material.button.MaterialButton)?.setIconResource(R.drawable.ic_close)
            } else {
                btnConnect.setText(R.string.connect)
                (btnConnect as? com.google.android.material.button.MaterialButton)?.setIconResource(R.drawable.ic_check_circle)
            }
            btnConnect.isSelected = device.isConnected

            btnConnect.setOnClickListener {
                onConnectClick(device, !device.isConnected)
            }
            btnEditName.setOnClickListener {
                onEditNameClick(device)
            }
            btnDelete.setOnClickListener {
                onDeleteClick(device)
            }

            if (isTvLayout) {
                // Initial state: buttons are not focusable so we can scroll rows
                btnEditName.isFocusable = false
                btnConnect.isFocusable = false
                btnDelete.isFocusable = false

                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == android.view.KeyEvent.ACTION_DOWN && 
                        (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER)) {
                        // Mode: Enter selection - enable and focus buttons
                        btnEditName.isFocusable = true
                        btnConnect.isFocusable = true
                        btnDelete.isFocusable = true
                        btnConnect.requestFocus()
                        true
                    } else {
                        false
                    }
                }

                val backKeyListener = android.view.View.OnKeyListener { _, keyCode, event ->
                    if (event.action == android.view.KeyEvent.ACTION_DOWN && keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                        // Mode: Exit selection - disable buttons and focus row
                        btnEditName.isFocusable = false
                        btnConnect.isFocusable = false
                        btnDelete.isFocusable = false
                        itemView.requestFocus()
                        true
                    } else {
                        false
                    }
                }
                btnEditName.setOnKeyListener(backKeyListener)
                btnConnect.setOnKeyListener(backKeyListener)
                btnDelete.setOnKeyListener(backKeyListener)
            }
        }
    }
}
