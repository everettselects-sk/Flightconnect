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
    private var joinStage by mutableStateOf(JoinStage.IDLE)
    private var manualJoin = false
    private var manualPortalTarget by mutableStateOf<String?>(null)
    private var resumed by mutableStateOf(false)
    private var foregroundReadyAt = 0L
    private var lastScanAt = 0L
    private var flowMessage by mutableStateOf("")
    private var autoEnabled by mutableStateOf(true)
    private val automation = TravelAutomation()
    private var passwordTarget by mutableStateOf<String?>(null)
    private var passwordError by mutableStateOf("")
    private var showNetworkPicker by mutableStateOf(false)
    private var browserFailed by mutableStateOf(false)
    private var notificationConnect by mutableStateOf(false)
    private var suggestionRejected by mutableStateOf(false)
    private var approvalListener: WifiManager.SuggestionUserApprovalStatusListener? = null
    private val networkRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (joinStage == JoinStage.APPROVAL) {
            if (acceptedNetworkConfirmation(result.resultCode == RESULT_OK,
                    result.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST))) {
                joinStage = JoinStage.ASSOCIATING
                joinDeadline = SystemClock.elapsedRealtime() + 30_000
                flowMessage = "Network approved. Waiting for Android to confirm Wi-Fi association…"
            } else {
                pendingJoin?.let(automation::suppress)
                pendingJoin = null
                joinStage = JoinStage.IDLE
                joinFallback = true
                flowMessage = "Android did not approve the connection. Your existing profiles and sign-in sessions are retained. Tap Join Wi-Fi to retry."
            }
        }
    }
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

    private val rentalCarConnection by lazy { RentalCarConnection(this) }
    private var connectedRentalCar by mutableStateOf<String?>(null)

    override fun onStart() {
        super.onStart()
        refreshRadioState()
        connectionStatus = WifiServiceStatus.CHECKING
        connectedSsid = null
        identityAccess = discoveryAvailable()
        connectionMonitor.start()
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = WifiManager.SuggestionUserApprovalStatusListener { approval ->
                suggestionRejected = approval == WifiManager.STATUS_SUGGESTION_APPROVAL_REJECTED_BY_USER
                if (suggestionRejected) {
                    flowMessage = "Android Wi-Fi control approval is off. Tap Join Wi-Fi to approve this network directly."
                }
            }
            runCatching { wm.addSuggestionUserApprovalStatusListener(mainExecutor, listener) }
                .onSuccess { approvalListener = listener }
        }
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
        window.decorView.post {
            resumed = true
            foregroundReadyAt = SystemClock.elapsedRealtime() + 1_000
            continueSetup()
        }
    }

    override fun onPause() {
        resumed = false
        rentalCarConnection.stop()
        connectedRentalCar = null
        super.onPause()
    }

    override fun onStop() {
        connectionMonitor.stop()
        if (Build.VERSION.SDK_INT >= 31) approvalListener?.let {
            runCatching { wm.removeSuggestionUserApprovalStatusListener(it) }
        }
        approvalListener = null
        unregisterReceiver(discoveryReceiver)
        discoveryStarted = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("joinStage", joinStage.name)
        outState.putBoolean("manualJoin", manualJoin)
        outState.putString("manualPortalTarget", manualPortalTarget)
        outState.putStringArray("autoSuppressed", automation.savedSuppressed())
        outState.putStringArray("autoPortals", automation.savedPortals())
        val requests = Bundle()
        automation.savedRequests().forEach { (ssid, time) -> requests.putLong(ssid, time) }
        outState.putBundle("autoRequests", requests)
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
            putExtra("request_connect", true)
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
            wm.scanResults.orEmpty().mapNotNull { it.SSID }.filter { it.isNotBlank() }
                .filter(::isTravelWifiCandidate)
                .distinct()
        } catch (_: SecurityException) { emptyList() }
    }
    @Suppress("DEPRECATION")
    private fun currentScans(): List<TravelScan> = try {
        if (!discoveryAvailable() || !wm.isWifiEnabled) emptyList() else {
            val now = SystemClock.elapsedRealtime()
            wm.scanResults.orEmpty().mapNotNull { result ->
                result.SSID?.let { TravelScan(it, result.capabilities.orEmpty(), now - result.timestamp / 1000) }
            }
                .filter { it.ssid.isNotBlank() }
        }
    } catch (_: SecurityException) { emptyList() }

    private fun requestJoin(target: String, manual: Boolean, password: String? = null): String {
        joinFallback = false
        if (manual) {
            automation.allow(target)
            manualPortalTarget = null // supersede any previous pending page
        }
        if (Build.VERSION.SDK_INT < 29) {
            joinFallback = true
            return "This Android version needs Wi-Fi settings to join."
        }
        if (!discoveryAvailable() || !wm.isWifiEnabled) {
            joinFallback = true
            return "Turn on Wi-Fi and precise location to connect to the detected network."
        }
        val scans = currentScans()
        val fresh = scans.any { it.ssid == target && it.ageMillis in 0..30_000 }
        if (!fresh) {
            pendingJoin = target
            manualJoin = manual
            joinStage = JoinStage.SCANNING
            joinDeadline = SystemClock.elapsedRealtime() + 10_000
            requestScan()
            return "Refreshing the scan for $target…"
        }
        val profile = if (manual) selectedProfile(target, scans, password) else reconnectProfile(target, scans)
        if (profile == null) {
            pendingJoin = null
            joinStage = JoinStage.IDLE
            if (manual && password == null && needsNetworkPassword(target, scans)) {
                passwordTarget = target
                passwordError = ""
                return "Enter the Wi-Fi password supplied by the hotel."
            }
            joinFallback = true
            return "This network needs additional setup. Use the Wi-Fi details from the crew or front desk."
        }
        return try {
            pendingJoin = target
            manualJoin = manual
            if (manual && Build.VERSION.SDK_INT >= 30) {
                joinStage = JoinStage.APPROVAL
                networkRequest.launch(networkConfirmation(profile))
                "Approve $target in Android’s connection prompt. Your saved network is kept."
            } else {
                val connector = PersistentWifiConnector(wm)
                if (!connector.retain(profile)) {
                    pendingJoin = null
                    joinStage = JoinStage.IDLE
                    joinFallback = true
                    "Android did not accept the automatic request (code ${connector.lastStatus}). Tap Join Wi-Fi for network approval."
                } else {
                    joinStage = JoinStage.AUTOJOIN
                    joinDeadline = SystemClock.elapsedRealtime() + 30_000
                    "Automatically connecting to $target. Approve Android’s Wi-Fi control prompt if shown."
                }
            }
        } catch (_: RuntimeException) {
            pendingJoin = null
            joinStage = JoinStage.IDLE
            joinFallback = true
            "Android could not start the connection. Tap Join Wi-Fi to retry."
        }
    }

    private fun openAirline(portal: AirlinePortal, chooseBrowser: Boolean = false): String {
        browserFailed = !portalSession.open(portal, chooseBrowser, wifi())
        return if (!browserFailed) "Opened ${portal.name} sign-in in your browser. Wi-Fi status is shown separately."
        else "The saved browser could not open. Tap Choose browser below to open ${portal.name} sign-in."
    }

    private fun openHotelSignIn(): String {
        val network = wifi() ?: return "Join the hotel Wi-Fi before opening its sign-in page."
        return try {
            startActivity(Intent(this, HotelPortalActivity::class.java).putExtra("wifi_network", network))
            "Opening the sign-in page supplied by this Wi-Fi network."
        } catch (_: RuntimeException) { "Could not open Wi-Fi sign-in. Use Android’s sign-in notification." }
    }

    private fun diagnosis(): String =
        "TravelConnect ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
        "${connectionStatus.title()}\n${connectionStatus.detail()}\n$defaultRoute\n" +
        "SSID: ${connectedSsid ?: "unavailable"}; pending: ${pendingJoin ?: "none"}; stage: $joinStage; " +
        "Wi-Fi: $wifiEnabled; airplane: $airplaneModeOn; automatic: $autoEnabled; approval rejected: $suggestionRejected"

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
        notificationConnect = intent.getBooleanExtra("request_connect", false)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationSsid = intent?.getStringExtra("connect_ssid")
        notificationConnect = intent?.getBooleanExtra("request_connect", false) ?: false
        autoEnabled = setupPreferences.getBoolean("automatic_connection", true)
        savedInstanceState?.let {
            joinStage = it.getString("joinStage")?.let { name -> runCatching { JoinStage.valueOf(name) }.getOrNull() } ?: JoinStage.IDLE
            manualJoin = it.getBoolean("manualJoin")
            manualPortalTarget = it.getString("manualPortalTarget")
            automation.restoreSuppressed(it.getStringArray("autoSuppressed") ?: emptyArray())
            val requests = it.getBundle("autoRequests")
            automation.restore(requests?.keySet()?.associateWith { key -> requests.getLong(key) } ?: emptyMap(),
                it.getStringArray("autoPortals") ?: emptyArray())
            pendingJoin = it.getString("pendingJoin")
            val restoredDeadline = it.getLong("joinDeadline")
            val now = SystemClock.elapsedRealtime()
            joinDeadline = restoredDeadline.coerceIn(now, now + 30_000)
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
                var joinAfterRadioUntil by remember { mutableLongStateOf(0L) }
                fun joinSelected(target: String): String {
                    if (pendingJoin == target) {
                        manualJoin = true
                        return "Connecting to $target…"
                    }
                    if (!joinFallback && !suggestionRejected && reconnectProfile(target, currentScans()) != null) {
                        automation.allow(target)
                        val message = requestJoin(target, manual = false)
                        if (pendingJoin == target) {
                            // Keep the original portal hand-off after Android confirms association.
                            manualJoin = true
                            return message
                        }
                    }
                    return requestJoin(target, manual = true)
                }
                fun connect() {
                    refreshRadioState()
                    status = when {
                        !wifiEnabled -> {
                            joinAfterRadioUntil = SystemClock.elapsedRealtime() + 60_000
                            val panelOpened = Build.VERSION.SDK_INT >= 29 &&
                                openFirstAvailable(Intent(Settings.Panel.ACTION_WIFI))
                            if (!panelOpened) joinFallback = true
                            "Turn on Wi-Fi while leaving airplane mode as directed by the crew."
                        }
                        wifi() != null -> "Already connected to Wi-Fi. Use Open Sign-In to open the page."
                        else -> {
                            val nearby = scanTravelNetworks()
                            val target = pendingJoin ?: notificationSsid?.takeIf { it in nearby }
                                ?: nearby.singleOrNull()
                            if (target != null) joinSelected(target)
                            else {
                                requestScan()
                                showNetworkPicker = true
                                "Select the guest Wi-Fi network detected here."
                            }
                        }
                    }
                    notificationSsid = null
                    record(status)
                }
                fun openSignIn() {
                    val network = wifi()
                    status = if (network == null) "Join Wi-Fi first to open its sign-in page."
                    else {
                        manualPortalTarget = null
                        automation.claimPortal(network.networkHandle.toString())
                        detectAirline(connectedSsid)?.let { openAirline(it) } ?: openHotelSignIn()
                    }
                    record(status)
                }
                LaunchedEffect(wifiEnabled, resumed, joinAfterRadioUntil) {
                    if (wifiEnabled && resumed && joinAfterRadioUntil != 0L) {
                        val shouldJoin = SystemClock.elapsedRealtime() <= joinAfterRadioUntil
                        joinAfterRadioUntil = 0L
                        if (shouldJoin) connect()
                    }
                }
                LaunchedEffect(flowMessage) {
                    if (flowMessage.isNotBlank()) { status = flowMessage; record(status) }
                }
                var tick by remember { mutableLongStateOf(0L) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1_000)
                        tick = SystemClock.elapsedRealtime()
                        if (resumed) {
                            refreshRadioState()
                            if (tick - lastScanAt >= 30_000 && discoveryAvailable() && wifiEnabled) {
                                lastScanAt = tick
                                refreshScanResults(requestScan())
                            }
                        }
                    }
                }
                LaunchedEffect(tick, resumed) {
                    if (resumed) connectedRentalCar = rentalCarConnection.connectedName()
                }
                LaunchedEffect(tick, resumed, connectionStatus, connectedSsid, pendingJoin, joinStage,
                    discovered, autoEnabled, setupInteractionInProgress, notificationConnect, manualPortalTarget) {
                    if (!resumed || setupInteractionInProgress || tick < foregroundReadyAt) return@LaunchedEffect
                    val target = pendingJoin
                    if (target != null) {
                        if (joinedTarget(target, connectedSsid, connectionStatus)) {
                            if (manualJoin) manualPortalTarget = target
                            pendingJoin = null
                            joinStage = JoinStage.IDLE
                            joinFallback = false
                            flowMessage = "Joined $target. " + if (connectionStatus == WifiServiceStatus.ONLINE)
                                "Wi-Fi internet is available." else "Checking for sign-in…"
                        } else if (joinStage == JoinStage.SCANNING && currentScans().any {
                                it.ssid == target && it.ageMillis in 0..30_000 }) {
                            flowMessage = requestJoin(target, manualJoin)
                        } else if (joinStage != JoinStage.APPROVAL && tick >= joinDeadline) {
                            pendingJoin = null
                            joinStage = JoinStage.IDLE
                            joinFallback = true
                            flowMessage = "Android has not joined $target. Tap Join Wi-Fi for network approval."
                        }
                    }
                    if (notificationConnect && (notificationSsid in discovered || notificationSsid == connectedSsid)) {
                        notificationConnect = false
                        val selected = notificationSsid
                        notificationSsid = null
                        if (selected != null && !joinedTarget(selected, connectedSsid, connectionStatus)) {
                            flowMessage = requestJoin(selected, manual = true)
                            return@LaunchedEffect
                        } else if (selected != null) {
                            flowMessage = detectAirline(selected)?.let { openAirline(it) } ?: openHotelSignIn()
                            return@LaunchedEffect
                        }
                    }
                    val manualPortal = manualPortalTarget != null && manualPortalTarget == normalizedSsid(connectedSsid)
                    if (connectionStatus == WifiServiceStatus.DISCONNECTED ||
                        (manualPortal && connectionStatus == WifiServiceStatus.ONLINE &&
                            detectAirline(connectedSsid) == null)) manualPortalTarget = null
                    val needsPortal = automaticSignIn(connectionStatus, connectedSsid) ||
                        (manualPortal && connectionStatus == WifiServiceStatus.ONLINE && detectAirline(connectedSsid) != null)
                    if ((autoEnabled || manualPortal) && pendingJoin == null && needsPortal && wifi() != null) {
                        if (manualPortal) manualPortalTarget = null
                        val token = "${wifi()!!.networkHandle}"
                        if (automation.claimPortal(token)) {
                            val airline = detectAirline(connectedSsid)
                            flowMessage = if (airline != null) openAirline(airline) else openHotelSignIn()
                        }
                        return@LaunchedEffect
                    }
                    val candidate = automaticTarget(resumed, autoEnabled, discoveryAvailable() && wifiEnabled &&
                        !suggestionRejected && !joinFallback && !showNetworkPicker && passwordTarget == null, connectionStatus,
                        pendingJoin != null, currentScans(), notificationSsid)
                    if (candidate != null && automation.claimConnection(candidate, tick)) {
                        flowMessage = requestJoin(candidate, manual = false)
                    }
                }
                if (showNetworkPicker) {
                    val choices = currentScans().filter { it.ageMillis in 0..30_000 }.map { it.ssid }.distinct().sorted()
                    AlertDialog(onDismissRequest = { showNetworkPicker = false },
                        title = { Text("Choose guest Wi-Fi") },
                        text = { Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                            if (choices.isEmpty()) Text("Scanning… Wi-Fi and Location must be on.")
                            choices.forEach { target -> TextButton(onClick = {
                                showNetworkPicker = false
                                status = joinSelected(target)
                                record(status)
                            }) { Text(target) } }
                        } },
                        confirmButton = { TextButton(onClick = { requestScan() }) { Text("Refresh") } },
                        dismissButton = { TextButton(onClick = { showNetworkPicker = false }) { Text("Cancel") } })
                }
                passwordTarget?.let { target ->
                    var password by remember(target) { mutableStateOf("") }
                    AlertDialog(onDismissRequest = { passwordTarget = null }, title = { Text("Wi-Fi password") },
                        text = { Column {
                            Text(target)
                            OutlinedTextField(value = password, onValueChange = { password = it },
                                label = { Text("Password from the hotel") }, singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                            if (passwordError.isNotBlank()) Text(passwordError)
                        } },
                        confirmButton = { TextButton(onClick = {
                            if (selectedProfile(target, currentScans(), password) == null) {
                                passwordError = "Check the password and refresh the network scan."
                                requestScan()
                            } else {
                                passwordTarget = null
                                status = requestJoin(target, manual = true, password = password)
                                password = ""
                                record(status)
                            }
                        }) { Text("Connect") } },
                        dismissButton = { TextButton(onClick = { passwordTarget = null }) { Text("Cancel") } })
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Travel Connect", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.secondary)
                        Text("Wi-Fi for flights and hotels", style = MaterialTheme.typography.bodyLarge)
                        Card(modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(connectedSsid ?: discovered.singleOrNull()?.let { "$it found" } ?: "Connection status",
                                    style = MaterialTheme.typography.titleMedium)
                                Text(if (connectionStatus == WifiServiceStatus.DISCONNECTED && discovered.isNotEmpty())
                                    "Ready to connect" else connectionStatus.title(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (connectionStatus == WifiServiceStatus.ONLINE)
                                        MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val airlineLink = detectAirline(connectedSsid)
                        TravelTileGrid(
                            status = connectionStatus,
                            airplaneOn = airplaneModeOn,
                            wifiEnabled = wifiEnabled,
                            connecting = pendingJoin != null,
                            joinedWifiName = (detectAirline(connectedSsid)?.name ?: detectHotel(connectedSsid))
                                ?.let { "$it Wi-Fi" } ?: normalizedSsid(connectedSsid),
                            connectedCarName = connectedRentalCar,
                            onConnect = { connect() },
                            onAirplane = {
                                if (!openFirstAvailable(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
                                        Intent(Settings.ACTION_WIRELESS_SETTINGS))) {
                                    status = "Open Airplane mode from your phone’s Quick Settings."
                                }
                            },
                            canOpenSignIn = wifiEnabled && wifi() != null,
                            onSignIn = { openSignIn() },
                            onRentalCar = {
                                startActivity(Intent(this@MainActivity, RentalCarBluetoothActivity::class.java))
                            },
                        )
                        if (airlineLink != null && browserFailed) TextButton(onClick = {
                            status = openAirline(airlineLink, chooseBrowser = true); record(status)
                        }) { Text("Choose browser") }
                        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                            Text(if (showDiagnostics) "Hide help" else "Connection help")
                        }
                        if (joinFallback) {
                            TextButton(onClick = {
                                pendingJoin = null
                                joinStage = JoinStage.IDLE
                                openRadioSettings(Settings.ACTION_WIFI_SETTINGS)
                            }) { Text("Use Wi-Fi settings") }
                        }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium)
                        Text("TravelConnect ${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showDiagnostics) {
                        Row {
                            Checkbox(checked = autoEnabled, onCheckedChange = {
                                autoEnabled = it
                                setupPreferences.edit().putBoolean("automatic_connection", it).apply()
                            })
                            Text("Automatically connect while this app is open", Modifier.padding(top = 12.dp))
                        }
                        Text("On a flight, follow the crew’s airplane-mode instructions. At a hotel, airplane mode is optional.")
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
                            val report = "TravelConnect ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" + history.joinToString("\n---\n")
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
