package se.sonosdisplay

import android.content.Context
import android.net.wifi.WifiManager

/**
 * The frame's Wi-Fi connection.
 *
 * @property level signal level, 0-4.
 * @property ip the frame's IP address.
 */
data class WifiStatus(val ssid: String, val level: Int, val ip: String) {
    companion object {
        /** The current connection, or null when not connected. */
        fun read(context: Context): WifiStatus? {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val info = wifi.connectionInfo ?: return null
            if (info.networkId == -1) return null
            val ip = info.ipAddress.let { "${it and 0xff}.${it shr 8 and 0xff}.${it shr 16 and 0xff}.${it shr 24 and 0xff}" }
            return WifiStatus(info.ssid.orEmpty().removeSurrounding("\""), WifiManager.calculateSignalLevel(info.rssi, 5), ip)
        }
    }
}
