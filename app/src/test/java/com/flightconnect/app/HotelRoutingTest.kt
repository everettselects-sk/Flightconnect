package com.flightconnect.app

import android.content.ComponentName
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HotelRoutingTest {
    private fun caps(transport: Int): NetworkCapabilities =
        org.robolectric.shadows.ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(transport) }

    @Test fun hotelViewBindsOnlyToSelectedPhysicalWifiAndReleasesBindingWhenClosed() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val network = ShadowNetwork.newInstance(456)
        shadowOf(manager).setNetworkCapabilities(network, caps(NetworkCapabilities.TRANSPORT_WIFI))
        val intent = Intent(app, HotelPortalActivity::class.java).putExtra("wifi_network", network)
        val controller = Robolectric.buildActivity(HotelPortalActivity::class.java, intent).create()
        try {
            assertFalse(controller.get().isFinishing)
            assertEquals(network, manager.boundNetworkForProcess)
        } finally { controller.destroy() }
        assertNull(manager.boundNetworkForProcess)
    }

    @Test fun cellularAndVpnCannotBeUsedAsHotelSigninRoutes() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(ConnectivityManager::class.java)
        for (transport in listOf(NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_VPN)) {
            val network = ShadowNetwork.newInstance(transport + 500)
            shadowOf(manager).setNetworkCapabilities(network, caps(transport))
            val controller = Robolectric.buildActivity(HotelPortalActivity::class.java,
                Intent(app, HotelPortalActivity::class.java).putExtra("wifi_network", network)).create()
            assertTrue(controller.get().isFinishing)
            controller.destroy()
            assertNull(manager.boundNetworkForProcess)
        }
    }

    @Test fun hotelBindingLivesInPrivateProcessAndInstalledVersionMatchesFooterConstants() {
        val app = RuntimeEnvironment.getApplication()
        val activity = app.packageManager.getActivityInfo(ComponentName(app, HotelPortalActivity::class.java), 0)
        assertFalse(activity.exported)
        assertTrue(activity.processName.endsWith(":hotel_signin"))
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        assertEquals(BuildConfig.VERSION_NAME, info.versionName)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), info.longVersionCode)
    }
}
