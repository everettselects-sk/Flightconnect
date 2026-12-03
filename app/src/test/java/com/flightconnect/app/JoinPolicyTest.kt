package com.flightconnect.app

import org.junit.Assert.*
import org.junit.Test

class JoinPolicyTest {
    @Test fun credentialNetworksAreNeverRequestedAsOpen() {
        listOf("[WPA2-PSK-CCMP][ESS]", "[WPA3-SAE-CCMP][ESS]", "[RSN-EAP][ESS]",
            "[WEP][ESS]", "[WAPI][ESS]", "[DPP][ESS]", "[IBSS]", "", "[RSN][ESS]").forEach {
            assertEquals(it, JoinSecurity.UNSUPPORTED, joinSecurity(it))
        }
        assertEquals(JoinSecurity.OPEN, joinSecurity("[ESS][WPS]"))
        assertEquals(JoinSecurity.ENHANCED_OPEN, joinSecurity("[RSN-OWE-CCMP][ESS]"))
        assertEquals(JoinSecurity.ENHANCED_OPEN, joinSecurity("[OWE_TRANSITION][ESS]"))
    }
    @Test fun staleAndFutureScansCannotAuthorizeJoining() {
        val scans = listOf(
            JoinCandidate("old", JoinSecurity.OPEN, 0),
            JoinCandidate("future", JoinSecurity.OPEN, 40_001),
            JoinCandidate("recent", JoinSecurity.OPEN, 39_000))
        assertEquals(listOf("recent"), freshCandidates(scans, 40_000).map { it.ssid })
    }
    @Test fun conflictingSecurityMustNotDowngradeToOpen() {
        val scans = listOf(JoinCandidate("Guest", JoinSecurity.OPEN, 900),
            JoinCandidate("Guest", JoinSecurity.UNSUPPORTED, 800))
        assertEquals(JoinSecurity.UNSUPPORTED, freshCandidates(scans, 1000).single().security)
    }
    @Test fun exactAssociationRequiredAndCellularCannotCompleteJoin() {
        assertFalse(confirmedTarget("Guest", "Other", WifiServiceStatus.ONLINE))
        assertFalse(confirmedTarget("Guest", "Guest", WifiServiceStatus.DISCONNECTED))
        assertFalse(confirmedTarget("Guest", null, WifiServiceStatus.ONLINE))
        assertFalse(confirmedTarget("Guest", "guest", WifiServiceStatus.ONLINE))
        assertFalse(confirmedTarget("Guest", "Guest", WifiServiceStatus.MULTIPLE_NETWORKS))
        assertTrue(confirmedTarget("Guest", "\"Guest\"", WifiServiceStatus.SIGN_IN_REQUIRED))
    }
    @Test fun staleNotificationCannotSelectADifferentNearbyNetwork() {
        val action = connectionAction(WifiServiceStatus.DISCONNECTED, null,
            listOf("Hilton Guest WiFi"), "AlaskaWiFi.com")
        assertNull(action.ssid)
        assertEquals(ConnectionActionKind.WIFI_SETTINGS, action.kind)
    }
    @Test fun authenticatedAirlineDoesNotForceAnotherLogin() {
        val action = connectionAction(WifiServiceStatus.ONLINE, "AlaskaWiFi.com", emptyList())
        assertNull(action.portal)
        assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(true, action))
    }
}
