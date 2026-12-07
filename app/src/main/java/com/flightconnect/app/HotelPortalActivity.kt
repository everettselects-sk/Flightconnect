package com.flightconnect.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.util.concurrent.Executors

/** Its own process binds only the hotel sign-in view to Wi-Fi, leaving other apps' routes untouched. */
class HotelPortalActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var manager: ConnectivityManager
    private lateinit var network: Network
    private var web: WebView? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private lateinit var message: TextView
    private lateinit var content: LinearLayout

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix("hotel_signin")
        manager = getSystemService(ConnectivityManager::class.java)
        val selected = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("wifi_network", Network::class.java)
            else intent.getParcelableExtra<Network>("wifi_network")
        val caps = selected?.let(manager::getNetworkCapabilities)
        if (selected == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !manager.bindProcessToNetwork(selected)) {
            android.widget.Toast.makeText(this, "Wi-Fi changed. Reconnect before opening sign-in.", android.widget.Toast.LENGTH_LONG).show()
            finish(); return
        }
        network = selected
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.rgb(11, 16, 32))
        }
        message = TextView(this).apply { setTextColor(Color.WHITE); text = "Opening Wi-Fi sign-in…" }
        content.addView(message)
        val controls = LinearLayout(this)
        controls.addView(Button(this).apply { text = "Retry"; setOnClickListener { discover() } })
        controls.addView(Button(this).apply {
            text = "Done"
            setOnClickListener { manager.reportNetworkConnectivity(network, true); finish() }
        })
        content.addView(controls)
        setContentView(content)
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(lost: Network) {
                if (lost == network) runOnUiThread {
                    web?.stopLoading()
                    message.text = "Wi-Fi disconnected. Return to Travel Connect to reconnect."
                }
            }
        }
        runCatching { manager.registerNetworkCallback(NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback!!) }
        discover()
    }

    private fun discover() {
        message.text = "Looking for this Wi-Fi network’s sign-in page…"
        executor.execute {
            val result = CaptivePortalResolver { network.openConnection(it) as HttpURLConnection }.resolve()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (result) {
                    PortalProbe.Online -> message.text = "This Wi-Fi network reached the internet. Tap Done to return."
                    PortalProbe.Unavailable -> message.text = "The Wi-Fi sign-in page has not responded. Tap Retry, or use Android’s sign-in notification."
                    is PortalProbe.SignIn -> showPortal(result.url)
                }
            }
        }
    }

    @Suppress("SetJavaScriptEnabled")
    private fun showPortal(url: String) {
        val view = web ?: WebView(this).also { view ->
            web = view
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme !in setOf("http", "https")
                override fun onPageFinished(view: WebView, url: String) {
                    CookieManager.getInstance().flush()
                }
            }
            content.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        message.text = "Wi-Fi sign-in · ${android.net.Uri.parse(url).host}"
        view.loadUrl(url)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        web?.let { CookieManager.getInstance().flush(); it.destroy() }
        if (::manager.isInitialized) manager.bindProcessToNetwork(null)
        super.onDestroy()
    }
}
