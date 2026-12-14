package za.kilowatch.ultimatefilemanager.ui

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.widget.*
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.AdbDevice
import za.kilowatch.ultimatefilemanager.network.AdbDeviceDiscovery
import za.kilowatch.ultimatefilemanager.network.AdbManager
import za.kilowatch.ultimatefilemanager.settings.AdbPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager

class AdbPairingActivity : AppCompatActivity() {

    private var pendingLocalNetAction: (() -> Unit)? = null

    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        val action = pendingLocalNetAction
        pendingLocalNetAction = null
        if (isGranted) {
            action?.invoke()
        } else {
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureLocalNetworkPermission(onGranted: () -> Unit) {
        pendingLocalNetAction = onGranted
        LocalNetworkPermissionManager.checkOrRequest(
            activity = this,
            launcher = localNetworkPermissionLauncher,
            onGranted = {
                pendingLocalNetAction = null
                onGranted()
            },
            onDenied = {
                pendingLocalNetAction = null
                Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private lateinit var adbManager: AdbManager
    private var currentConnectionJob: kotlinx.coroutines.Job? = null
    private var pins: List<EditText> = emptyList()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_adb_pairing)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                maxOf(systemBars.bottom, ime.bottom)
            )
            insets
        }

        adbManager = AdbManager.getInstance(this)

        val editHost = findViewById<EditText>(R.id.editAdbHost)
        val editPort = findViewById<EditText>(R.id.editAdbPort)
        val spinnerDevices = findViewById<Spinner>(R.id.spinnerDevices)
        val btnScan = findViewById<Button>(R.id.btnScanDevices)
        val btnConnectNoPIN = findViewById<Button>(R.id.btnConnectNoPIN)
        val btnConnectWithPin = findViewById<Button>(R.id.btnConnectWithPin)
        val scanProgressContainer = findViewById<View>(R.id.scanProgressContainer)
        val scanProgressText = findViewById<TextView>(R.id.scanProgressText)
        val devicesDetectedText = findViewById<TextView>(R.id.devicesDetectedText)
        val txtAdbStatus = findViewById<TextView>(R.id.txtAdbStatus)
        val txtHeaderStatus = findViewById<TextView>(R.id.txtHeaderStatus)
        val btnBack = findViewById<ImageView>(R.id.btnBack)

        val savedHost = AdbPreferenceManager.getLastTargetHost(this)
        val savedPort = AdbPreferenceManager.getLastTargetPort(this)
        editHost?.setText(savedHost)
        editPort?.setText(savedPort.toString())

        pins = listOf(
            findViewById<EditText>(R.id.pin_1), findViewById(R.id.pin_2), findViewById(R.id.pin_3),
            findViewById(R.id.pin_4), findViewById(R.id.pin_5), findViewById(R.id.pin_6)
        )

        val discovery = AdbDeviceDiscovery(this)
        val discoveredDevices = mutableListOf<AdbDevice>()
        var selectedHost = savedHost
        var selectedPort = savedPort

        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val itemRes = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val deviceAdapter = ArrayAdapter(this, itemRes, mutableListOf(getString(R.string.no_devices_found)))
        deviceAdapter.setDropDownViewResource(itemRes)
        spinnerDevices.adapter = deviceAdapter

        spinnerDevices.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (discoveredDevices.isNotEmpty() && position < discoveredDevices.size) {
                    val device = discoveredDevices[position]
                    selectedHost = device.host
                    selectedPort = device.port
                    editHost.setText(device.host)
                    editPort.setText(device.port.toString())
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        btnScan.setOnClickListener {
            ensureLocalNetworkPermission {
                btnScan.isEnabled = false
                scanProgressContainer.visibility = View.VISIBLE
                scanProgressText.setText(R.string.scanning_0254_ips_scanned)
                devicesDetectedText.setText(R.string.devices_detected_0)

                lifecycleScope.launch {
                    try {
                        discoveredDevices.clear()
                        val devices = discovery.scanNetwork(5000) { scanned, total, devicesFound ->
                            lifecycleScope.launch(Dispatchers.Main) {
                                scanProgressText.text = getString(R.string.scanning_scannedtotal_ips_scanned, scanned, total)
                                val deviceWord = if (devicesFound == 1) "device" else "devices"
                                devicesDetectedText.text = getString(R.string.devices_detected_devicesfound_deviceword, devicesFound, deviceWord)
                            }
                        }

                        withContext(Dispatchers.Main) {
                            if (devices.isNotEmpty()) {
                                discoveredDevices.addAll(devices)
                                val displayNames = devices.map { "${it.host}:${it.port}" }
                                deviceAdapter.clear()
                                deviceAdapter.addAll(displayNames)
                                deviceAdapter.notifyDataSetChanged()
                                
                                // Auto-select first device
                                if (spinnerDevices.selectedItemPosition != 0) {
                                    spinnerDevices.setSelection(0)
                                } else {
                                    spinnerDevices.onItemSelectedListener?.onItemSelected(spinnerDevices, null, 0, 0)
                                }
                            } else {
                                deviceAdapter.clear()
                                deviceAdapter.add(getString(R.string.no_devices_found))
                                deviceAdapter.notifyDataSetChanged()
                                Toast.makeText(this@AdbPairingActivity, R.string.no_adb_devices_found, Toast.LENGTH_SHORT).show()
                            }

                            btnScan.visibility = View.GONE
                            scanProgressContainer.visibility = View.GONE
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@AdbPairingActivity, R.string.scan_failed_emessage, Toast.LENGTH_SHORT).show()
                            btnScan.isEnabled = true
                            btnScan.text = resources.getString(R.string.adb_scan_devices)
                            scanProgressContainer.visibility = View.GONE
                        }
                    }
                }
            }
        }

        btnConnectNoPIN.setOnClickListener {
            val host = editHost.text.toString().trim().ifEmpty { selectedHost.ifEmpty { AdbPreferenceManager.DEFAULT_HOST } }
            val port = editPort.text.toString().toIntOrNull() ?: AdbPreferenceManager.DEFAULT_PORT
            if (!AdbPreferenceManager.isValidHost(host) || !AdbPreferenceManager.isValidPort(port)) {
                Toast.makeText(this, R.string.invalid_ip_or_port, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!LocalNetworkPermissionManager.isLoopbackAddress(host) && !LocalNetworkPermissionManager.hasPermission(this)) {
                ensureLocalNetworkPermission {
                    attemptConnection(host, port, "", txtAdbStatus, txtHeaderStatus, btnConnectNoPIN, btnConnectWithPin)
                }
                return@setOnClickListener
            }
            attemptConnection(host, port, "", txtAdbStatus, txtHeaderStatus, btnConnectNoPIN, btnConnectWithPin)
        }

        btnConnectWithPin.setOnClickListener {
            val host = editHost.text.toString().trim().ifEmpty { selectedHost.ifEmpty { AdbPreferenceManager.DEFAULT_HOST } }
            val port = editPort.text.toString().toIntOrNull() ?: AdbPreferenceManager.DEFAULT_PORT
            if (!AdbPreferenceManager.isValidHost(host) || !AdbPreferenceManager.isValidPort(port)) {
                Toast.makeText(this, R.string.invalid_ip_or_port, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pin = pins.joinToString("") { it.text.toString() }
            if (pin.length != 6) {
                Toast.makeText(this, R.string.please_enter_a_6digit_pin, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!LocalNetworkPermissionManager.isLoopbackAddress(host) && !LocalNetworkPermissionManager.hasPermission(this)) {
                ensureLocalNetworkPermission {
                    attemptConnection(host, port, pin, txtAdbStatus, txtHeaderStatus, btnConnectNoPIN, btnConnectWithPin)
                }
                return@setOnClickListener
            }
            attemptConnection(host, port, pin, txtAdbStatus, txtHeaderStatus, btnConnectNoPIN, btnConnectWithPin)
        }

        // PIN auto-focus
        for (i in pins.indices) {
            pins[i].addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (s?.length == 1 && i < pins.size - 1) {
                        pins[i + 1].requestFocus()
                    }
                }
            })
            pins[i].setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && pins[i].text.isEmpty() && i > 0) {
                    pins[i - 1].requestFocus()
                    pins[i - 1].text.clear()
                    true
                } else false
            }
        }

        btnBack.setOnClickListener { disconnectAndFinish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        disconnectAndFinish()
    }

    private fun disconnectAndFinish() {
        currentConnectionJob?.cancel()
        finish()
    }

    private fun attemptConnection(host: String, port: Int, pin: String, statusText: TextView, headerStatusText: TextView, btnNoPIN: Button, btnWithPin: Button) {
        currentConnectionJob?.cancel()
        btnWithPin.isEnabled = false
        statusText.visibility = View.GONE

        // Toggle Connect button into Cancel mode
        val originalText = btnNoPIN.text
        val originalBgTint = btnNoPIN.backgroundTintList
        val originalTextColors = btnNoPIN.textColors
        btnNoPIN.text = getString(R.string.cancel)
        btnNoPIN.backgroundTintList = android.content.res.ColorStateList.valueOf(ColorblindPalette.statusError(this))
        btnNoPIN.setTextColor(android.graphics.Color.WHITE)
        btnNoPIN.isEnabled = true
        btnNoPIN.setOnClickListener {
            // User pressed Cancel — cancel the connection job
            currentConnectionJob?.cancel()
        }

        // Show awaiting approval message with flicker
        statusText.apply {
            text = getString(R.string.adb_status_awaiting)
            setTextColor(android.graphics.Color.parseColor("#00E676")) // Bright Green
            visibility = View.VISIBLE
            startFlickerAnimation(this)
        }
        headerStatusText.text = getString(R.string.adb_terminal_status_connecting)

        var connectionSuccess = false

        currentConnectionJob = lifecycleScope.launch {
            try {
                var effectiveHost = host
                var effectivePort = port
                val success = withContext(Dispatchers.IO) {
                    try {
                        // If PIN is provided, pair first on the ephemeral pairing port
                        if (pin.isNotEmpty()) {
                            if (!adbManager.pair(host, port, pin)) {
                                return@withContext false
                            }
                            delay(500)
                            // Android 11+ Wireless Debugging uses a separate ephemeral connect port
                            val localIps = za.kilowatch.ultimatefilemanager.network.LocalAdbIpFilter.collectLocalInterfaceAddresses()
                            if (za.kilowatch.ultimatefilemanager.network.LocalAdbIpFilter.isLocalDeviceAddress(host, localIps)) {
                                za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.markPaired(applicationContext)
                                val discovered = za.kilowatch.ultimatefilemanager.network.LocalAdbDiscovery
                                    .discoverConnectEndpoint(applicationContext, timeoutMs = 4000L)
                                if (discovered != null) {
                                    effectiveHost = discovered.host
                                    effectivePort = discovered.port
                                }
                            }
                        }

                        adbManager.connect(effectiveHost, effectivePort)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Log.e("AdbPairingActivity", "Connection failed: ${e.message}", e)
                        false
                    }
                }

                if (success) {
                    connectionSuccess = true
                    AdbPreferenceManager.saveTarget(this@AdbPairingActivity, effectiveHost, effectivePort)
                    statusText.apply {
                        clearAnimation()
                        text = getString(R.string.adb_status_approved)
                        setTextColor(getColor(R.color.ufm_primary))
                    }
                    headerStatusText.text = getString(R.string.adb_terminal_status_connected)
                    delay(800)
                    setResult(RESULT_OK, android.content.Intent().apply { putExtra("connection_established", true) })
                    finish()
                }
            } catch (e: Exception) {
                Log.e("AdbPairingActivity", "Unexpected error: ${e.message}", e)
            } finally {
                if (!connectionSuccess) {
                    // SEC: Clear transient PIN boxes on failure so sensitive PIN is not left in memory/UI
                    pins.forEach { it.text?.clear() }
                    statusText.clearAnimation()
                    statusText.text = getString(R.string.adb_status_denied)
                    statusText.setTextColor(ColorblindPalette.statusError(this@AdbPairingActivity))
                    statusText.visibility = View.VISIBLE
                    headerStatusText.text = getString(R.string.adb_pairing_title)
                    btnWithPin.isEnabled = true
                    // Restore Connect button from Cancel mode
                    btnNoPIN.text = originalText
                    btnNoPIN.backgroundTintList = originalBgTint
                    btnNoPIN.setTextColor(originalTextColors)
                    btnNoPIN.isEnabled = true
                    btnNoPIN.setOnClickListener {
                        val h = findViewById<EditText>(R.id.editAdbHost)?.text?.toString()?.trim()?.ifEmpty { host.ifEmpty { "127.0.0.1" } } ?: host.ifEmpty { "127.0.0.1" }
                        val p = findViewById<EditText>(R.id.editAdbPort).text.toString().toIntOrNull() ?: 5555
                        attemptConnection(h, p, "", statusText, headerStatusText, btnNoPIN, btnWithPin)
                    }
                    lifecycleScope.launch(Dispatchers.IO) { adbManager.disconnectExplicit() }
                }
            }
        }
    }

    private fun startFlickerAnimation(view: View) {
        val anim = AlphaAnimation(1.0f, 0.3f)
        anim.duration = 600
        anim.repeatMode = Animation.REVERSE
        anim.repeatCount = Animation.INFINITE
        view.startAnimation(anim)
    }

    override fun onDestroy() {
        super.onDestroy()
        currentConnectionJob?.cancel()
        // Don't disconnect here - this fires on normal finish() too.
        // Only disconnect when user explicitly presses back (handled in onBackPressed)
    }
}
