package com.flightconnect.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Notification
import android.os.Build
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.net.ConnectivityManager
import android.location.LocationManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : ComponentActivity() {
    private enum class SetupDialog { LOCATION_PERMISSION, APP_SETTINGS, DEVICE_LOCATION }
    private enum class PermissionRequest { LOCATION, NOTIFICATIONS }

    private val setupPreferences by lazy { getSharedPreferences("startup_permissions", MODE_PRIVATE) }
    private var airplaneModeOn by mutableStateOf(false)
    private var wifiEnabled by mutableStateOf(false)
    private var connectionStatus by mutableStateOf(WifiServiceStatus.CHECKING)
    private var connectedSsid by mutableStateOf<String?>(null)
    private var notificationSsid by mutableStateOf<String?>(null)
    private var pendingJoin by mutableStateOf<String?>(null)
    private var joinDeadline = 0L
    private var joinFallback by mutableStateOf(false)
    private val portalSession by lazy { PortalSession(this) }
    private var identityAccess = false
    private var defaultRoute by mutableStateOf("Default route: checking…")
    private val connectionMonitor by lazy {
        WifiConnectionMonitor(cm, wm) { status, route, ssid ->
            connectionStatus = status
            defaultRoute = route
            connectedSsid = ssid
        }
    }
    private var discovered by mutableStateOf(emptyList<String>())
    private var autoStatus by mutableStateOf("Preparing automatic discovery…")
    private var setupDialog by mutableStateOf<SetupDialog?>(null)
    private var permissionRequestInFlight by mutableStateOf<PermissionRequest?>(null)
    private var settingsInFlight by mutableStateOf(false)
    private var locationAttempted = false
    private var locationSettingsOffered = false
    private var discoveryStarted = false
    private val setupInteractionInProgress: Boolean
        get() = permissionRequestInFlight != null || settingsInFlight || setupDialog != null

    private val locationRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionRequestInFlight = null
        // Read the current grant, including approximate-only choices and changes during recreation.
        if (!hasPreciseLocation()) {
            setupDialog = if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION))
                SetupDialog.LOCATION_PERMISSION else SetupDialog.APP_SETTINGS
        }
        continueSetup()
    }
    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRequestInFlight = null
        continueSetup()
    }
    private val settingsRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        settingsInFlight = false
        discoveryStarted = false
        continueSetup()
    }
    private val discoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) {
                refreshScanResults()
            } else {
                // Device Location or Wi-Fi can change while this activity remains visible.
                discoveryStarted = false
                continueSetup()
            }
        }
    }

    private fun hasPreciseLocation(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun deviceLocationEnabled(): Boolean =
        LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

    private fun discoveryAvailable(): Boolean = hasPreciseLocation() && deviceLocationEnabled()

    private fun refreshRadioState() {
        airplaneModeOn = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        wifiEnabled = wm.isWifiEnabled
    }

    private fun openFirstAvailable(vararg intents: Intent): Boolean {
        for (intent in intents) {
            try {
                startActivity(intent)
                return true
            } catch (_: android.content.ActivityNotFoundException) {
                // Try the next Android settings screen when a device does not expose this one.
            } catch (_: SecurityException) {
                // A managed phone can restrict one or more settings screens.
            }
        }
        return false
    }

    private fun openRadioSettings(action: String) {
        val opened = if (action == Settings.ACTION_WIFI_SETTINGS)
            openFirstAvailable(Intent(action), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        else openFirstAvailable(Intent(action))
        if (!opened) android.widget.Toast.makeText(this,
            "Open Wi-Fi or Airplane mode from your phone’s Quick Settings.", android.widget.Toast.LENGTH_LONG).show()
    }

    private fun refreshScanResults(scanAccepted: Boolean? = null) {
        refreshRadioState()
        val access = discoveryAvailable()
        if (identityAccess != access) {
            identityAccess = access
            connectedSsid = null
            connectionMonitor.restartForIdentityAccessChange()
        }
        when {
            !hasPreciseLocation() -> {
                discoveryStarted = false
                discovered = emptyList()
                autoStatus = "Location access is needed to see nearby Wi-Fi names. Allow precise location to scan."
            }
            !deviceLocationEnabled() -> {
                discoveryStarted = false
                discovered = emptyList()
                autoStatus = "Device Location is off. Turn it on to discover travel Wi-Fi."
            }
            !wm.isWifiEnabled -> {
                discovered = emptyList()
                autoStatus = "Wi-Fi is off. Turn it on in Wi-Fi settings to discover travel networks."
            }
            else -> {
                discovered = scanTravelNetworks()
                discovered.firstOrNull()?.let(::notifyFound)
                autoStatus = when {
                    discovered.isNotEmpty() -> "Nearby Wi-Fi: " + discovered.joinToString()
                    scanAccepted == false -> "Android did not start a new scan. Using available results; wait a moment and retry."
                    else -> "Searching for travel Wi-Fi…"
                }
            }
        }
    }

    private fun continueSetup() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        // Settings can also be changed outside the in-app shortcut while a prompt is visible.
        if (hasPreciseLocation() && (setupDialog == SetupDialog.LOCATION_PERMISSION || setupDialog == SetupDialog.APP_SETTINGS)) {
            setupDialog = null
        }
        if (deviceLocationEnabled() && setupDialog == SetupDialog.DEVICE_LOCATION) {
            setupDialog = null
        }
        refreshScanResults()
        while (true) {
            val action = nextStartupAction(StartupState(
                resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                interactionInProgress = setupInteractionInProgress,
                preciseLocationGranted = hasPreciseLocation(),
                deviceLocationEnabled = deviceLocationEnabled(),
                locationAttempted = locationAttempted,
                locationRequestedBefore = setupPreferences.getBoolean("location_requested", false),
                showLocationRationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION),
                locationSettingsOffered = locationSettingsOffered,
                discoveryStarted = discoveryStarted,
                notificationsNeeded = Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !setupPreferences.getBoolean("notifications_requested", false),
            ))
            when (action) {
                StartupAction.REQUEST_LOCATION -> {
                    requestLocationAccess()
                    return
                }
                StartupAction.SHOW_APP_SETTINGS -> {
                    locationAttempted = true
                    setupDialog = SetupDialog.APP_SETTINGS
                    return
                }
                StartupAction.SHOW_LOCATION_SETTINGS -> {
                    locationSettingsOffered = true
                    setupDialog = SetupDialog.DEVICE_LOCATION
                    return
                }
                StartupAction.START_DISCOVERY -> {
                    discoveryStarted = true
                    refreshScanResults(requestScan())
                }
                StartupAction.REQUEST_NOTIFICATIONS -> {
                    permissionRequestInFlight = PermissionRequest.NOTIFICATIONS
                    setupPreferences.edit().putBoolean("notifications_requested", true).apply()
                    notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                    return
                }
                StartupAction.WAIT, StartupAction.DONE -> return
            }
        }
    }

    private fun requestLocationAccess() {
        if (permissionRequestInFlight != null || settingsInFlight) return
        locationAttempted = true
        permissionRequestInFlight = PermissionRequest.LOCATION
        setupPreferences.edit().putBoolean("location_requested", true).apply()
        locationRequest.launch(arrayOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ))
    }

    private fun openSetupSettings(intent: Intent) {
        setupDialog = null
        settingsInFlight = true
        settingsRequest.launch(intent)
    }

    private fun retryDiscovery() {
        if (setupInteractionInProgress) return
        locationAttempted = false
        locationSettingsOffered = false
        discoveryStarted = false
        continueSetup()
    }

    override fun onStart() {
        super.onStart()
        refreshRadioState()
        connectionStatus = WifiServiceStatus.CHECKING
        connectedSsid = null
        identityAccess = discoveryAvailable()
        connectionMonitor.start()
        ContextCompat.registerReceiver(this, discoveryReceiver, IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onPostResume() {
        super.onPostResume()
        // AndroidX dispatches ON_RESUME after this callback on newer Android releases.
        // Posting also covers permission/settings results delivered before the resumed state.
        window.decorView.post { continueSetup() }
    }

    override fun onStop() {
        connectionMonitor.stop()
        unregisterReceiver(discoveryReceiver)
        discoveryStarted = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingJoin", pendingJoin)
        outState.putLong("joinDeadline", joinDeadline)
        outState.putBoolean("joinFallback", joinFallback)
        outState.putBoolean("locationAttempted", locationAttempted)
        outState.putBoolean("locationSettingsOffered", locationSettingsOffered)
        outState.putBoolean("settingsInFlight", settingsInFlight)
        outState.putString("permissionRequestInFlight", permissionRequestInFlight?.name)
        outState.putString("setupDialog", setupDialog?.name)
        super.onSaveInstanceState(outState)
    }

    private var lastNotifiedSsid: String? = null
    private fun notifyFound(ssid: String) {
        if (lastNotifiedSsid == ssid) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("wifi_ready", "Travel Wi-Fi found", NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("connect_ssid", ssid)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(this, 22, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "wifi_ready")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(if (detectHotel(ssid) != null) "Hotel Wi-Fi found" else "Airline Wi-Fi found")
            .setContentText("$ssid is nearby. Internet service is not confirmed. Tap Connect to join.")
            .setContentIntent(pending)
            .addAction(Notification.Action.Builder(null, "Connect", pending).build())
            .setAutoCancel(true).build()
        manager.notify(220, notification)
        lastNotifiedSsid = ssid
    }
    private val wm by lazy { applicationContext.getSystemService(WifiManager::class.java) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private fun wifi(): Network? = connectionMonitor.selectedNetwork
    private fun requestScan(): Boolean = try {
        discoveryAvailable() && wm.startScan()
    } catch (_: SecurityException) { false }
    private fun scanTravelNetworks(): List<String> {
        if (!discoveryAvailable()) return emptyList()
        return try {
            wm.scanResults.map { it.SSID }.filter { it.isNotBlank() }
                .filter(::isTravelWifiCandidate)
                .distinct()
        } catch (_: SecurityException) { emptyList() }
    }
    private fun retainAndJoin(target: String): String {
        joinFallback = false
        if (Build.VERSION.SDK_INT < 29) {
            joinFallback = true
            return "This Android version needs Wi-Fi settings to join."
        }
        return try {
            if (!discoveryAvailable() || !wm.isWifiEnabled) {
                joinFallback = true
                return "Enable Wi-Fi and precise location to connect to the detected network."
            }
            val now = SystemClock.elapsedRealtime()
            val scans = wm.scanResults.map {
                TravelScan(it.SSID, it.capabilities, now - it.timestamp / 1000)
            }
            val profile = reconnectProfile(target, scans)
            if (profile == null) {
                requestScan()
                joinFallback = true
                return "A fresh, compatible scan of $target is needed. Scan again or use Wi-Fi settings."
            }
            if (!ReconnectProfiles(PersistentWifiConnector(wm)).ensure(profile)) {
                joinFallback = true
                return "Android did not allow this connection request. Check TravelConnect’s Wi-Fi control permission or use Wi-Fi settings."
            }
            pendingJoin = target
            joinDeadline = now + 30_000
            "Connecting to $target. Accept Android’s approval if shown. The network profile will be kept for reconnecting."
        } catch (_: SecurityException) {
            joinFallback = true
            "Android restricted Wi-Fi control. Use Wi-Fi settings to connect."
        } catch (_: IllegalArgumentException) {
            joinFallback = true
            "This network cannot be added automatically. Use Wi-Fi settings."
        } catch (_: IllegalStateException) {
            joinFallback = true
            "Wi-Fi is not ready. Wait a moment and retry, or use Wi-Fi settings."
        }
    }

    private fun diagnosis(): String =
        "${connectionStatus.title()}\n${connectionStatus.detail()}\n$defaultRoute"

    private suspend fun probe(): String {
        val network = wifi() ?: return "No single Wi-Fi connection is available to test. Check Wi-Fi settings."
        val revision = connectionMonitor.revision
        val result = withContext(Dispatchers.IO) {
            try {
                // This request is bound to physical Wi-Fi, never the default/cellular/VPN route.
                val connection = network.openConnection(URL("https://www.google.com/generate_204")) as HttpURLConnection
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                try {
                    val code = connection.responseCode
                    if (code == 204) "Wi-Fi-only check: internet reached successfully at the time of this test."
                    else "Wi-Fi-only check: HTTP $code. Internet not confirmed; sign-in or network restrictions may apply."
                } finally { connection.disconnect() }
            } catch (e: Exception) {
                "Wi-Fi-only check failed (${e.javaClass.simpleName}). The cause is unknown; service may be unavailable or access restricted."
            }
        }
        return if (connectionMonitor.isCurrent(network, revision)) result
        else "Wi-Fi changed during the check. The old result was discarded; check again."
    }
    private suspend fun recoveryCheck(): String = probe() +
        "\nIf access is not confirmed, use the detected Wi-Fi sign-in button. No phone restart or network reset was attempted."

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationSsid = intent.getStringExtra("connect_ssid")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationSsid = intent?.getStringExtra("connect_ssid")
        savedInstanceState?.let {
            pendingJoin = it.getString("pendingJoin")
            joinDeadline = it.getLong("joinDeadline")
            joinFallback = it.getBoolean("joinFallback")
            locationAttempted = it.getBoolean("locationAttempted")
            locationSettingsOffered = it.getBoolean("locationSettingsOffered")
            settingsInFlight = it.getBoolean("settingsInFlight")
            permissionRequestInFlight = it.getString("permissionRequestInFlight")?.let(PermissionRequest::valueOf)
            setupDialog = it.getString("setupDialog")?.let(SetupDialog::valueOf)
        }
        setContent {
            val flightColors = darkColorScheme(
                primary = Color(0xFF8E6BE8),
                onPrimary = Color.White,
                secondary = Color(0xFF49E5A1),
                background = Color(0xFF0B1020),
                onBackground = Color(0xFFF5F4FA),
                surface = Color(0xFF151B2D),
                onSurface = Color(0xFFF5F4FA),
                surfaceVariant = Color(0xFF232A3E),
                onSurfaceVariant = Color(0xFFD6D3E2),
                outline = Color(0xFF687088)
            )
            MaterialTheme(colorScheme = flightColors) {
                var status by rememberSaveable { mutableStateOf("") }
                var showDiagnostics by remember { mutableStateOf(false) }
                setupDialog?.let { dialog ->
                    val dismiss = {
                        setupDialog = null
                        continueSetup()
                    }
                    AlertDialog(
                        onDismissRequest = dismiss,
                        title = { Text(when (dialog) {
                            SetupDialog.LOCATION_PERMISSION -> "Allow location for Wi-Fi discovery"
                            SetupDialog.APP_SETTINGS -> "Enable location access in app settings"
                            SetupDialog.DEVICE_LOCATION -> "Turn on device Location"
                        }) },
                        text = { Text(when (dialog) {
                            SetupDialog.LOCATION_PERMISSION -> "Android needs precise location permission to show nearby Wi-Fi names. Approximate location is not enough for Wi-Fi scans."
                            SetupDialog.APP_SETTINGS -> "Android is no longer showing the location prompt. Open Permissions → Location, allow access while using TravelConnect, and enable precise location if shown."
                            SetupDialog.DEVICE_LOCATION -> "Android requires the device Location switch to be on for Wi-Fi scans. Turn it on, then return to TravelConnect. Discovery will resume automatically."
                        }) },
                        confirmButton = {
                            TextButton(onClick = {
                                when (dialog) {
                                    SetupDialog.LOCATION_PERMISSION -> {
                                        setupDialog = null
                                        requestLocationAccess()
                                    }
                                    SetupDialog.APP_SETTINGS -> openSetupSettings(Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", packageName, null),
                                    ))
                                    SetupDialog.DEVICE_LOCATION -> openSetupSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                }
                            }) { Text(if (dialog == SetupDialog.LOCATION_PERMISSION) "Try again" else "Open settings") }
                        },
                        dismissButton = { TextButton(onClick = dismiss) { Text("Not now") } },
                    )
                }
                var busy by remember { mutableStateOf(false) }
                val history = remember { mutableStateListOf<String>() }
                val scope = rememberCoroutineScope()
                fun record(message: String) {
                    history.add(0, message)
                    if (history.size > 40) history.removeAt(history.lastIndex)
                }
                LaunchedEffect(pendingJoin, connectedSsid, connectionStatus) {
                    val target = pendingJoin ?: return@LaunchedEffect
                    if (joinedTarget(target, connectedSsid, connectionStatus)) {
                        pendingJoin = null
                        joinFallback = false
                        status = if (connectionStatus == WifiServiceStatus.ONLINE) {
                            "Connected to $target. Your existing internet session is working."
                        } else {
                            val portal = detectAirline(target)
                            if (portal != null && portalSession.open(portal))
                                "Connected to $target. Opened your Wi-Fi browser to resume sign-in."
                            else "Connected to $target. Use Android’s Wi-Fi sign-in notification if needed."
                        }
                        record(status)
                    } else {
                        delay((joinDeadline - SystemClock.elapsedRealtime()).coerceIn(0, 30_000))
                        pendingJoin = null
                        joinFallback = true
                        status = "Android has not confirmed the connection. Your network profile is retained; retry or use Wi-Fi settings."
                        record(status)
                    }
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("TravelConnect", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.secondary)
                        Text("Wi-Fi for flights and hotels", style = MaterialTheme.typography.bodyLarge)
                        val action = connectionAction(connectionStatus, connectedSsid, discovered, notificationSsid)
                        if (action.networkKind == TravelNetworkKind.AIRLINE) {
                            Text("On a flight? Follow the crew’s instructions. Some airline Wi-Fi sites require airplane mode.",
                                style = MaterialTheme.typography.bodyMedium)
                        } else {
                            Text("At a hotel, use the Wi-Fi name from the front desk. No airplane mode needed.",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                if (!openFirstAvailable(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
                                        Intent(Settings.ACTION_WIRELESS_SETTINGS))) {
                                    status = "Open Airplane mode from your phone’s Quick Settings."
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) {
                            Text(if (airplaneModeOn) "Airplane mode on · Settings" else "Airplane mode · Optional")
                        }
                        Button(onClick = {
                            // Recheck live state so a recently disconnected airline cannot launch its portal.
                            refreshRadioState()
                            val current = connectionAction(connectionMonitor.status, connectionMonitor.selectedSsid,
                                discovered, notificationSsid)
                            status = when (connectDestination(wifiEnabled, current)) {
                                ConnectDestination.JOIN_NETWORK -> retainAndJoin(checkNotNull(current.ssid))
                                ConnectDestination.AIRLINE_PORTAL -> {
                                    val portal = checkNotNull(current.portal)
                                    if (portalSession.open(portal)) {
                                        "Opened ${portal.name} Wi-Fi. If the site asks for airplane mode, turn it on and keep Wi-Fi enabled."
                                    } else {
                                        openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                                        "Use Android’s Wi-Fi sign-in prompt, or select the aircraft network in Wi-Fi settings."
                                    }
                                }
                                ConnectDestination.WIFI_SETTINGS -> {
                                    openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                                    when {
                                        !wifiEnabled -> "Turn on Wi-Fi, then select the network named by the crew or front desk."
                                        current.kind == ConnectionActionKind.CONNECT ->
                                            "Select ${current.ssid} in Wi-Fi settings. Follow Android’s sign-in prompt, or return here to finish."
                                        connectionStatus == WifiServiceStatus.SIGN_IN_REQUIRED ->
                                            "Tap Android’s Wi-Fi sign-in notification or select the connected network in Wi-Fi settings."
                                        else -> "Select your network in Wi-Fi settings. If Android asks you to sign in, follow that prompt."
                                    }
                                }
                            }
                            notificationSsid = null
                            record(status)
                        }, enabled = pendingJoin == null && connectionStatus != WifiServiceStatus.ONLINE,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Text(if (pendingJoin != null) "Connecting…" else if (connectionStatus == WifiServiceStatus.ONLINE)
                                "Connected" else if (!wifiEnabled) "Turn on Wi-Fi to connect" else action.label)
                        }
                        if (joinFallback || pendingJoin != null) {
                            TextButton(onClick = {
                                pendingJoin = null
                                openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                            }) { Text("Use Wi-Fi settings") }
                        }
                        if (action.kind == ConnectionActionKind.OPEN_PORTAL) {
                            TextButton(onClick = { openRadioSettings(Settings.ACTION_WIFI_SETTINGS) }) {
                                Text("Choose another Wi-Fi network")
                            }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(connectedSsid?.let { "Connected network: $it" } ?: "Connection status", style = MaterialTheme.typography.titleMedium)
                                Text(connectionStatus.title(), style = MaterialTheme.typography.titleLarge,
                                    color = if (connectionStatus == WifiServiceStatus.ONLINE)
                                        MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
                                Text(when (connectionStatus) {
                                    WifiServiceStatus.ONLINE -> "You're online."
                                    WifiServiceStatus.DISCONNECTED -> "Select your travel Wi-Fi network to get started."
                                    WifiServiceStatus.SIGN_IN_REQUIRED -> if (action.kind == ConnectionActionKind.OPEN_PORTAL)
                                        "Open the Wi-Fi site above to finish signing in."
                                    else "Use Android’s Wi-Fi sign-in prompt to finish connecting."
                                    else -> "Your connection status updates automatically."
                                })
                            }
                        }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                            Text(if (showDiagnostics) "Hide connection details" else "Connection details and help")
                        }
                        Text("TravelConnect 1.6", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showDiagnostics) {
                        Text("Reconnect protection: retained network profiles with persistent randomized MAC addresses. Sign-in uses the same browser where available. Airline session expiry still applies.")
                        Text(autoStatus)
                        Text(connectionStatus.detail())
                        Text(defaultRoute, style = MaterialTheme.typography.bodySmall)
                        Text("Network names do not verify their owner. Use the Wi-Fi name provided by the crew or front desk.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { retryDiscovery() }, enabled = !setupInteractionInProgress,
                            modifier = Modifier.fillMaxWidth()) { Text("Scan again") }
                        Text("Recovery is guided; Android does not permit silent hardware resets.", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { status = diagnosis(); record(status) }, modifier = Modifier.fillMaxWidth()) {
                            Text("1. Diagnose Connection")
                        }
                        Button(onClick = {
                            busy = true
                            scope.launch { status = probe(); record(status); busy = false }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (busy) "Checking…" else "2. Verify Internet Over Wi-Fi")
                        }
                        Text("Last diagnostic result: $status")
                        HorizontalDivider()
                        Text("3. Recover Connection", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = {
                            busy = true
                            scope.launch { status = recoveryCheck(); record(status); busy = false }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Run Recovery Check") }
                        OutlinedButton(onClick = {
                            openRadioSettings(Settings.ACTION_WIFI_SETTINGS); record("Opened Wi-Fi settings")
                        }, modifier = Modifier.fillMaxWidth()) { Text("Open Wi-Fi Settings") }
                        OutlinedButton(onClick = {
                            openRadioSettings(Settings.ACTION_WIRELESS_SETTINGS); record("Opened network settings")
                        }, modifier = Modifier.fillMaxWidth()) { Text("Open Network Settings") }
                        OutlinedButton(onClick = {
                            val report = "TravelConnect 1.6\n" + history.joinToString("\n---\n")
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report)
                            }, "Share diagnostics"))
                        }, modifier = Modifier.fillMaxWidth()) { Text("Share Diagnostic Log") }
                        Text("Recent diagnostics", style = MaterialTheme.typography.titleMedium)
                        history.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}
