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
import android.net.wifi.WifiNetworkSuggestion
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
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
    private var connectMessage by mutableStateOf("")
    private var pendingTarget by mutableStateOf<String?>(null)
    private var pendingDeadline = 0L
    private var portalTarget: String? = null
    private var portalReadyAt = 0L
    private var showNetworkChoice by mutableStateOf(false)
    private var choices by mutableStateOf(emptyList<JoinCandidate>())
    private var showFallback by mutableStateOf(false)
    private var identityAccess = false
    private var defaultRoute by mutableStateOf("Default route: checking…")
    private val connectionMonitor by lazy {
        WifiConnectionMonitor(cm, wm) { status, route, ssid ->
            connectionStatus = status
            defaultRoute = route
            if (connectedSsid != ssid && pendingTarget == null && portalTarget == null) connectMessage = ""
            connectedSsid = ssid
            checkJoinProgress()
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
                if (showNetworkChoice) choices = currentCandidates()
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

    private fun currentCandidates(): List<JoinCandidate> {
        if (!discoveryAvailable() || !wm.isWifiEnabled) return emptyList()
        return try {
            freshCandidates(wm.scanResults.map { scan ->
                JoinCandidate(scan.SSID, joinSecurity(scan.capabilities), scan.timestamp / 1000)
            }, SystemClock.elapsedRealtime())
        } catch (_: SecurityException) { emptyList() }
    }

    private fun chooseNetwork() {
        choices = currentCandidates().sortedWith(compareByDescending<JoinCandidate> {
            isTravelWifiCandidate(it.ssid)
        }.thenBy { it.ssid })
        showNetworkChoice = true
        requestScan()
    }

    private fun joinNetwork(ssid: String) {
        refreshRadioState()
        val candidate = currentCandidates().singleOrNull { it.ssid == ssid }
        showFallback = false
        if (candidate == null) {
            connectMessage = "That network is no longer in a recent scan. Scan again, then choose your network."
            requestScan()
            return
        }
        if (candidate.security == JoinSecurity.UNSUPPORTED || Build.VERSION.SDK_INT < 29 ||
            (candidate.security == JoinSecurity.ENHANCED_OPEN && !wm.isEnhancedOpenSupported)) {
            connectMessage = "This network needs credentials or phone settings. Use Wi-Fi settings to connect to $ssid."
            showFallback = true
            return
        }
        try {
            // Keep only this app's latest suggestion. Never change saved networks or radios.
            val prefs = getSharedPreferences("travel_join", MODE_PRIVATE)
            val previous = prefs.getString("ssid", null)
            if (previous != null && (previous != ssid ||
                prefs.getBoolean("owe", false) != (candidate.security == JoinSecurity.ENHANCED_OPEN))) {
                val old = WifiNetworkSuggestion.Builder().setSsid(previous)
                if (prefs.getBoolean("owe", false)) old.setIsEnhancedOpen(true)
                val removed = wm.removeNetworkSuggestions(listOf(old.setIsUserInteractionRequired(true).build()))
                if (removed != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) {
                    connectMessage = "Android could not replace the previous connection request. Use Wi-Fi settings."
                    showFallback = true
                    return
                }
                prefs.edit().clear().apply()
            }
            val builder = WifiNetworkSuggestion.Builder().setSsid(ssid).setIsUserInteractionRequired(true)
            if (candidate.security == JoinSecurity.ENHANCED_OPEN) builder.setIsEnhancedOpen(true)
            val result = wm.addNetworkSuggestions(listOf(builder.build()))
            if (result != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS &&
                result != WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE) {
                connectMessage = "Android did not accept the connection request (code $result). Use Wi-Fi settings or check TravelConnect’s Wi-Fi control permission."
                showFallback = true
                return
            }
            prefs.edit().putString("ssid", ssid)
                .putBoolean("owe", candidate.security == JoinSecurity.ENHANCED_OPEN).apply()
            pendingTarget = ssid
            pendingDeadline = SystemClock.elapsedRealtime() + 30_000
            portalTarget = ssid
            connectMessage = "Connecting to $ssid… Approve Android’s Wi-Fi request if prompted."
            lifecycleScope.launch {
                delay(30_000)
                checkJoinProgress()
            }
            checkJoinProgress()
        } catch (_: RuntimeException) {
            connectMessage = "Android could not request this network. Use Wi-Fi settings to connect."
            showFallback = true
        }
    }

    private fun checkJoinProgress() {
        val target = pendingTarget
        if (confirmedTarget(target, connectedSsid, connectionStatus)) {
            pendingTarget = null
            portalReadyAt = SystemClock.elapsedRealtime() + 5_000
            connectMessage = "Connected to $target. Checking sign-in and internet…"
            lifecycleScope.launch {
                delay((portalReadyAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                checkJoinProgress()
            }
        } else if (target != null && SystemClock.elapsedRealtime() >= pendingDeadline) {
            pendingTarget = null
            portalTarget = null
            connectMessage = "Android has not joined $target. You can retry or open Wi-Fi settings."
            showFallback = true
        }
        val portalSsid = portalTarget ?: return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            !confirmedTarget(portalSsid, connectedSsid, connectionStatus)) return
        when (connectionStatus) {
            WifiServiceStatus.ONLINE -> {
                portalTarget = null
                connectMessage = "You’re online on $portalSsid."
            }
            WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.WAITING_FOR_INTERNET -> {
                val portal = detectAirline(portalSsid)
                if (portal != null && (connectionStatus == WifiServiceStatus.SIGN_IN_REQUIRED ||
                    SystemClock.elapsedRealtime() >= portalReadyAt)) {
                    portalTarget = null
                    val opened = openFirstAvailable(Intent(Intent.ACTION_VIEW, Uri.parse(portal.url)))
                    showFallback = !opened
                    connectMessage = if (opened) "Connected to $portalSsid. Complete sign-in on the airline’s website."
                        else "Connected to $portalSsid. No browser available; use Android’s Wi-Fi sign-in notification."
                } else if (connectionStatus == WifiServiceStatus.SIGN_IN_REQUIRED) {
                    portalTarget = null
                    connectMessage = "Connected to $portalSsid. Tap Android’s Wi-Fi sign-in notification to finish."
                } else {
                    connectMessage = "Connected to $portalSsid. Waiting for Android to check internet and show sign-in if needed."
                }
            }
            else -> Unit
        }
    }

    private fun connect() {
        refreshRadioState()
        if (pendingTarget != null) return
        if (!wifiEnabled) {
            connectMessage = "Turn on Wi-Fi using your phone’s controls, then return here."
            if (Build.VERSION.SDK_INT >= 29) {
                showFallback = !openFirstAvailable(Intent(Settings.Panel.ACTION_WIFI))
            } else {
                showFallback = true
            }
            return
        }
        val current = connectionAction(connectionMonitor.status, connectionMonitor.selectedSsid,
            currentCandidates().map { it.ssid }, notificationSsid)
        notificationSsid = null
        when (connectDestination(wifiEnabled, current)) {
            ConnectDestination.JOIN_NETWORK -> joinNetwork(checkNotNull(current.ssid))
            ConnectDestination.AIRLINE_PORTAL -> {
                val portal = checkNotNull(current.portal)
                connectMessage = if (openFirstAvailable(Intent(Intent.ACTION_VIEW, Uri.parse(portal.url))))
                    "Opened ${portal.name} Wi-Fi sign-in." else "No browser available. Use Android’s Wi-Fi sign-in notification."
            }
            ConnectDestination.WIFI_SETTINGS -> {
                if (connectionStatus == WifiServiceStatus.SIGN_IN_REQUIRED) {
                    connectMessage = "Tap Android’s Wi-Fi sign-in notification to finish connecting."
                    showFallback = true
                } else chooseNetwork()
            }
        }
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
        window.decorView.post { continueSetup(); checkJoinProgress() }
    }

    override fun onStop() {
        connectionMonitor.stop()
        unregisterReceiver(discoveryReceiver)
        discoveryStarted = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("locationAttempted", locationAttempted)
        outState.putBoolean("locationSettingsOffered", locationSettingsOffered)
        outState.putBoolean("settingsInFlight", settingsInFlight)
        outState.putString("permissionRequestInFlight", permissionRequestInFlight?.name)
        outState.putString("setupDialog", setupDialog?.name)
        outState.putString("pendingTarget", pendingTarget)
        outState.putLong("pendingDeadline", pendingDeadline)
        outState.putString("portalTarget", portalTarget)
        outState.putLong("portalReadyAt", portalReadyAt)
        outState.putString("connectMessage", connectMessage)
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
            currentCandidates().map { it.ssid }
                .filter(::isTravelWifiCandidate)
                .distinct()
        } catch (_: SecurityException) { emptyList() }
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
            pendingTarget = it.getString("pendingTarget")
            pendingDeadline = it.getLong("pendingDeadline")
            portalTarget = it.getString("portalTarget")
            portalReadyAt = it.getLong("portalReadyAt")
            connectMessage = it.getString("connectMessage", "")
            if (portalTarget != null && pendingTarget == null) lifecycleScope.launch {
                delay((portalReadyAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                checkJoinProgress()
            }
            if (pendingTarget != null) lifecycleScope.launch {
                delay((pendingDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                checkJoinProgress()
            }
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
                var status by remember { mutableStateOf("") }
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
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("TravelConnect", style = MaterialTheme.typography.headlineLarge)
                        Text("Wi-Fi for your journey", style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val action = connectionAction(connectionStatus, connectedSsid, discovered, notificationSsid)
                        Spacer(Modifier.height(8.dp))
                        Text(connectedSsid ?: action.ssid ?: "Find your travel Wi-Fi",
                            style = MaterialTheme.typography.headlineSmall)
                        Text(if (connectedSsid != null) "Connected network" else if (action.ssid != null)
                            "Nearby network · Check the name with your crew or hotel" else
                            "Choose the Wi-Fi name provided by your crew or hotel.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { connect() }, enabled = pendingTarget == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
                            if (pendingTarget != null) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(when {
                                pendingTarget != null -> "Connecting…"
                                !wifiEnabled -> "Turn on Wi-Fi"
                                connectionStatus == WifiServiceStatus.ONLINE -> "Choose another network"
                                action.kind == ConnectionActionKind.OPEN_PORTAL -> "Open sign-in"
                                connectionStatus == WifiServiceStatus.SIGN_IN_REQUIRED -> "Sign-in help"
                                else -> "Connect to Wi-Fi"
                            })
                        }
                        if (connectMessage.isNotBlank()) Text(connectMessage,
                            style = MaterialTheme.typography.bodyMedium)
                        if (showFallback) OutlinedButton(onClick = {
                            openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                        }, modifier = Modifier.fillMaxWidth()) { Text("Open Wi-Fi settings") }
                        if (pendingTarget == null && connectionStatus != WifiServiceStatus.ONLINE) TextButton(onClick = { chooseNetwork() }) {
                            Text("Choose a network")
                        }
                        if (showNetworkChoice) AlertDialog(
                            onDismissRequest = { showNetworkChoice = false },
                            title = { Text("Choose your Wi-Fi") },
                            text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                                Text("Use the name provided by your crew or hotel.")
                                if (choices.isEmpty()) Text("No recent networks found. Scan again in a moment, or use Wi-Fi settings.")
                                choices.forEach { candidate -> TextButton(onClick = {
                                    showNetworkChoice = false
                                    joinNetwork(candidate.ssid)
                                }) { Text(candidate.ssid + if (candidate.security == JoinSecurity.UNSUPPORTED)
                                    " · Requires phone settings" else "") } }
                            } },
                            confirmButton = { TextButton(onClick = {
                                requestScan()
                                choices = currentCandidates()
                            }) { Text("Scan again") } },
                            dismissButton = { TextButton(onClick = {
                                showNetworkChoice = false
                                openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                            }) { Text("Wi-Fi settings") } }
                        )
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Connection status", style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        HorizontalDivider()
                        TextButton(onClick = { openRadioSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS) }) {
                            Text(if (airplaneModeOn) "Airplane mode on · Settings" else "Airplane mode · Optional")
                        }
                        if (action.networkKind == TravelNetworkKind.AIRLINE) Text(
                            "Follow the crew’s instructions. If you enable airplane mode, keep Wi-Fi on.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                            Text(if (showDiagnostics) "Close help" else "Help & connection details")
                        }
                        Text("TravelConnect 1.5", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showDiagnostics) {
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
                            val report = "TravelConnect 1.5\n$connectMessage\n${diagnosis()}\n" + history.joinToString("\n---\n")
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
