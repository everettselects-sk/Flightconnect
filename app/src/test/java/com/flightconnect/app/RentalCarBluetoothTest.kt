package com.flightconnect.app

import android.Manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

    @Test fun namesMatchCarDisplayAndDuplicatesAreDistinguishable() {
        assertEquals("Toyota", rentalDeviceLabel(" Toyota ", "A1:B2", false))
        assertEquals("Toyota · A1:B2", rentalDeviceLabel("Toyota", "A1:B2", true))
        assertEquals("Unnamed device · C3:D4", rentalDeviceLabel("  ", "C3:D4", false))
    }
}
