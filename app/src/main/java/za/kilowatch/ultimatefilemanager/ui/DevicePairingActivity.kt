package za.kilowatch.ultimatefilemanager.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.util.Log
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.PairedDevice
import za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager
import za.kilowatch.ultimatefilemanager.network.PairingDiscovery
import za.kilowatch.ultimatefilemanager.network.PairingManager
import za.kilowatch.ultimatefilemanager.network.PairingServer
import kotlin.random.Random
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper

class DevicePairingActivity : AppCompatActivity() {

    private lateinit var pairingManager: PairingManager
    private lateinit var adapter: PairedDeviceAdapter
    private var isTvMode = false
    private var tvPairingDialog: android.app.AlertDialog? = null
    private var refreshJob: Job? = null

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshList()
            if (isTvMode && intent != null) {
                val newDevice = intent.getStringExtra("newly_paired_device_name")
                if (newDevice != null && tvPairingDialog?.isShowing == true) {
                    tvPairingDialog?.dismiss()
                    Toast.makeText(this@DevicePairingActivity, getString(R.string.linked_with_newdevice, newDevice), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        isTvMode = isTvDevice()
        
        if (isTvMode) {
            setContentView(R.layout.activity_device_pairing_tv)
        } else {
            enableEdgeToEdge()
            setContentView(R.layout.activity_device_pairing)
            val mainView = findViewById<View>(R.id.main)
            if (mainView != null) {
                ViewCompat.setOnApplyWindowInsetsListener(mainView) { v, insets ->
                    val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
                    insets
                }
            }
            findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        }

        pairingManager = PairingManager.getInstance(this)
        setupRecyclerView()
        
        val btnAdd = findViewById<View>(R.id.btnAddDevice)
        btnAdd?.setOnClickListener {
            if (isTvMode) {
                showTvPairingDialog()
            } else {
                startMobileDiscovery()
            }
        }

        findViewById<View>(R.id.btnLinkTvEmpty)?.setOnClickListener {
            startMobileDiscovery()
        }
        
        if (isTvMode) {
            findViewById<View>(R.id.btnRenameTv)?.setOnClickListener {
                showTvRenameDialog()
            }
        }
        
        Log.d("DevicePairing", "Registering pairing update receiver")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateReceiver, IntentFilter("za.kilowatch.ufm.PAIRING_UPDATED"), RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(updateReceiver, IntentFilter("za.kilowatch.ufm.PAIRING_UPDATED"))
        }
    }

    private fun isTvDevice(): Boolean {
        return za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
    }

    private fun setupRecyclerView() {
        adapter = PairedDeviceAdapter(
            isTvLayout = isTvMode,
            onConnectClick = { device, connect -> handleConnectClick(device, connect) },
            onEditNameClick = { device -> showRenameDialog(device) },
            onDeleteClick = { device -> 
                showDeleteConfirmationDialog(device)
            }
        )
        
        val recycler = findViewById<RecyclerView>(R.id.recyclerPairedDevices)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
    }

    private fun updateVisibility(devices: List<PairedDevice>) {
        if (isTvMode) {
            findViewById<View>(R.id.txtEmptyState)?.visibility = if (devices.isEmpty()) View.VISIBLE else View.GONE
            findViewById<View>(R.id.recyclerPairedDevices)?.visibility = if (devices.isEmpty()) View.GONE else View.VISIBLE
            findViewById<View>(R.id.btnAddDevice)?.visibility = View.VISIBLE
        } else {
            findViewById<View>(R.id.layoutEmptyState)?.visibility = if (devices.isEmpty()) View.VISIBLE else View.GONE
            findViewById<View>(R.id.recyclerPairedDevices)?.visibility = if (devices.isEmpty()) View.GONE else View.VISIBLE
            findViewById<View>(R.id.btnAddDevice)?.visibility = if (devices.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun refreshList() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            val devices = withContext(Dispatchers.IO) {
                pairingManager.getAllPairedDevices()
            }
            adapter.setDevices(devices)
            updateVisibility(devices)

            // Asynchronously verify reachability and rediscover IPs in parallel for all non-manually-disconnected devices.
            // On Android TV, paired phone clients (!device.isTv) do not run a background PairingServer, so never
            // TCP-ping them — instead keep them connected as long as they were not manually disconnected.
            val results = withContext(Dispatchers.IO) {
                coroutineScope {
                    devices.filter { !it.manuallyDisconnected }.map { device ->
                        async {
                            if (isTvMode && !device.isTv) {
                                if (!device.isConnected) {
                                    pairingManager.updateConnectionStatus(device.deviceId, true)
                                    true
                                } else {
                                    false
                                }
                            } else {
                                val (isOnline, updated) = pairingManager.pingOrRediscoverDevice(device, timeoutMs = 2000L)
                                val statusChanged = isOnline != device.isConnected
                                val ipChanged = updated.lastIp != device.lastIp
                                if (statusChanged) {
                                    pairingManager.updateConnectionStatus(device.deviceId, isOnline)
                                }
                                statusChanged || ipChanged
                            }
                        }
                    }.awaitAll()
                }
            }
            if (results.any { it }) {
                val updated = withContext(Dispatchers.IO) { pairingManager.getAllPairedDevices() }
                adapter.setDevices(updated)
                updateVisibility(updated)
            }
        }
    }

    private fun handleConnectClick(device: PairedDevice, connect: Boolean) {
        refreshJob?.cancel()
        lifecycleScope.launch {
            val success = pairingManager.connectToDevice(this@DevicePairingActivity, device.deviceId, connect)
            if (success) {
                refreshList()
            } else {
                Toast.makeText(this@DevicePairingActivity, R.string.connection_failed_make_sure_the, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showRenameDialog(device: PairedDevice) {
        val layoutRes = if (isTvMode) R.layout.dialog_file_rename_tv else R.layout.dialog_rename_device
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val edtName = dialogView.findViewById<EditText>(R.id.edtDeviceName) 
            ?: dialogView.findViewById<EditText>(R.id.editFileName)
        edtName?.setText(device.name)
        edtName?.setSelection(device.name.length)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        val btnSave = dialogView.findViewById<View>(R.id.btnSaveName) 
            ?: dialogView.findViewById<View>(R.id.btnSave)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelName) 
            ?: dialogView.findViewById<View>(R.id.btnCancel)

        btnSave?.setOnClickListener {
            val newName = edtName?.text?.toString()?.trim() ?: ""
            if (newName.isNotBlank()) {
                device.name = newName
                dialog.dismiss()
                lifecycleScope.launch(Dispatchers.IO) {
                    pairingManager.addOrUpdateDevice(device)
                    withContext(Dispatchers.Main) {
                        refreshList()
                    }
                }
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        za.kilowatch.ultimatefilemanager.util.DialogInputHelper.setupDialogInput(dialog, edtName) {
            btnSave?.performClick()
        }
    }

    private fun showDeleteConfirmationDialog(device: PairedDevice) {
        val layoutRes = if (isTvMode) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_unpair_device_confirm
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val txtMsg = dialogView.findViewById<TextView>(R.id.txtConfirmMsg)
            ?: dialogView.findViewById<TextView>(R.id.txtDeleteMessage)
        txtMsg?.text = getString(R.string.are_you_sure_you_want_to_remove_devicename_from_paired_devices, device.name)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        val btnConfirm = dialogView.findViewById<View>(R.id.btnUnpairConfirm)
            ?: dialogView.findViewById<View>(R.id.btnDeleteConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelUnpair)
            ?: dialogView.findViewById<View>(R.id.btnCancel)

        btnConfirm?.setOnClickListener {
            dialog.dismiss()
            performDelete(device)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performDelete(device: PairedDevice) {
        lifecycleScope.launch(Dispatchers.IO) {
            // Tell the remote end we are unpairing
            pairingManager.unpairRemoteDevice(device)
            pairingManager.removeDevice(device.deviceId)
            val hasRemaining = pairingManager.hasPairedDevices()
            withContext(Dispatchers.Main) {
                if (isTvMode && !hasRemaining) {
                    za.kilowatch.ultimatefilemanager.network.TvServerForegroundService.stop(this@DevicePairingActivity)
                }
                refreshList()
            }
        }
    }

    // --- TV FLOW ---
    private fun showTvPairingDialog() {
        val intent = Intent(this, TvPairingActivity::class.java)
        startActivity(intent)
    }

    private fun showTvRenameDialog() {
        val prefs = getSharedPreferences("UFM_Pairing_Prefs", Context.MODE_PRIVATE)
        val currentName = prefs.getString("my_tv_name", android.os.Build.MODEL ?: getString(R.string.android_tv))
        
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_file_rename_tv, null)
        val edtName = dialogView.findViewById<EditText>(R.id.editFileName)
        edtName?.setText(currentName)
        edtName?.setSelection(currentName?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnSave)?.setOnClickListener {
            val newName = edtName?.text?.toString()?.trim() ?: ""
            if (newName.isNotBlank()) {
                prefs.edit().putString("my_tv_name", newName).apply()
                Toast.makeText(this, getString(R.string.tv_renamed_to_newname, newName), Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private var pendingDiscoveryAfterPermission = false

    private val localNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            pendingDiscoveryAfterPermission = false
            startMobileDiscovery()
        } else {
            pendingDiscoveryAfterPermission = false
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
        if (pendingDiscoveryAfterPermission && LocalNetworkPermissionManager.hasPermission(this)) {
            pendingDiscoveryAfterPermission = false
            startMobileDiscovery()
        }
    }

    // --- MOBILE FLOW ---
    private fun startMobileDiscovery() {
        if (!LocalNetworkPermissionManager.hasPermission(this)) {
            pendingDiscoveryAfterPermission = true
            LocalNetworkPermissionManager.checkOrRequest(
                activity = this,
                launcher = localNetworkPermissionLauncher,
                onGranted = {
                    pendingDiscoveryAfterPermission = false
                    startMobileDiscovery()
                },
                onDenied = {
                    Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_LONG).show()
                }
            )
            return
        }

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_device_discovery_progress, null)
        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        progressDialog.show()
        progressDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        
        lifecycleScope.launch {
            val foundDevices = PairingDiscovery.discoverDevices(this@DevicePairingActivity)
            withContext(Dispatchers.Main) {
                progressDialog.dismiss()
                if (foundDevices.isEmpty()) {
                    Toast.makeText(this@DevicePairingActivity, R.string.no_tvs_found_make_sure, Toast.LENGTH_LONG).show()
                } else {
                    showTvSelectionDialog(foundDevices)
                }
            }
        }
    }

    private fun showTvSelectionDialog(devices: List<PairingDiscovery.DiscoveredDevice>) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_select_tv, null)
        val listContainer = dialogView.findViewById<android.widget.LinearLayout>(R.id.layoutDiscoveredList)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelSelect)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        for (device in devices) {
            val itemView = LayoutInflater.from(this).inflate(R.layout.item_discovered_tv, listContainer, false)
            val txtName = itemView.findViewById<TextView>(R.id.txtDiscoveredTvName)
            val txtIp = itemView.findViewById<TextView>(R.id.txtDiscoveredTvIp)

            txtName.text = device.deviceName
            txtIp.text = device.ipAddress

            itemView.setOnClickListener {
                dialog.dismiss()
                showPinEntryDialog(device)
            }
            listContainer.addView(itemView)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun showPinEntryDialog(targetDevice: PairingDiscovery.DiscoveredDevice) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_mobile_pin_entry, null)

        val d1 = dialogView.findViewById<EditText>(R.id.pin_digit_1)
        val d2 = dialogView.findViewById<EditText>(R.id.pin_digit_2)
        val d3 = dialogView.findViewById<EditText>(R.id.pin_digit_3)
        val d4 = dialogView.findViewById<EditText>(R.id.pin_digit_4)
        val digits = listOf(d1, d2, d3, d4)

        // Auto-advance focus on each digit typed
        for (i in digits.indices) {
            digits[i].addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (s?.length == 1 && i < digits.size - 1) {
                        digits[i + 1].requestFocus()
                    }
                }
            })
            // Backspace: move to previous box and clear it
            digits[i].setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DEL &&
                    event.action == KeyEvent.ACTION_DOWN &&
                    digits[i].text.isEmpty() && i > 0
                ) {
                    digits[i - 1].text.clear()
                    digits[i - 1].requestFocus()
                    true
                } else {
                    false
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnLink).setOnClickListener {
            val pin = digits.joinToString("") { it.text.toString() }
            if (pin.length == 4) {
                dialog.dismiss()
                performPairingRequest(targetDevice, pin)
            } else {
                Toast.makeText(this, R.string.please_enter_all_4_digits, Toast.LENGTH_SHORT).show()
            }
        }

        dialogView.findViewById<View>(R.id.btnCancelPin).setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            d1.requestFocus()
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(d1, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performPairingRequest(targetDevice: PairingDiscovery.DiscoveredDevice, pin: String) {
        lifecycleScope.launch {
            val success = pairingManager.sendPairingRequest(targetDevice.ipAddress, targetDevice.httpPort, pin)
            withContext(Dispatchers.Main) {
                if (success) {
                    Toast.makeText(this@DevicePairingActivity, R.string.paired_successfully, Toast.LENGTH_SHORT).show()
                    refreshList()
                } else {
                    Toast.makeText(this@DevicePairingActivity, R.string.pairing_failed_incorrect_pin, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        refreshJob?.cancel()
        tvPairingDialog?.dismiss()
        unregisterReceiver(updateReceiver)
    }
}
