package com.flightconnect.app

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidConnectionTest {
    private val profile = TravelProfile("AlaskaWiFi.com", TravelSecurity.OPEN)
    private val portal = AirlinePortal("Alaska", "https://alaskawifi.com")

    @Test fun explicitConnectionUsesExactNetworkConfirmationNotWifiListOrPeerOnlyRequest() {
        val intent = networkConfirmation(profile)
        assertEquals(Settings.ACTION_WIFI_ADD_NETWORKS, intent.action)
        val suggestions = intent.getParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, WifiNetworkSuggestion::class.java)!!
        assertEquals(1, suggestions.size)
        assertEquals(profile.ssid, suggestions.single().ssid)
        assertEquals(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT, suggestions.single().macRandomizationSetting)
        assertNull(intent.data)
        assertTrue(acceptedNetworkConfirmation(true, listOf(Settings.ADD_WIFI_RESULT_SUCCESS)))
        assertTrue(acceptedNetworkConfirmation(true, listOf(Settings.ADD_WIFI_RESULT_ALREADY_EXISTS)))
        assertFalse(acceptedNetworkConfirmation(true, listOf(Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED)))
    }

    @Test fun retainedNetworkIsUpdatedWithoutRemovalOrChangingPersistentMacStrategy() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val manager = activity.applicationContext.getSystemService(WifiManager::class.java)
        val connector = PersistentWifiConnector(manager)
        repeat(3) { assertTrue(connector.retain(profile)) }
        assertEquals(1, manager.networkSuggestions.size)
        assertEquals(profile.ssid, manager.networkSuggestions.single().ssid)
        assertEquals(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT, manager.networkSuggestions.single().macRandomizationSetting)
    }

    @Test fun hotelPasswordAndOweProfilesKeepTheirSecurityAndPersistentMac() {
        val secure = networkSuggestion(TravelProfile("Hotel Guest", TravelSecurity.WPA2, "HotelPass123"))
        assertEquals("HotelPass123", secure.passphrase)
        assertEquals(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT, secure.macRandomizationSetting)
        val owe = networkSuggestion(TravelProfile("Hotel OWE", TravelSecurity.OWE))
        assertTrue(owe.isEnhancedOpen)
        assertNull(owe.passphrase)
        assertEquals(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT, owe.macRandomizationSetting)
    }

    @Test fun browserLaunchDoesNotRequireSpecificUrlPreflightResolutionOrWifiValidation() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(PortalSession(activity).open(portal))
        val launched = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals(portal.url, launched.dataString)
        assertNotEquals(Settings.ACTION_WIFI_SETTINGS, launched.action)
    }

    @Test fun realBrowserPinIsRetainedAndOldAndroidResolverPinIsNotReused() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val preferences = activity.getSharedPreferences("portal_browser", Activity.MODE_PRIVATE)
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = "browser.example"
                name = "BrowserActivity"
                applicationInfo = ApplicationInfo().apply { packageName = "browser.example" }
            }
        }
        shadowOf(activity.packageManager).addResolveInfoForIntent(generic, info)
        preferences.edit().putString("alaskawifi.com", "browser.example").apply()
        assertTrue(PortalSession(activity).open(portal))
        assertEquals("browser.example", shadowOf(activity).nextStartedActivity.`package`)
        preferences.edit().putString("alaskawifi.com", "com.android.intentresolver").apply()
        assertTrue(PortalSession(activity).open(portal))
        assertNotEquals("com.android.intentresolver", shadowOf(activity).nextStartedActivity.`package`)
    }

    @Test fun missingSavedBrowserOffersExplicitChooserWithoutClearingCookiesOrOpeningSettings() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.getSharedPreferences("portal_browser", Activity.MODE_PRIVATE).edit()
            .putString("alaskawifi.com", "missing.browser").apply()
        val session = PortalSession(activity)
        assertFalse(session.open(portal))
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(session.open(portal, chooseBrowser = true))
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(activity).nextStartedActivity.action)
    }

    @Test fun supportedBrowserCanUseExactWifiNetworkAndKeepTheSameBrowserPin() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = "browser.example"; name = "BrowserActivity"
                applicationInfo = ApplicationInfo().apply { packageName = "browser.example" }
            }
        }
        val service = Intent("android.support.customtabs.action.CustomTabsService")
            .addCategory("androidx.browser.customtabs.category.SetNetwork").setPackage("browser.example")
        val provider = ResolveInfo().apply {
            serviceInfo = android.content.pm.ServiceInfo().apply {
                packageName = "browser.example"; name = "BrowserService"
                applicationInfo = ApplicationInfo().apply { packageName = "browser.example" }
            }
        }
        shadowOf(activity.packageManager).addResolveInfoForIntent(generic, browser)
        shadowOf(activity.packageManager).addResolveInfoForIntent(service, provider)
        activity.getSharedPreferences("portal_browser", Activity.MODE_PRIVATE).edit()
            .putString("alaskawifi.com", "browser.example").apply()
        val network = org.robolectric.shadows.ShadowNetwork.newInstance(123)
        assertTrue(PortalSession(activity).open(portal, network = network))
        val launched = shadowOf(activity).nextStartedActivity
        assertEquals("browser.example", launched.`package`)
        assertEquals(network, launched.getParcelableExtra("androidx.browser.customtabs.extra.NETWORK", android.net.Network::class.java))
        assertTrue(launched.hasExtra("android.support.customtabs.extra.SESSION"))
    }
}
