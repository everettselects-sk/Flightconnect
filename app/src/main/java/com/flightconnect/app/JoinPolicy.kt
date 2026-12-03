package com.flightconnect.app

enum class JoinSecurity { OPEN, ENHANCED_OPEN, UNSUPPORTED }
fun joinSecurity(capabilities: String): JoinSecurity {
    val caps = capabilities.uppercase(java.util.Locale.ROOT)
    return when {
        "PSK" in caps || "EAP" in caps || "WEP" in caps || "SAE" in caps ||
            "WAPI" in caps || "DPP" in caps || "IBSS" in caps -> JoinSecurity.UNSUPPORTED
        "OWE" in caps -> JoinSecurity.ENHANCED_OPEN
        "RSN" in caps || "WPA" in caps -> JoinSecurity.UNSUPPORTED
        "[ESS]" in caps -> JoinSecurity.OPEN
        else -> JoinSecurity.UNSUPPORTED
    }
}
data class JoinCandidate(val ssid: String, val security: JoinSecurity, val timestampMillis: Long)
const val SCAN_MAX_AGE_MS = 30_000L
fun freshCandidates(candidates: List<JoinCandidate>, now: Long): List<JoinCandidate> =
    candidates.filter { it.ssid.isNotBlank() && now - it.timestampMillis in 0..SCAN_MAX_AGE_MS }
        .groupBy { it.ssid }.map { (_, entries) ->
            // Do not silently downgrade a name advertised with conflicting security.
            entries.maxBy { it.timestampMillis }.let {
                if (entries.map { e -> e.security }.distinct().size > 1)
                    it.copy(security = JoinSecurity.UNSUPPORTED) else it
            }
        }
fun confirmedTarget(target: String?, ssid: String?, status: WifiServiceStatus): Boolean =
    target != null && target == normalizedSsid(ssid) && status in setOf(
        WifiServiceStatus.CHECKING, WifiServiceStatus.WAITING_FOR_INTERNET,
        WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.ONLINE)
