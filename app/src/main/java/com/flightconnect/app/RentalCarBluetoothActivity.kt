package com.flightconnect.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

internal fun rentalScanPermissions(sdk: Int): Array<String> =
    if (sdk >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

internal fun rentalDeviceLabel(name: String?, suffix: String, disambiguate: Boolean): String =
    name?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { if (disambiguate) "$it · $suffix" else it }
        ?: "Unnamed device · $suffix"

@SuppressLint("MissingPermission") // Runtime gates below before every radio operation.
class RentalCarBluetoothActivity : ComponentActivity() {
    private val adapter get() = getSystemService(BluetoothManager::class.java)?.adapter
    private val permissionNames get() = rentalScanPermissions(Build.VERSION.SDK_INT)
    private fun canScan() = permissionNames.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private data class Candidate(val device: BluetoothDevice, val name: String?)
    private val devices = mutableStateMapOf<String, Candidate>()
    private var status by mutableStateOf("Park safely, then open Add phone or Pair device on the car’s screen.")
    private var searching by mutableStateOf(false)
    private var selected by mutableStateOf<Candidate?>(null)
    private var pairing by mutableStateOf<Candidate?>(null)
    private var foreground = false
    private var registered = false
    private var canOpenAppSettings by mutableStateOf(false)
    private val handler = Handler(Looper.getMainLooper())
    private val scanTimeout = Runnable { stopSearch(showResults = true) }
    private val pairTimeout: Runnable = Runnable { completePairing(timedOut = true) }

    private fun allowedRadioAction(action: () -> Unit) {
        if (!canScan()) return
        try { action() }
        catch (_: SecurityException) {
            searching = false
            pairing = null
            status = "Android did not allow Bluetooth access. Check the app’s permissions and try again."
            canOpenAppSettings = true
        }
    }

    private val requestAccess = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (canScan()) {
            canOpenAppSettings = false
            if (foreground) startSearch() else resumeSearch = true
        } else {
            status = if (Build.VERSION.SDK_INT >= 31) "Allow Nearby devices to find the car."
                else "This Android version needs precise Location to find Bluetooth devices."
            canOpenAppSettings = permissionNames.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }.any { !shouldShowRequestPermissionRationale(it) }
        }
    }
    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) {
            if (foreground) startSearch() else resumeSearch = true
        } else status = "Bluetooth is off. Turn it on to find your car."
    }
    private var resumeSearch = false

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = allowedRadioAction {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> if (searching) {
                    val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    if (device != null) {
                        val name = (intent.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: device.name)?.trim()
                        // Keep the last known name; a second result can arrive without it.
                        devices[device.address] = Candidate(device, name ?: devices[device.address]?.name)
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> if (searching && adapter?.isDiscovering == false) {
                    stopSearch(showResults = true)
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    if (device?.address == pairing?.device?.address &&
                        intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1) == BluetoothDevice.BOND_BONDING) {
                        completePairing(timedOut = false, ended = true)
                    } else if (device?.address == pairing?.device?.address) completePairing(timedOut = false)
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> if (adapter?.isEnabled != true) {
                    stopSearch()
                    handler.removeCallbacks(pairTimeout)
                    pairing = null
                    selected = null
                    devices.clear()
                    status = "Bluetooth is off. Turn it on to find your car."
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFAE8CFF), onPrimary = Color(0xFF0B1020),
                background = Color(0xFF0B1020), surface = Color(0xFF151B2D),
            )) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing)
                        .verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { finish() }) { Text("Back to Travel Connect") }
                        Text("Rental Car Bluetooth", style = MaterialTheme.typography.headlineSmall)
                        Text(status)
                        Button(onClick = { startSearch() }, enabled = !searching && pairing == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(if (searching) "Searching nearby…" else "Find my car")
                        }
                        if (canOpenAppSettings) TextButton(onClick = {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null)))
                        }) { Text("App permissions") }
                        val entries = devices.values.sortedWith(compareBy<Candidate>(
                            { it.name.isNullOrBlank() }, { it.name.orEmpty().lowercase() }, { it.device.address }))
                        if (entries.isNotEmpty()) {
                            Text("Nearby devices", style = MaterialTheme.typography.titleMedium)
                            Text("Choose the name shown on the car’s screen. Other nearby devices may appear.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        entries.forEach { item ->
                            val repeated = entries.count { it.name.equals(item.name, ignoreCase = true) } > 1
                            OutlinedButton(onClick = { selected = item }, enabled = pairing == null,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(rentalDeviceLabel(item.name, item.device.address.takeLast(5), repeated))
                            }
                        }
                        Text("When you return the car, remove your phone from the car’s Bluetooth list.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    selected?.let { item ->
                        AlertDialog(onDismissRequest = { selected = null },
                            title = { Text("Pair this device?") },
                            text = { Text("Pair with ${rentalDeviceLabel(item.name, item.device.address.takeLast(5), true)}? Only approve the matching code shown by your phone and the car.") },
                            dismissButton = { TextButton(onClick = { selected = null }) { Text("Cancel") } },
                            confirmButton = { TextButton(onClick = {
                                selected = null
                                pair(item)
                            }) { Text("Pair") } })
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, events, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }, ContextCompat.RECEIVER_EXPORTED)  // Bluetooth broadcasts originate from a privileged system app.
        registered = true
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (canScan()) canOpenAppSettings = false
        if (resumeSearch) { resumeSearch = false; startSearch() }
        completePairing(timedOut = false)
    }

    override fun onPause() {
        foreground = false
        if (searching) stopSearch(showResults = true)
        super.onPause()
    }

    override fun onStop() {
        if (registered) { unregisterReceiver(events); registered = false }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun startSearch() {
        if (!foreground || searching || pairing != null) return
        val radio = adapter
        if (radio == null) {
            status = "This phone doesn’t support Bluetooth."
            return
        }
        if (!canScan()) {
            requestAccess.launch(permissionNames)
            return
        }
        allowedRadioAction {
            if (!radio.isEnabled) {
                try {
                    enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (_: ActivityNotFoundException) {
                    status = "Turn Bluetooth on from Quick Settings, then tap Find my car."
                }
                return@allowedRadioAction
            }
            devices.clear()
            if (radio.startDiscovery()) {
                searching = true
                status = "Looking for nearby devices. Leave the car’s pairing screen open."
                handler.postDelayed(scanTimeout, 20_000)
            } else {
                status = "Couldn’t start the search. Check Bluetooth and try again."
            }
        }
    }

    private fun stopSearch(showResults: Boolean = false) {
        val wasSearching = searching
        searching = false
        handler.removeCallbacks(scanTimeout)
        if (wasSearching) allowedRadioAction { if (adapter?.isDiscovering == true) adapter?.cancelDiscovery() }
        if (wasSearching && showResults) status = if (devices.isEmpty())
            "No devices found. Open Add phone on the car’s screen and search again."
        else "Select the Bluetooth name shown on the car."
    }

    private fun pair(item: Candidate) {
        if (!foreground || pairing != null) return
        if (!canScan()) { status = "Allow Bluetooth access, then search again."; return }
        stopSearch()
        allowedRadioAction {
            if (adapter?.isEnabled != true) {
                status = "Bluetooth is off. Turn it on and search again."
                return@allowedRadioAction
            }
            val name = rentalDeviceLabel(item.name, item.device.address.takeLast(5), false)
            if (item.device.bondState == BluetoothDevice.BOND_BONDED) {
                rememberRentalCar(this, item.device.address, name)
                status = "$name is already paired. Select this phone on the car’s screen if audio isn’t connected."
                return@allowedRadioAction
            }
            pairing = item
            if (item.device.bondState == BluetoothDevice.BOND_BONDING || item.device.createBond()) {
                status = "Waiting for pairing confirmation on your phone and car."
                handler.postDelayed(pairTimeout, 60_000)
            } else {
                pairing = null
                status = "Couldn’t start pairing. Reopen the car’s pairing screen and try again."
            }
        }
    }

    private fun completePairing(timedOut: Boolean, ended: Boolean = false): Unit = allowedRadioAction {
        val item = pairing ?: return@allowedRadioAction
        val state = item.device.bondState
        val name = rentalDeviceLabel(item.name, item.device.address.takeLast(5), false)
        val result = when {
            state == BluetoothDevice.BOND_BONDED -> {
                rememberRentalCar(this, item.device.address, name)
                "Paired with $name. If needed, select Bluetooth Audio on the car’s screen."
            }
            ended && state == BluetoothDevice.BOND_NONE ->
                "Pairing didn’t finish. Reopen the car’s pairing screen and try again."
            timedOut -> "No pairing confirmation yet. Check your phone and the car before retrying."
            else -> return@allowedRadioAction
        }
        handler.removeCallbacks(pairTimeout)
        pairing = null
        status = result
    }
}
