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
import androidx.compose.ui.test.assertIsNotEnabled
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

    @Test fun homeShowsFourTilesInTwoRowsAndRealBuild() {
        compose.onAllNodesWithText("Join Wi-Fi").assertCountEquals(1)
        compose.onAllNodesWithText("Airplane Mode").assertCountEquals(1)
        compose.onNodeWithText("TravelConnect 1.8 · Build 29").assertExists()
        compose.onNodeWithText("Rental Car Bluetooth").performScrollTo()
        val wifi = compose.onNodeWithText("Join Wi-Fi").getUnclippedBoundsInRoot()
        val airplane = compose.onNodeWithText("Airplane Mode").getUnclippedBoundsInRoot()
        val portalTile = compose.onNodeWithText("Wi-Fi sign-in")
        portalTile.assertIsNotEnabled()
        val portal = portalTile.getUnclippedBoundsInRoot()
        val car = compose.onNodeWithText("Rental Car Bluetooth").getUnclippedBoundsInRoot()
        assertEquals(wifi.top.value, portal.top.value, 1f)
        assertEquals(car.top.value, airplane.top.value, 1f)
        assertEquals(wifi.left.value, car.left.value, 1f)
        assertEquals(portal.left.value, airplane.left.value, 1f)
        assertTrue(car.top > wifi.top)
        assertTrue(portal.left > wifi.left)
    }

    @Test fun rentalCarButtonOpensTheSeparateInAppScreen() {
        val wifi = compose.onNodeWithText("Join Wi-Fi").getUnclippedBoundsInRoot()
        val tile = compose.onNodeWithText("Rental Car Bluetooth").performScrollTo()
        val car = tile.getUnclippedBoundsInRoot()
        assertEquals(wifi.width.value, car.width.value, 1f)
        assertEquals(car.width.value, car.height.value, 1f)
        tile.performClick()
        val launched = shadowOf(compose.activity).nextStartedActivity
        assertEquals(RentalCarBluetoothActivity::class.java.name, launched.component?.className)
    }

    @Test fun onlineWifiBoxStillOpensAlaskaPageInsteadOfStoppingAtAlreadyOnline() {
        compose.runOnIdle { joinedAlaska(WifiServiceStatus.ONLINE) }
        compose.onNodeWithText("Connected to Alaska Wi-Fi").performClick()
        val launched = shadowOf(compose.activity).nextStartedActivity
        assertEquals("https://alaskawifi.com", launched.dataString)
        assertNotEquals(Settings.ACTION_WIFI_SETTINGS, launched.action)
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

    @Test fun explicitSignInLinkWorksEvenWhenAssociationIsUnconfirmed() {
        compose.runOnIdle {
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
            state("discovered", listOf("AlaskaWiFi.com"))
        }
        compose.onNodeWithText("Sign in to Alaska").performScrollTo().performClick()
        assertEquals("https://alaskawifi.com", shadowOf(compose.activity).nextStartedActivity.dataString)
    }

    @Test fun deltaButtonOpensItsPortalDirectly() {
        compose.runOnIdle {
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
            state("discovered", listOf("DeltaWiFi.com"))
        }
        compose.onNodeWithText("Sign in to Delta").performScrollTo().performClick()
        assertEquals("https://deltawifi.com", shadowOf(compose.activity).nextStartedActivity.dataString)
    }

    @Test fun pendingWifiBoxStaysTappableAndRequestsExactAndroidNetwork() {
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(WifiManager::class.java)
            shadowOf(manager).setScanResults(listOf(ScanResult().apply {
                SSID = "AlaskaWiFi.com"; capabilities = "[ESS]"; timestamp = SystemClock.elapsedRealtime() * 1000
            }))
            state("connectionStatus", WifiServiceStatus.DISCONNECTED)
            state("pendingJoin", "AlaskaWiFi.com")
            state("joinStage", JoinStage.AUTOJOIN)
        }
        compose.onNodeWithText("Join Wi-Fi").assertIsEnabled().performClick()
        val request = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(Settings.ACTION_WIFI_ADD_NETWORKS, request.action)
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
        compose.onNodeWithText("Sign in to Westin").performScrollTo().performClick()
        val launched = shadowOf(compose.activity).nextStartedActivity
        assertEquals(HotelPortalActivity::class.java.name, launched.component!!.className)
        assertNotNull(launched.getParcelableExtra("wifi_network", Network::class.java))
        assertNotEquals(Settings.ACTION_WIFI_SETTINGS, launched.action)
    }
}
