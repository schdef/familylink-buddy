package com.familylink.buddy.child

import com.familylink.buddy.child.service.WebRtcManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRtcAndCommsLogicTest {

    @Test
    fun testIsEmulatorDeviceReturnsTrueForKnownEmulatorSignatures() {
        // Generic brand + generic device
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "generic",
                device = "generic_x86_64",
                hardware = "mt8168",
                model = "Tablet",
                product = "aosp"
            )
        )

        // Goldfish / ranchu hardware
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "emu64xa",
                hardware = "ranchu",
                model = "sdk_gphone64_x86_64",
                product = "sdk_gphone64_x86_64"
            )
        )
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "Android",
                device = "generic",
                hardware = "goldfish",
                model = "Custom",
                product = "custom"
            )
        )

        // Emulator / SDK model strings
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "Android SDK built for x86",
                product = "custom"
            )
        )
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "Emulator",
                product = "custom"
            )
        )
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "google_sdk",
                product = "custom"
            )
        )

        // Product signatures
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "Custom",
                product = "sdk_google_phone_x86"
            )
        )
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "Custom",
                product = "my_emulator_build"
            )
        )
        assertTrue(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "x86",
                hardware = "unknown",
                model = "Custom",
                product = "simulator_arm64"
            )
        )
    }

    @Test
    fun testIsEmulatorDeviceReturnsFalseForRealTabletsAndPhones() {
        // Samsung Galaxy Tab A8 / S9
        assertFalse(
            WebRtcManager.isEmulatorDevice(
                brand = "samsung",
                device = "gta8wifi",
                hardware = "ums512",
                model = "SM-X200",
                product = "gta8wifieea"
            )
        )

        // Lenovo Tab
        assertFalse(
            WebRtcManager.isEmulatorDevice(
                brand = "Lenovo",
                device = "TB-X606F",
                hardware = "mt6765",
                model = "Lenovo TB-X606F",
                product = "LenovoTB-X606F"
            )
        )

        // Google Pixel Tablet
        assertFalse(
            WebRtcManager.isEmulatorDevice(
                brand = "google",
                device = "tangorpro",
                hardware = "tangorpro",
                model = "Pixel Tablet",
                product = "tangorpro"
            )
        )

        // Generic brand alone without generic device should not falsely trigger
        assertFalse(
            WebRtcManager.isEmulatorDevice(
                brand = "generic",
                device = "real_tablet",
                hardware = "qcom",
                model = "Real Tablet",
                product = "real_tablet"
            )
        )

        // Empty strings should safely return false
        assertFalse(
            WebRtcManager.isEmulatorDevice(
                brand = "",
                device = "",
                hardware = "",
                model = "",
                product = ""
            )
        )
    }
}
