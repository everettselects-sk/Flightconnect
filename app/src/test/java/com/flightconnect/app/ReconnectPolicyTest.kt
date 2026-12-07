package com.flightconnect.app

import org.junit.Assert.*
import org.junit.Test

class ReconnectPolicyTest {
    private val ssid = "AlaskaWiFi.com"
    private val profile = TravelProfile(ssid, TravelSecurity.OPEN)
    private class Platform : ProfileBackend {
        val retained = mutableSetOf<TravelProfile>()
        var writes = 0
        var allowed = true
        override fun hasPersistentProfile(profile: TravelProfile) = profile in retained
        override fun retain(profile: TravelProfile): Boolean {
            writes++
            if (allowed) retained.add(profile)
            return allowed
        }
    }

    @Test fun explicitReconnectResubmitsTheSameProfileWithoutRemovingIt() {
        val platform = Platform()
        assertTrue(ReconnectProfiles(platform).ensure(profile))
        repeat(5) { assertTrue(ReconnectProfiles(platform).ensure(profile)) }
        assertEquals(6, platform.writes)
        assertEquals(setOf(profile), platform.retained)
    }

    @Test fun retainedProfileCannotMaskARejectedReconnectRequest() {
        val platform = Platform()
        assertTrue(ReconnectProfiles(platform).ensure(profile))
        platform.allowed = false
        assertFalse(ReconnectProfiles(platform).ensure(profile))
        assertEquals(setOf(profile), platform.retained)
        assertEquals(2, platform.writes)
    }

    @Test fun networkResetIsRecoveredWithoutTrustingAnAppSuccessFlag() {
        val platform = Platform()
        val profiles = ReconnectProfiles(platform)
        assertTrue(profiles.ensure(profile))
        platform.retained.clear() // Android network reset, not an app reset.
        assertTrue(profiles.ensure(profile))
        assertEquals(2, platform.writes)
    }

    @Test fun deniedRequestIsNotRememberedAsSuccess() {
        val platform = Platform().apply { allowed = false }
        assertFalse(ReconnectProfiles(platform).ensure(profile))
        assertTrue(platform.retained.isEmpty())
        platform.allowed = true
        assertTrue(ReconnectProfiles(platform).ensure(profile))
    }

    @Test fun staleNotificationCannotCreateAProfileWithoutAFreshMatchingScan() {
        assertNull(reconnectProfile(ssid, emptyList()))
        assertNull(reconnectProfile(ssid, listOf(TravelScan(ssid, "[ESS]", 30_001))))
        assertNull(reconnectProfile(ssid, listOf(TravelScan(ssid, "[ESS]", -1))))
        assertNull(reconnectProfile(ssid, listOf(TravelScan("Other", "[ESS]", 0))))
        assertEquals(profile, reconnectProfile(ssid, listOf(TravelScan(ssid, "[ESS]", 0))))
    }

    @Test fun sameSsidAtSeveralAccessPointsSharesOneProfile() {
        assertEquals(profile, reconnectProfile(ssid, List(3) { TravelScan(ssid, "[ESS]", 500) }))
    }

    @Test fun protectedOrConflictingNetworksNeverDowngradeToOpen() {
        for (capabilities in listOf("[WPA2-PSK-CCMP][ESS]", "[WEP][ESS]", "[RSN-EAP-CCMP][ESS]", "[OWE_TRANSITION][ESS]", "[UNKNOWN][ESS]", "")) {
            assertNull(reconnectProfile(ssid, listOf(TravelScan(ssid, capabilities, 0))))
            assertNull(reconnectProfile(ssid, listOf(TravelScan(ssid, "[ESS]", 0), TravelScan(ssid, capabilities, 0))))
        }
        val owe = TravelScan(ssid, "[RSN-OWE-CCMP][MFPC][ESS]", 0)
        assertEquals(TravelProfile(ssid, TravelSecurity.OWE), reconnectProfile(ssid, listOf(owe)))
        assertNull(reconnectProfile(ssid, listOf(owe, TravelScan(ssid, "[ESS]", 0))))
    }

    @Test fun wrongNetworkCellularAndPendingStatesDoNotAuthorizePortalLaunch() {
        for (state in WifiServiceStatus.entries) {
            assertFalse(joinedTarget(ssid, "Home", state))
            assertFalse(joinedTarget(ssid, null, state))
        }
        assertFalse(joinedTarget(ssid, ssid, WifiServiceStatus.DISCONNECTED))
        assertFalse(joinedTarget(ssid, ssid, WifiServiceStatus.CHECKING))
        assertTrue(joinedTarget(ssid, "\"$ssid\"", WifiServiceStatus.SIGN_IN_REQUIRED))
        assertTrue(joinedTarget(ssid, ssid, WifiServiceStatus.ONLINE))
    }
}
