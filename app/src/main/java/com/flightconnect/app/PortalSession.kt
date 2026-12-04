package com.flightconnect.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** Reuse the same normal browser and its cookies. Never copy login tokens into app storage. */
class PortalSession(private val context: Context) {
    private val preferences = context.getSharedPreferences("portal_browser", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun open(portal: AirlinePortal): Boolean {
        val uri = Uri.parse(portal.url)
        if (uri.scheme != "https" || uri.host == null) return false
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val saved = preferences.getString(uri.host, null)
        // A missing saved browser must not silently switch to a different cookie store.
        val browser = saved ?: context.packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName?.takeUnless { it == "android" }
        // Resolve a generic web URL without loading it, to avoid an airline-app deep link.
        if (browser != null) intent.setPackage(browser)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) ?: return false
        return try {
            context.startActivity(intent)
            if (saved == null && browser != null) {
                preferences.edit().putString(uri.host, browser).apply()
            }
            true
        } catch (_: android.content.ActivityNotFoundException) { false }
        catch (_: SecurityException) { false }
    }
}
