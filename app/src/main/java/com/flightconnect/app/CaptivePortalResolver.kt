package com.flightconnect.app

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

sealed class PortalProbe {
    data class SignIn(val url: String) : PortalProbe()
    object Online : PortalProbe()
    object Unavailable : PortalProbe()
}

/** A network-bound standard HTTP probe discovers the hotel's own redirect, not a guessed hotel URL. */
class CaptivePortalResolver(private val open: (URL) -> HttpURLConnection) {
    fun resolve(): PortalProbe {
        val probe = URL("http://connectivitycheck.gstatic.com/generate_204")
        return try {
            val connection = open(probe)
            connection.connectTimeout = 6000
            connection.readTimeout = 6000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                when (val code = connection.responseCode) {
                    204 -> PortalProbe.Online
                    in 300..399 -> safePortalUrl(probe.toString(), connection.getHeaderField("Location"))
                        ?.let(PortalProbe::SignIn) ?: PortalProbe.Unavailable
                    200 -> PortalProbe.SignIn(probe.toString()) // Portal intercepted the probe with its login HTML.
                    else -> PortalProbe.Unavailable
                }
            } finally { connection.disconnect() }
        } catch (_: Exception) { PortalProbe.Unavailable }
    }
}

fun safePortalUrl(base: String, location: String?): String? = try {
    if (location.isNullOrBlank()) null else URI(base).resolve(location).takeIf {
        it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() && it.userInfo == null
    }?.toString()
} catch (_: Exception) { null }
