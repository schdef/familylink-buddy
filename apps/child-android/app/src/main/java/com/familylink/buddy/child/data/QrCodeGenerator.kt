package com.familylink.buddy.child.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import com.familylink.buddy.child.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

object QrCodeGenerator {
    fun generateQrCode(text: String, size: Int = 512): Bitmap? {
        return try {
            val writer = QRCodeWriter()
            val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, size, size)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            for (x in 0 until width) {
                for (y in 0 until height) {
                    bitmap.setPixel(x, y, if (bitMatrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bitmap
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun createPairingPayload(
        deviceId: String,
        deviceName: String,
        ip: String,
        port: Int = 8085,
        token: String
    ): String {
        return JSONObject().apply {
            put("v", 1)
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("ip", ip)
            put("port", port)
            put("token", token)
        }.toString()
    }

    /**
     * Converts Android [android.net.wifi.WifiInfo.getIpAddress] little-endian integer into dotted IPv4,
     * returning null if unset (`0`, `"0.0.0.0"`, or `"127.0.0.1"`).
     */
    fun formatWifiIpInt(ipInt: Int): String? {
        if (ipInt == 0) return null
        val ip = String.format(
            java.util.Locale.US,
            "%d.%d.%d.%d",
            ipInt and 0xff,
            ipInt shr 8 and 0xff,
            ipInt shr 16 and 0xff,
            ipInt shr 24 and 0xff
        )
        return if (ip != "0.0.0.0" && ip != "127.0.0.1") ip else null
    }

    /**
     * Selects the preferred LAN IPv4 address from `(interfaceName, ipv4Addresses)` candidates,
     * ignoring `p2p`/`dummy`/`tun` interfaces, prioritizing `wlan`/`eth` interfaces and RFC1918
     * private ranges (`192.168.*`, `10.*`, `172.*`).
     */
    fun selectPreferredIpv4Address(interfaces: List<Pair<String, List<String>>>): String? {
        val sortedInterfaces = interfaces
            .filterNot { (rawName, _) ->
                val name = rawName.lowercase()
                name.startsWith("p2p") || name.startsWith("dummy") || name.startsWith("tun")
            }
            .sortedWith(Comparator { (name1Raw, _), (name2Raw, _) ->
                val name1 = name1Raw.lowercase()
                val name2 = name2Raw.lowercase()
                val p1 = if (name1.startsWith("wlan") || name1.startsWith("eth")) 0 else 1
                val p2 = if (name2.startsWith("wlan") || name2.startsWith("eth")) 0 else 1
                p1.compareTo(p2)
            })

        var fallbackNonLoopback: String? = null
        for ((_, addresses) in sortedInterfaces) {
            for (ip in addresses) {
                if (ip.isBlank() || ip == "0.0.0.0" || ip == "127.0.0.1") continue
                if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                    return ip
                }
                if (fallbackNonLoopback == null) {
                    fallbackNonLoopback = ip
                }
            }
        }
        return fallbackNonLoopback
    }

    fun getLocalIpAddress(context: Context? = null): String {
        try {
            val wifiManager = context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
            formatWifiIpInt(ipInt)?.let { return it }
        } catch (_: Exception) {
        }

        try {
            val networkInterfaces = NetworkInterface.getNetworkInterfaces()
            val interfaceCandidates = if (networkInterfaces != null) {
                Collections.list(networkInterfaces)
                    .filter { iface ->
                        try {
                            iface.isUp && !iface.isLoopback
                        } catch (_: Exception) {
                            false
                        }
                    }
                    .map { iface ->
                        val ipv4s = Collections.list(iface.inetAddresses)
                            .filter { !it.isLoopbackAddress && it is Inet4Address }
                            .mapNotNull { it.hostAddress }
                        iface.name to ipv4s
                    }
            } else {
                emptyList()
            }

            selectPreferredIpv4Address(interfaceCandidates)?.let { return it }
        } catch (_: Exception) {
        }
        return "127.0.0.1"
    }

    fun getDeviceName(context: Context): String {
        return try {
            Settings.Global.getString(context.contentResolver, "device_name")
                ?: Settings.Secure.getString(context.contentResolver, "bluetooth_name")
                ?: Build.MODEL
        } catch (_: Exception) {
            Build.MODEL
        } ?: context.getString(R.string.default_child_device_name)
    }
}
