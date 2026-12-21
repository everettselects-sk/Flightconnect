package com.flightconnect.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

private const val RentalPreferences = "rental_car_selection"

internal fun rememberRentalCar(context: Context, address: String, name: String) {
    context.getSharedPreferences(RentalPreferences, Context.MODE_PRIVATE).edit()
        .putString("address", address).putString("name", name).apply()
}

internal fun rentalCarConnectedName(
    selectedAddress: String?, savedName: String?, connectedAddresses: Set<String>,
): String? =
    savedName?.takeIf { selectedAddress != null && selectedAddress in connectedAddresses }

/** Observe only the car explicitly selected in the rental-car flow; never scan or connect here. */
@SuppressLint("MissingPermission")
internal class RentalCarConnection(context: Context) {
    private val app = context.applicationContext
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val prefs = app.getSharedPreferences(RentalPreferences, Context.MODE_PRIVATE)
    private val proxies = mutableMapOf<Int, BluetoothProfile>()
    private val requested = mutableSetOf<Int>()
    private var listener: BluetoothProfile.ServiceListener? = null

    fun connectedName(): String? {
        val address = prefs.getString("address", null) ?: return null
        if (Build.VERSION.SDK_INT >= 31 &&
            app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            stop()
            return null
        }
        val radio = adapter ?: return null
        return try {
            if (!radio.isEnabled) {
                stop()
                return null
            }
            val service = listener ?: object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (listener === this) proxies[profile] = proxy
                    else runCatching { radio.closeProfileProxy(profile, proxy) }
                }
                override fun onServiceDisconnected(profile: Int) {
                    if (listener === this) {
                        proxies.remove(profile)
                        // The registered Android proxy will reconnect if its service restarts.
                    }
                }
            }.also { listener = it }
            for (profile in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
                if (profile !in requested && radio.getProfileProxy(app, service, profile)) requested.add(profile)
            }
            val connected = proxies.values.flatMap { profile ->
                profile.connectedDevices.map { it.address }
            }.toSet()
            rentalCarConnectedName(address, prefs.getString("name", null), connected)
        } catch (_: SecurityException) {
            stop()
            null
        }
    }

    fun stop() {
        listener = null
        val radio = adapter
        for ((profile, proxy) in proxies) runCatching { radio?.closeProfileProxy(profile, proxy) }
        proxies.clear()
        requested.clear()
    }
}
