package com.flightconnect.app

import android.content.Intent
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi

@RequiresApi(29)
fun networkSuggestion(profile: TravelProfile): WifiNetworkSuggestion {
    val builder = WifiNetworkSuggestion.Builder().setSsid(profile.ssid)
    when (profile.security) {
        TravelSecurity.OPEN -> Unit
        TravelSecurity.OWE -> builder.setIsEnhancedOpen(true)
        TravelSecurity.WPA2 -> builder.setWpa2Passphrase(requireNotNull(profile.password))
        TravelSecurity.WPA3 -> builder.setWpa3Passphrase(requireNotNull(profile.password))
    }
    if (Build.VERSION.SDK_INT >= 31) {
        builder.setMacRandomizationSetting(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT)
    }
    return builder.build()
}

/** Android's targeted confirmation, not the full Wi-Fi list or a peer-only network request. */
@RequiresApi(30)
fun networkConfirmation(profile: TravelProfile): Intent =
    Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(
        Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(networkSuggestion(profile)))

@RequiresApi(29)
class PersistentWifiConnector(private val manager: WifiManager) : ProfileBackend {
    var lastStatus: Int? = null
        private set
    override fun hasPersistentProfile(profile: TravelProfile): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return manager.networkSuggestions.any {
            it.ssid == profile.ssid && it.isEnhancedOpen == (profile.security == TravelSecurity.OWE)
        }
    }

    override fun retain(profile: TravelProfile): Boolean {
        // Resubmit in place. An existing suggestion never proves a new join was requested.
        val result = manager.addNetworkSuggestions(listOf(networkSuggestion(profile)))
        lastStatus = result
        return result == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ||
            (Build.VERSION.SDK_INT == 29 && result == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE)
    }
}
