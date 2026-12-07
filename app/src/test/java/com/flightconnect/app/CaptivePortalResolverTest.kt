package com.flightconnect.app

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class CaptivePortalResolverTest {
    private class Response(private val code: Int, private val location: String? = null) : HttpURLConnection(URL("http://unused")) {
        var closed = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun disconnect() { closed = true }
        override fun connect() {}
        override fun usingProxy() = false
    }
    @Test fun followsOnlyActualNetworkRedirectAndClosesTheProbe() {
        val response = Response(302, "https://guest.example/login?session=secret")
        val resolver = CaptivePortalResolver { url ->
            assertEquals("http://connectivitycheck.gstatic.com/generate_204", url.toString())
            response
        }
        assertEquals(PortalProbe.SignIn("https://guest.example/login?session=secret"), resolver.resolve())
        assertFalse(response.instanceFollowRedirects)
        assertTrue(response.closed)
    }
    @Test fun interceptedHtmlOnlineAndNoResponseAreDistinct() {
        assertTrue(CaptivePortalResolver { Response(200) }.resolve() is PortalProbe.SignIn)
        assertSame(PortalProbe.Online, CaptivePortalResolver { Response(204) }.resolve())
        assertSame(PortalProbe.Unavailable, CaptivePortalResolver { Response(503) }.resolve())
        assertSame(PortalProbe.Unavailable, CaptivePortalResolver { throw java.io.IOException() }.resolve())
    }
    @Test fun malformedNonWebAndCredentialUrlsAreRejected() {
        for (location in listOf(null, "", "javascript:alert(1)", "file:///etc/passwd", "intent://login", "https://user:password@hotel.example/login", "https://[bad")) {
            assertNull(safePortalUrl("http://probe.example/generate_204", location))
        }
        assertEquals("http://probe.example/sign-in", safePortalUrl("http://probe.example/generate_204", "/sign-in"))
        assertEquals("http://192.168.1.1/login", safePortalUrl("http://probe.example/generate_204", "http://192.168.1.1/login"))
    }
}
