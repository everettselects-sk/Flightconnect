package com.flightconnect.app

import org.junit.Assert.*
import org.junit.Test

class TravelWifiFlowTest {
    private val alaska = "AlaskaWiFi.com"
    private val westin = "Westin Guest"

    @Test fun recognizedHotelsRequestExactNetworkAndNeverGuessAPortal() {
        for ((ssid, hotel) in listOf(westin to "Westin", "Marriott Bonvoy" to "Marriott",
            "Marriott_Guest_WiFi" to "Marriott", "Hilton Guest WiFi" to "Hilton", "HHonors" to "Hilton")) {
            val action = connectionAction(WifiServiceStatus.DISCONNECTED, null, listOf(ssid))
            assertEquals(TravelNetworkKind.HOTEL, action.networkKind)
            assertEquals(ConnectionActionKind.CONNECT, action.kind)
            assertEquals(ssid, action.ssid)
            assertEquals("Connect to $hotel Wi-Fi", action.label)
            assertEquals(ConnectDestination.JOIN_NETWORK, connectDestination(true, action))
            assertNull(action.portal)
        }
    }

    @Test fun hotelCaptivePortalUsesAndroidNotNearbyAirlineOrStaleNotification() {
        val action = connectionAction(WifiServiceStatus.SIGN_IN_REQUIRED, "\"Westin_Guest\"", listOf(alaska), alaska)
        assertEquals(TravelNetworkKind.HOTEL, action.networkKind)
        assertEquals(ConnectionActionKind.WIFI_SETTINGS, action.kind)
        assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(true, action))
        assertNull(action.portal)
    }

    @Test fun alaskaConnectJoinsFirstThenOffersItsOfficialPortal() {
        val discovered = connectionAction(WifiServiceStatus.DISCONNECTED, null, listOf(alaska))
        assertEquals(ConnectionActionKind.CONNECT, discovered.kind)
        assertEquals(ConnectDestination.JOIN_NETWORK, connectDestination(true, discovered))
        val waiting = connectionAction(WifiServiceStatus.SIGN_IN_REQUIRED, alaska, listOf(westin))
        assertEquals("https://alaskawifi.com", waiting.portal?.url)
        assertEquals(ConnectDestination.AIRLINE_PORTAL, connectDestination(true, waiting))
        assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(false, waiting))
    }

    @Test fun unknownHotelWorksWithoutABrandMatchOrLocationIdentity() {
        for (ssid in listOf("Grand Hotel guest", null)) {
            val action = connectionAction(WifiServiceStatus.SIGN_IN_REQUIRED, ssid, listOf(alaska), alaska)
            assertEquals(TravelNetworkKind.OTHER, action.networkKind)
            assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(true, action))
            assertNull(action.portal)
        }
    }

    @Test fun mixedNearbyNetworksNeedExplicitChoice() {
        val mixed = listOf(alaska, westin)
        val ambiguous = connectionAction(WifiServiceStatus.DISCONNECTED, null, mixed)
        assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(true, ambiguous))
        val selected = connectionAction(WifiServiceStatus.DISCONNECTED, null, mixed, westin)
        assertEquals(TravelNetworkKind.HOTEL, selected.networkKind)
        assertEquals(westin, selected.ssid)
    }

    @Test fun connectionRemainsAvailableFromAllStatesWithWifiOff() {
        for (status in WifiServiceStatus.entries) {
            val action = connectionAction(status, alaska, listOf(alaska))
            assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(false, action))
        }
    }

    @Test fun hotelAliasesAreHintsNotUrlsOrWildcards() {
        assertEquals("Marriott", detectHotel("MarriottBonvoy"))
        assertEquals("Hilton", detectHotel("HHonors"))
        assertEquals("Hyatt", detectHotel("Hyatt_Guest"))
        assertNull(detectHotel("Westin Guest.evil.example"))
        assertNull(detectHotel("my Westin guest hotspot"))
        assertNull(detectAirline(westin))
    }

    @Test fun nearbyAirlineCannotOpenPortalWhilePhoneIsOnOtherWifi() {
        val action = connectionAction(WifiServiceStatus.ONLINE, "Home Wi-Fi", listOf(alaska), alaska)
        assertEquals(ConnectDestination.WIFI_SETTINGS, connectDestination(true, action))
        assertNull(action.portal)
    }
}
