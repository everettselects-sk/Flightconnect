package com.flightconnect.app

/** A profile is keyed by SSID and security, never by access-point BSSID. */
enum class TravelSecurity { OPEN, OWE, WPA2, WPA3 }
data class TravelProfile(val ssid: String, val security: TravelSecurity, val password: String? = null) {
    override fun toString() = "TravelProfile(ssid=$ssid, security=$security, password=[redacted])"
}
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
        backend.hasPersistentProfile(profile) || backend.retain(profile)
}

/** API acceptance is pending, never proof of association or authorization. */
fun joinedTarget(target: String, actualSsid: String?, status: WifiServiceStatus): Boolean =
    target == normalizedSsid(actualSsid) && status in setOf(
        WifiServiceStatus.WAITING_FOR_INTERNET, WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.ONLINE)

/** Only an explicit selection may use an unfamiliar network or supplied password. */
fun selectedProfile(target: String, scans: List<TravelScan>, password: String? = null): TravelProfile? {
    if (target.toByteArray(Charsets.UTF_8).size !in 1..32) return null
    val matches = scans.filter { it.ssid == target && it.ageMillis in 0..30_000 }
    if (matches.isEmpty()) return null
    val security = matches.map { scan ->
        val tokens = Regex("\\[([^]]+)\\]").findAll(scan.capabilities).map { it.groupValues[1] }.toList()
        when {
            tokens.isEmpty() -> null
            tokens.all { it in setOf("ESS", "WPS") } && "ESS" in tokens -> TravelSecurity.OPEN
            tokens.any { it == "RSN-OWE-CCMP" } &&
                tokens.all { it in setOf("ESS", "RSN-OWE-CCMP", "MFPC", "MFPR") } -> TravelSecurity.OWE
            tokens.any { "EAP" in it || "WEP" in it || "OWE_TRANSITION" in it } -> null
            tokens.any { "SAE" in it } && tokens.all {
                it == "ESS" || it == "WPS" || it == "MFPC" || it == "MFPR" ||
                    it.matches(Regex("(?:WPA2|RSN)-(?:PSK|SAE|PSK[+]SAE|SAE[+]PSK)-[A-Z0-9+_-]+"))
            } -> TravelSecurity.WPA3
            tokens.any { "PSK" in it } && tokens.all {
                it == "ESS" || it == "WPS" || it == "MFPC" || it == "MFPR" ||
                    it.matches(Regex("(?:WPA2|RSN)-PSK-[A-Z0-9+_-]+"))
            } -> TravelSecurity.WPA2
            else -> null
        }
    }.distinct().singleOrNull() ?: return null
    if (security in setOf(TravelSecurity.WPA2, TravelSecurity.WPA3)) {
        val minimum = if (security == TravelSecurity.WPA2) 8 else 1
        if (password == null || password.length !in minimum..63 || password.any { it.code !in 32..126 }) return null
    }
    return TravelProfile(target, security, password.takeIf { security in setOf(TravelSecurity.WPA2, TravelSecurity.WPA3) })
}

fun needsNetworkPassword(target: String, scans: List<TravelScan>): Boolean =
    selectedProfile(target, scans, "12345678")?.security in setOf(TravelSecurity.WPA2, TravelSecurity.WPA3)
