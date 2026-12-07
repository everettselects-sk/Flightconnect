package com.flightconnect.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.Network
import android.os.Bundle

/** The normal browser keeps airline cookies. Resolver activities must never be pinned as browsers. */
class PortalSession(private val context: Context) {
    private val preferences = context.getSharedPreferences("portal_browser", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun open(portal: AirlinePortal, chooseBrowser: Boolean = false, network: Network? = null): Boolean {
        val uri = Uri.parse(portal.url)
        if (uri.scheme != "https" || uri.host == null) return false
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = context.packageManager.queryIntentActivities(generic, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.toSet()
        val saved = preferences.getString(uri.host, null)
        val default = context.packageManager.resolveActivity(generic, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeIf { it in browsers }
        // Old builds could save an Android resolver. Discard only that invalid pin, not browser data.
        val validSaved = saved?.takeUnless { it == "android" || it.contains("intentresolver") }
        if (!chooseBrowser && validSaved != null && validSaved !in browsers) return false
        val browser = if (chooseBrowser) null else validSaved ?: default
        if (browser != null) intent.setPackage(browser)
        if (!chooseBrowser && network != null && browser != null) {
            val supportsNetwork = context.packageManager.queryIntentServices(
                Intent("android.support.customtabs.action.CustomTabsService")
                    .addCategory("androidx.browser.customtabs.category.SetNetwork").setPackage(browser), 0).isNotEmpty()
            if (supportsNetwork) {
                // Public Custom Tabs protocol (AndroidX Browser 1.9); same browser and cookie store.
                intent.putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
                intent.putExtra("androidx.browser.customtabs.extra.NETWORK", network)
            }
        }
        return try {
            context.startActivity(if (chooseBrowser) Intent.createChooser(intent, "Open Wi-Fi sign-in") else intent)
            if (chooseBrowser) preferences.edit().remove(uri.host).apply()
            else if (browser != null) preferences.edit().putString(uri.host, browser).apply()
            // No preflight resolveActivity for the specific URL: startActivity is authoritative.
            true
        } catch (_: android.content.ActivityNotFoundException) { false }
        catch (_: SecurityException) { false }
    }
}
