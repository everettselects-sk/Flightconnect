package com.flightconnect.app

/** A profile is keyed by SSID and security, never by access-point BSSID. */
enum class TravelSecurity { OPEN, OWE }
data class TravelProfile(val ssid: String, val security: TravelSecurity)
data class TravelScan(val ssid: String, val capabilities: String, val ageMillis: Long)

fun reconnectProfile(target: String, scans: List<TravelScan>): TravelProfile? {
    if (!isTravelWifiCandidate(target) || target.toByteArray(Charsets.UTF_8).size !in 1..32) return null
    val matches = scans.filter { it.ssid == target && it.ageMillis in 0..30_000 }
    if (matches.isEmpty()) return null
    val security = matches.map { scan ->
        val tokens = Regex("\\[([^]]+)\\]").findAll(scan.capabilities).map { it.groupValues[1] }.toList()
        when {
            tokens.isEmpty() -> null
            tokens.all { it in setOf("ESS", "WPS") } && "ESS" in tokens -> TravelSecurity.OPEN
            tokens.any { it == "RSN-OWE-CCMP" } &&
                tokens.all { it in setOf("ESS", "RSN-OWE-CCMP", "MFPC", "MFPR") } -> TravelSecurity.OWE
            else -> null // Passwords, enterprise, unknown and mixed security need explicit user setup.
        }
    }
    val unique = security.distinct()
    return unique.singleOrNull()?.let { TravelProfile(target, it) }
}

interface ProfileBackend {
    fun hasPersistentProfile(profile: TravelProfile): Boolean
    /** Add or update in place. Never remove a profile to retry. */
    fun retain(profile: TravelProfile): Boolean
}

class ReconnectProfiles(private val backend: ProfileBackend) {
    fun ensure(profile: TravelProfile): Boolean =
        // An existing profile proves storage, not that a connection request was made.
        // Resubmit in place on every explicit Connect tap, as the working 0.9 path did.
        backend.retain(profile)
}

/** API acceptance is pending, never proof of association or authorization. */
fun joinedTarget(target: String, actualSsid: String?, status: WifiServiceStatus): Boolean =
    target == normalizedSsid(actualSsid) && status in setOf(
        WifiServiceStatus.WAITING_FOR_INTERNET, WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.ONLINE)
