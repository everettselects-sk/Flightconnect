package com.flightconnect.app

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.net.Network
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val prepare = TestRule { base: Statement, _: Description -> object : Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
            shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
            app.getSystemService(WifiManager::class.java).isWifiEnabled = true
            app.getSharedPreferences("startup_permissions", Context.MODE_PRIVATE).edit()
                .putBoolean("notifications_requested", true).putBoolean("automatic_connection", false).apply()
            base.evaluate()
        }
    } }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(prepare).around(compose)

    @Suppress("UNCHECKED_CAST")
    private fun <T> state(name: String, value: T) {
        val field = MainActivity::class.java.getDeclaredField(name + "\$delegate").apply { isAccessible = true }
        (field.get(compose.activity) as MutableState<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun joinedAlaska(status: WifiServiceStatus) {
        val field = MainActivity::class.java.getDeclaredField("connectionMonitor\$delegate").apply { isAccessible = true }
        val monitor = (field.get(compose.activity) as Lazy<WifiConnectionMonitor>).value
        val trackerField = WifiConnectionMonitor::class.java.getDeclaredField("tracker").apply { isAccessible = true }
        val tracker = trackerField.get(monitor) as WifiConnectionTracker<Network>
        tracker.capabilities(org.robolectric.shadows.ShadowNetwork.newInstance(123), WifiObservation(status == WifiServiceStatus.ONLINE,
            status == WifiServiceStatus.SIGN_IN_REQUIRED, "AlaskaWiFi.com"))
        state("connectedSsid", "AlaskaWiFi.com")
        state("connectionStatus", status)
    }

    @Test fun homeShowsSeparateJoinAndPurpleSignInAboveBluetoothAndAirplaneMode() {
        compose.onAllNodesWithText("Join Wi-Fi").assertCountEquals(1)
        compose.onAllNodesWithText("Open Sign-In").assertCountEquals(1)
        compose.onAllNodesWithText("Use Wi-Fi settings").assertCountEquals(0)
        compose.onNodeWithText("TravelConnect 1.8 · Build 32").assertExists()
        compose.onNodeWithText("Rental Car Bluetooth").performScrollTo()
        val wifi = compose.onNodeWithText("Join Wi-Fi").getUnclippedBoundsInRoot()
        val airplane = compose.onNodeWithText("Airplane Mode").getUnclippedBoundsInRoot()
        val car = compose.onNodeWithText("Rental Car Bluetooth").getUnclippedBoundsInRoot()
        assertEquals(car.top.value, airplane.top.value, 1f)
        assertTrue(car.top > wifi.top)
        val signIn = compose.onNodeWithText("Open Sign-In").getUnclippedBoundsInRoot()
        assertEquals(wifi.top.value, signIn.top.value, 1f)
        assertTrue(wifi.left < signIn.left)
        assertEquals((wifi.right - wifi.left).value, (car.right - car.left).value, 1f)
        assertEquals((car.right - car.left).value, (car.bottom - car.top).value, 1f)
    }

    @Test fun rentalCarButtonOpensTheSeparateInAppScreen() {
        compose.onNodeWithText("Rental Car Bluetooth").performScrollTo().performClick()
        val launched = shadowOf(compose.activity).nextStartedActivity
        assertEquals(RentalCarBluetoothActivity::class.java.name, launched.component?.className)
    }

    @Test fun onlineWifiSquareShowsConnectionWithoutReopeningThePortal() {
        compose.runOnIdle { joinedAlaska(WifiServiceStatus.ONLINE) }
        compose.onNodeWithText("Connected to Alaska Wi-Fi").performClick()
        compose.onNodeWithText("Already connected to Wi-Fi. Use Open Sign-In to open the page.").performScrollTo().assertExists()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun connectedBluetoothCarReplacesTheIdleTileRatherThanAddingOne() {
        compose.runOnIdle {
            state("resumed", false)
            state("connectedRentalCar", "Toyota")
        }
        compose.onAllNodesWithText("Rental Car Bluetooth").assertCountEquals(0)
        compose.onNodeWithText("Connected to Toyota").performScrollTo().performClick()
        assertEquals(RentalCarBluetoothActivity::class.java.name,
            shadowOf(compose.activity).nextStartedActivity.component?.className)
    }

    @Test fun dedicatedSignInOpensAirlinePageEvenWhenAndroidReportsInternet() {
        compose.runOnIdle { joinedAlaska(WifiServiceStatus.ONLINE) }
        compose.onNodeWithText("Open Sign-In").performClick()
        assertEquals("https://alaskawifi.com", shadowOf(compose.activity).nextStartedActivity.dataString)
    }

    @Test fun manualJoinOpensPortalOnceEvenWhenAutomaticConnectionIsOff() {
        compose.runOnIdle {
            joinedAlaska(WifiServiceStatus.WAITING_FOR_INTERNET)
            state("autoEnabled", false)
            state("resumed", true)
            state("pendingJoin", "AlaskaWiFi.com")
            MainActivity::class.java.getDeclaredField("manualJoin").apply { isAccessible = true }.setBoolean(compose.activity, true)
            MainActivity::class.java.getDeclaredField("foregroundReadyAt").apply { isAccessible = true }.setLong(compose.activity, 0L)
        }
        compose.waitForIdle()
        val app = shadowOf(compose.activity)
        assertEquals("https://alaskawifi.com", app.nextStartedActivity.dataString)
        compose.runOnIdle { state("resumed", false) }
        compose.runOnIdle { state("resumed", true) }
        compose.waitForIdle()
        assertNull(app.nextStartedActivity)
    }

    @Test fun joinWifiUsesNetworkSuggestionBeforeAnySettingsOrApprovalScreen() {
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(WifiManager::class.java)
            shadowOf(manager).setScanResults(listOf(ScanResult().apply {
                SSID = "AlaskaWiFi.com"; capabilities = "[ESS]"; timestamp = SystemClock.elapsedRealtime() * 1000
            }))
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
        }
        compose.onNodeWithText("Join Wi-Fi").assertIsEnabled().performClick()
        val manager = compose.activity.getSystemService(WifiManager::class.java)
        assertEquals("AlaskaWiFi.com", manager.networkSuggestions.single().ssid)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun joinWifiAlsoRequestsTheDetectedHotelNetwork() {
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(WifiManager::class.java)
            shadowOf(manager).setScanResults(listOf(ScanResult().apply {
                SSID = "Westin Guest"; capabilities = "[ESS]"; timestamp = SystemClock.elapsedRealtime() * 1000
            }))
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
        }
        compose.onNodeWithText("Join Wi-Fi").performClick()
        val manager = compose.activity.getSystemService(WifiManager::class.java)
        assertEquals("Westin Guest", manager.networkSuggestions.single().ssid)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun retryUsesApprovalForExactNetworkRatherThanWifiSettings() {
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(WifiManager::class.java)
            shadowOf(manager).setScanResults(listOf(ScanResult().apply {
                SSID = "AlaskaWiFi.com"; capabilities = "[ESS]"; timestamp = SystemClock.elapsedRealtime() * 1000
            }))
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
            state("joinFallback", true)
        }
        compose.onNodeWithText("Join Wi-Fi").performClick()
        assertEquals(Settings.ACTION_WIFI_ADD_NETWORKS, shadowOf(compose.activity).nextStartedActivityForResult.intent.action)
    }

    @Test fun readyForegroundAppWithOneFreshNetworkActuallySubmitsAutomaticConnection() {
        val manager = compose.activity.getSystemService(WifiManager::class.java)
        compose.runOnIdle {
            shadowOf(manager).setScanResults(listOf(ScanResult().apply {
                SSID = "AlaskaWiFi.com"; capabilities = "[ESS]"; timestamp = SystemClock.elapsedRealtime() * 1000
            }))
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
            state("autoEnabled", true)
            state("resumed", true)
            MainActivity::class.java.getDeclaredField("foregroundReadyAt").apply { isAccessible = true }.setLong(compose.activity, 0L)
            state("discovered", listOf("AlaskaWiFi.com"))
        }
        compose.waitForIdle()
        val diagnosis = MainActivity::class.java.getDeclaredMethod("diagnosis").apply { isAccessible = true }.invoke(compose.activity)
        assertEquals("$diagnosis", 1, manager.networkSuggestions.size)
        assertEquals("AlaskaWiFi.com", manager.networkSuggestions.single().ssid)
        assertEquals(android.net.wifi.WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT,
            manager.networkSuggestions.single().macRandomizationSetting)
    }

    @Test fun confirmedAirlineAssociationAutomaticallyOpensPortalOnceWithoutReopeningOnReturn() {
        compose.runOnIdle {
            joinedAlaska(WifiServiceStatus.WAITING_FOR_INTERNET)
            state("autoEnabled", true)
            state("resumed", true)
            MainActivity::class.java.getDeclaredField("foregroundReadyAt").apply { isAccessible = true }.setLong(compose.activity, 0L)
        }
        compose.waitForIdle()
        assertEquals("https://alaskawifi.com", shadowOf(compose.activity).nextStartedActivity.dataString)
        compose.runOnIdle { state("resumed", false) }
        compose.runOnIdle { state("resumed", true) }
        compose.waitForIdle()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun hotelBoxOpensSignInForTheSelectedPhysicalWifiInsteadOfAndroidWifiList() {
        compose.runOnIdle {
            joinedAlaska(WifiServiceStatus.SIGN_IN_REQUIRED)
            val field = MainActivity::class.java.getDeclaredField("connectionMonitor\$delegate").apply { isAccessible = true }
            val monitor = (field.get(compose.activity) as Lazy<WifiConnectionMonitor>).value
            val trackerField = WifiConnectionMonitor::class.java.getDeclaredField("tracker").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") val tracker = trackerField.get(monitor) as WifiConnectionTracker<Network>
            tracker.capabilities(org.robolectric.shadows.ShadowNetwork.newInstance(123), WifiObservation(false, true, "Westin Guest"))
            state("connectedSsid", "Westin Guest")
            state("discovered", listOf("DeltaWiFi.com"))
        }
        compose.onNodeWithText("Open Sign-In").performScrollTo().performClick()
        val launched = shadowOf(compose.activity).nextStartedActivity
        assertEquals(HotelPortalActivity::class.java.name, launched.component!!.className)
        assertNotNull(launched.getParcelableExtra("wifi_network", Network::class.java))
        assertNotEquals(Settings.ACTION_WIFI_SETTINGS, launched.action)
    }
}
