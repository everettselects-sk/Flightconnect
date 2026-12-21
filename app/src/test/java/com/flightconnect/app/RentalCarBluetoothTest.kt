package com.flightconnect.app

import android.Manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RentalCarBluetoothTest {
    @Test fun android12AndLaterAskForNearbyDevicesNotLocation() {
        for (sdk in listOf(31, 35)) {
            assertArrayEquals(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
                rentalScanPermissions(sdk))
        }
    }

    @Test fun olderAndroidRequiresPreciseLocationForDiscovery() {
        for (sdk in listOf(26, 30)) {
            assertArrayEquals(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), rentalScanPermissions(sdk))
        }
    }

    @Test fun onlyTheSelectedCarOnAConnectedProfileGetsNamed() {
        val car = "00:11:22:33:44:55"
        val headphones = "11:22:33:44:55:66"
        assertNull(rentalCarConnectedName(car, "Toyota", emptySet()))
        assertNull(rentalCarConnectedName(car, "Toyota", setOf(headphones)))
        assertNull(rentalCarConnectedName(null, null, setOf(car)))
        assertEquals("Toyota", rentalCarConnectedName(car, "Toyota", setOf(car, headphones)))
    }

    @Test fun namesMatchCarDisplayAndDuplicatesAreDistinguishable() {
        assertEquals("Toyota", rentalDeviceLabel(" Toyota ", "A1:B2", false))
        assertEquals("Toyota · A1:B2", rentalDeviceLabel("Toyota", "A1:B2", true))
        assertEquals("Unnamed device · C3:D4", rentalDeviceLabel("  ", "C3:D4", false))
    }
}
