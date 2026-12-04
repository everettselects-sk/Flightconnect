package com.flightconnect.app

import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import androidx.annotation.RequiresApi

/** Android owns and persists the randomized MAC; the app never reads or spoofs it. */
@RequiresApi(29)
class PersistentWifiConnector(private val manager: WifiManager) : ProfileBackend {
    override fun hasPersistentProfile(profile: TravelProfile): Boolean {
        if (Build.VERSION.SDK_INT < 30 || Build.VERSION.SDK_INT in 31..32) return false
        // Android 12/12L can set the strategy but cannot read it publicly.
        // Reapply in place on those versions; never remove and recreate.
        return manager.networkSuggestions.any {
            it.ssid == profile.ssid && it.isEnhancedOpen == (profile.security == TravelSecurity.OWE) &&
                it.passphrase == null && it.enterpriseConfig == null &&
                (Build.VERSION.SDK_INT < 33 ||
                    it.macRandomizationSetting == WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT)
        }
    }

    override fun retain(profile: TravelProfile): Boolean {
        val builder = WifiNetworkSuggestion.Builder().setSsid(profile.ssid)
            .setIsEnhancedOpen(profile.security == TravelSecurity.OWE)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setMacRandomizationSetting(WifiNetworkSuggestion.RANDOMIZATION_PERSISTENT)
        } // Android 10/11 use persistent randomization by default.
        val result = manager.addNetworkSuggestions(listOf(builder.build()))
        return result == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ||
            (Build.VERSION.SDK_INT == 29 && result == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE)
    }
}
