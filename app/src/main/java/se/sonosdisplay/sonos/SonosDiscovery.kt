package se.sonosdisplay.sonos

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** Finds Sonos speakers with an SSDP M-SEARCH for ZonePlayer devices. */
object SonosDiscovery {
    /** The SSDP search request. */
    private const val SEARCH =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 1\r\n" +
            "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n"

    /**
     * Sends the search and collects answers for [timeoutMs]. Blocking; returns
     * the IP addresses of the speakers that answered.
     */
    fun discover(context: Context, timeoutMs: Long = 2500): List<String> {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("sonos-ssdp").apply {
            setReferenceCounted(false)
            acquire()
        }
        val found = LinkedHashSet<String>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 300
                val msg = SEARCH.toByteArray(Charsets.US_ASCII)
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(msg, msg.size, group, 1900)) }
                val buf = ByteArray(2048)
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                while (SystemClock.elapsedRealtime() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    if ("ZonePlayer" in text) found += packet.address.hostAddress
                }
            }
        } finally {
            lock.release()
        }
        return found.toList()
    }
}
