package com.flightconnect.app

/** Foreground automation is separate from an explicit request to open a sign-in page. */
class TravelAutomation {
    private val requests = mutableMapOf<String, Long>()
    private val opened = mutableSetOf<String>()
    private val suppressed = mutableSetOf<String>()
    fun suppress(ssid: String) { suppressed.add(ssid) }
    fun allow(ssid: String) { suppressed.remove(ssid) }
    fun savedSuppressed(): Array<String> = suppressed.toTypedArray()
    fun restoreSuppressed(targets: Array<String>) { suppressed.addAll(targets) }

    fun claimConnection(ssid: String, now: Long): Boolean {
        if (ssid in suppressed) return false
        val last = requests[ssid]
        if (last != null && now >= last && now - last < 60_000) return false
        requests[ssid] = now
        return true
    }

    fun claimPortal(network: String): Boolean = opened.add(network)
    fun releasePortal(network: String) { opened.remove(network) }
    fun savedRequests(): Map<String, Long> = requests.toMap()
    fun savedPortals(): Array<String> = opened.toTypedArray()
    fun restore(requests: Map<String, Long>, portals: Array<String>) {
        this.requests.putAll(requests)
        opened.addAll(portals)
    }
}

fun automaticTarget(
    foreground: Boolean, enabled: Boolean, ready: Boolean, status: WifiServiceStatus,
    pending: Boolean, scans: List<TravelScan>, notification: String? = null,
): String? {
    if (!foreground || !enabled || !ready || pending || status != WifiServiceStatus.DISCONNECTED) return null
    val candidates = scans.filter { it.ageMillis in 0..30_000 && isTravelWifiCandidate(it.ssid) }
        .map { it.ssid }.distinct()
    val target = notification?.takeIf { it in candidates } ?: candidates.singleOrNull() ?: return null
    // Automatic joining never guesses a password or chooses an unknown network.
    return target.takeIf { reconnectProfile(it, scans) != null }
}

fun manualPortal(
    status: WifiServiceStatus, connectedSsid: String?, nearby: List<String>, pending: String?,
): AirlinePortal? {
    detectAirline(connectedSsid)?.let { return it }
    if (status == WifiServiceStatus.MULTIPLE_NETWORKS) return null
    // This is an explicit, labeled browser link, never proof of association.
    detectAirline(pending)?.let { return it }
    return nearby.mapNotNull(::detectAirline).distinct().singleOrNull()
}

fun automaticSignIn(status: WifiServiceStatus, ssid: String?): Boolean =
    status == WifiServiceStatus.SIGN_IN_REQUIRED ||
        (status == WifiServiceStatus.WAITING_FOR_INTERNET &&
            (detectAirline(ssid) != null || detectHotel(ssid) != null))

enum class JoinStage { IDLE, SCANNING, AUTOJOIN, APPROVAL, ASSOCIATING }

fun acceptedNetworkConfirmation(accepted: Boolean, codes: List<Int>?): Boolean =
    accepted && codes?.singleOrNull() in setOf(0, 2) // Android SUCCESS / ALREADY_EXISTS.

/** The same box changes from joining to sign-in; the user never needs a small portal link. */
fun primaryWifiPortal(portal: AirlinePortal?, associated: Boolean, failedJoin: Boolean): AirlinePortal? =
    portal.takeIf { associated || failedJoin }
