package com.flightconnect.app

import java.util.Locale

data class AirlinePortal(val name: String, val url: String)

fun normalizedSsid(raw: String?): String? = raw?.trim()?.removeSurrounding("\"")
    ?.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }

/** Exact known names only. Never treat an SSID as a URL or a proof of network authenticity. */
fun detectAirline(ssid: String?): AirlinePortal? = when (normalizedSsid(ssid)?.lowercase(Locale.ROOT)) {
    "alaskawifi.com", "free wifi at alaskawifi.com" -> AirlinePortal("Alaska", "https://alaskawifi.com")
    "deltawifi.com" -> AirlinePortal("Delta", "https://deltawifi.com")
    "aainflight.com", "aa-inflight" -> AirlinePortal("American", "https://aainflight.com")
    "southwestwifi" -> AirlinePortal("Southwest", "https://southwestwifi.com")
    else -> null
}

fun isAircraftWifiCandidate(ssid: String): Boolean = detectAirline(ssid) != null ||
    normalizedSsid(ssid)?.lowercase(Locale.ROOT) in setOf("gogoinflight", "wifi-onboard")

/** Name hints are only for labels and choices; hotel sign-in is always handled by Android. */
fun detectHotel(ssid: String?): String? = when (
    normalizedSsid(ssid)?.lowercase(Locale.ROOT)?.replace(Regex("[ _-]+"), "")
) {
    "westinguest", "westinguestwifi", "westinwifi" -> "Westin"
    "marriottbonvoy", "marriottbonvoyguest", "marriottguest", "marriottguestwifi", "marriottwifi" -> "Marriott"
    "hiltonhonors", "hhonors", "hiltonguest", "hiltonguestwifi", "hiltonwifi" -> "Hilton"
    "hyattguest", "hyattguestwifi" -> "Hyatt"
    else -> null
}

fun isTravelWifiCandidate(ssid: String): Boolean = isAircraftWifiCandidate(ssid) || detectHotel(ssid) != null

enum class TravelNetworkKind { AIRLINE, HOTEL, OTHER }
enum class ConnectionActionKind { CONNECT, OPEN_PORTAL, WIFI_SETTINGS }

enum class ConnectDestination { JOIN_NETWORK, WIFI_SETTINGS, AIRLINE_PORTAL }

/** Airplane mode is a separate shortcut, never an input or prerequisite for Connect. */
fun connectDestination(wifiEnabled: Boolean, action: ConnectionAction): ConnectDestination =
    if (wifiEnabled && action.kind == ConnectionActionKind.OPEN_PORTAL && action.portal != null)
        ConnectDestination.AIRLINE_PORTAL
    else if (wifiEnabled && action.kind == ConnectionActionKind.CONNECT && action.ssid != null)
        ConnectDestination.JOIN_NETWORK
    else ConnectDestination.WIFI_SETTINGS

data class ConnectionAction(
    val kind: ConnectionActionKind,
    val label: String,
    val ssid: String? = null,
    val portal: AirlinePortal? = null,
    val networkKind: TravelNetworkKind = TravelNetworkKind.OTHER,
)

fun connectionAction(
    status: WifiServiceStatus,
    connectedSsid: String?,
    nearbySsids: List<String>,
    notificationSsid: String? = null,
): ConnectionAction {
    val connected = status in setOf(WifiServiceStatus.CHECKING, WifiServiceStatus.WAITING_FOR_INTERNET,
        WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.ONLINE)
    if (connected) {
        if (status == WifiServiceStatus.ONLINE) return ConnectionAction(
            ConnectionActionKind.WIFI_SETTINGS, "Choose another network")
        val portal = detectAirline(connectedSsid)
        if (portal != null) return ConnectionAction(ConnectionActionKind.OPEN_PORTAL,
            "Open ${portal.name} Wi-Fi site", portal = portal, networkKind = TravelNetworkKind.AIRLINE)
        val hotel = detectHotel(connectedSsid)
        val kind = when {
            hotel != null -> TravelNetworkKind.HOTEL
            connectedSsid != null && isAircraftWifiCandidate(connectedSsid) -> TravelNetworkKind.AIRLINE
            else -> TravelNetworkKind.OTHER
        }
        // No guessed hotel URLs or credentials. Android handles captive sign-in.
        return ConnectionAction(ConnectionActionKind.WIFI_SETTINGS,
            if (status == WifiServiceStatus.SIGN_IN_REQUIRED) "Open Wi-Fi sign-in settings" else "Connect to Wi-Fi",
            networkKind = kind)
    }
    if (status == WifiServiceStatus.DISCONNECTED) {
        val candidates = nearbySsids.filter(::isTravelWifiCandidate).distinct()
        // Honor a tapped notification only while that exact network is still in the current scan.
        val target = if (notificationSsid != null) notificationSsid.takeIf { it in candidates }
            else candidates.singleOrNull()
        if (target != null) {
            val hotel = detectHotel(target)
            return ConnectionAction(ConnectionActionKind.CONNECT,
                "Connect to ${detectAirline(target)?.name ?: hotel ?: target} Wi-Fi", ssid = target,
                networkKind = if (hotel != null) TravelNetworkKind.HOTEL else TravelNetworkKind.AIRLINE)
        }
    }
    return ConnectionAction(ConnectionActionKind.WIFI_SETTINGS, "Connect to Wi-Fi")
}
