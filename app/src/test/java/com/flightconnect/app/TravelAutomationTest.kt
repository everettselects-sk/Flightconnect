package com.flightconnect.app

import org.junit.Assert.*
import org.junit.Test

class TravelAutomationTest {
    private val alaska = "Free WiFi at AlaskaWiFi.com"
    private val hotel = "MarriottBonvoy"
    private fun target(scans: List<TravelScan>, state: WifiServiceStatus = WifiServiceStatus.DISCONNECTED,
        foreground: Boolean = true, enabled: Boolean = true, ready: Boolean = true, pending: Boolean = false,
        notification: String? = null) = automaticTarget(foreground, enabled, ready, state, pending, scans, notification)

    @Test fun appOpenAutomaticallyRequestsSingleFreshAirlineOrHotel() {
        for (ssid in listOf(alaska, hotel, "Hilton Honors", "Westin Guest")) {
            assertEquals(ssid, target(listOf(TravelScan(ssid, "[ESS]", 0))))
        }
    }
    @Test fun staleMissingConflictingAndPasswordNetworksNeverAutojoin() {
        assertNull(target(emptyList()))
        assertNull(target(listOf(TravelScan(alaska, "[ESS]", 30_001))))
        assertNull(target(listOf(TravelScan(alaska, "[ESS]", 0), TravelScan(alaska, "[RSN-PSK-CCMP][ESS]", 0))))
        assertNull(target(listOf(TravelScan(hotel, "[RSN-PSK-CCMP][ESS]", 0))))
        assertNull(target(listOf(TravelScan("Unknown guest", "[ESS]", 0))))
    }
    @Test fun noBackgroundPermissionOverlapOrWrongNetworkSwitch() {
        val scans = listOf(TravelScan(alaska, "[ESS]", 0))
        assertNull(target(scans, foreground = false))
        assertNull(target(scans, enabled = false))
        assertNull(target(scans, ready = false))
        assertNull(target(scans, pending = true))
        for (state in WifiServiceStatus.entries.filter { it != WifiServiceStatus.DISCONNECTED }) {
            assertNull(target(scans, state))
        }
    }
    @Test fun freshNotificationSelectsExactTargetButStaleNotificationCannotForceIt() {
        val scans = listOf(TravelScan(alaska, "[ESS]", 0), TravelScan(hotel, "[ESS]", 0))
        assertNull(target(scans))
        assertEquals(hotel, target(scans, notification = hotel))
        assertNull(target(scans, notification = "Missing"))
    }
    @Test fun manualAirlineLinkSurvivesDisconnectedPendingCheckingAndOnlineStates() {
        for (state in listOf(WifiServiceStatus.DISCONNECTED, WifiServiceStatus.CHECKING,
            WifiServiceStatus.WAITING_FOR_INTERNET, WifiServiceStatus.ONLINE, WifiServiceStatus.UNAVAILABLE)) {
            assertEquals("Alaska", manualPortal(state, null, listOf(alaska), alaska)?.name)
        }
        assertEquals("Delta", manualPortal(WifiServiceStatus.ONLINE, "DeltaWiFi.com", listOf(alaska), alaska)?.name)
        assertNull(manualPortal(WifiServiceStatus.DISCONNECTED, null, listOf(alaska, "DeltaWiFi.com"), null))
        assertNull(manualPortal(WifiServiceStatus.MULTIPLE_NETWORKS, null, listOf(alaska), null))
    }
    @Test fun automaticSignInWaitsForAssociationAndNeverClaimsNearbyNetworkConnected() {
        for (state in listOf(WifiServiceStatus.DISCONNECTED, WifiServiceStatus.CHECKING,
            WifiServiceStatus.ONLINE, WifiServiceStatus.MULTIPLE_NETWORKS, WifiServiceStatus.UNAVAILABLE)) {
            assertFalse(automaticSignIn(state, alaska))
        }
        assertTrue(automaticSignIn(WifiServiceStatus.WAITING_FOR_INTERNET, alaska))
        assertTrue(automaticSignIn(WifiServiceStatus.WAITING_FOR_INTERNET, hotel))
        assertTrue(automaticSignIn(WifiServiceStatus.SIGN_IN_REQUIRED, null))
        assertFalse(automaticSignIn(WifiServiceStatus.WAITING_FOR_INTERNET, "Home Wi-Fi"))
    }
    @Test fun retriesHaveCooldownAndRecreationCannotReopenBrowserLoop() {
        val session = TravelAutomation()
        assertTrue(session.claimConnection(alaska, 100_000))
        assertFalse(session.claimConnection(alaska, 100_001))
        assertTrue(session.claimPortal("network-1"))
        val recreated = TravelAutomation().apply { restore(session.savedRequests(), session.savedPortals()) }
        assertFalse(recreated.claimConnection(alaska, 130_000))
        assertFalse(recreated.claimPortal("network-1"))
        assertTrue(recreated.claimConnection(alaska, 160_000))
        assertTrue(recreated.claimPortal("network-2"))
        assertTrue(recreated.claimConnection(alaska, 1_000)) // elapsed clock reset after a reboot.
    }
    @Test fun rejectedNetworkApprovalSuppressesAutoUntilAnotherExplicitAttempt() {
        val session = TravelAutomation()
        session.suppress(alaska)
        assertFalse(session.claimConnection(alaska, 999_000))
        val recreated = TravelAutomation().apply { restoreSuppressed(session.savedSuppressed()) }
        assertFalse(recreated.claimConnection(alaska, 999_000))
        recreated.allow(alaska)
        assertTrue(recreated.claimConnection(alaska, 999_000))
        assertFalse(acceptedNetworkConfirmation(false, listOf(0)))
        assertFalse(acceptedNetworkConfirmation(true, null))
        assertFalse(acceptedNetworkConfirmation(true, listOf(1)))
        assertFalse(acceptedNetworkConfirmation(true, listOf(0, 0)))
        assertTrue(acceptedNetworkConfirmation(true, listOf(0)))
        assertTrue(acceptedNetworkConfirmation(true, listOf(2)))
    }
    @Test fun explicitHotelSelectionSupportsOpenAndPasswordGuestNetworksWithoutLoggingPassword() {
        val open = listOf(TravelScan("Local Hotel Guest", "[ESS]", 0))
        assertNotNull(selectedProfile("Local Hotel Guest", open))
        assertNull(reconnectProfile("Local Hotel Guest", open))
        val secure = listOf(TravelScan(hotel, "[RSN-PSK-CCMP][ESS]", 0))
        assertTrue(needsNetworkPassword(hotel, secure))
        assertNull(selectedProfile(hotel, secure))
        assertNull(selectedProfile(hotel, secure, "short"))
        val profile = selectedProfile(hotel, secure, "HotelPass123")!!
        assertEquals(TravelSecurity.WPA2, profile.security)
        assertFalse(profile.toString().contains("HotelPass123"))
        assertNull(selectedProfile(hotel, secure.map { it.copy(ageMillis = 30_001) }, "HotelPass123"))
        assertNull(selectedProfile(hotel, secure + TravelScan(hotel, "[ESS]", 0), "HotelPass123"))
        assertNull(selectedProfile(hotel, listOf(TravelScan(hotel, "[RSN-EAP-CCMP][ESS]", 0)), "HotelPass123"))
        assertEquals(TravelSecurity.WPA3, selectedProfile(hotel,
            listOf(TravelScan(hotel, "[RSN-SAE-CCMP][MFPC][ESS]", 0)), "HotelPass123")?.security)
    }
}
