package cz.gw15ket.app.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Discovers GoodWe WiFi/LAN dongles on the local network by sending the standard
 * "WIFIKIT-214028-READ" UDP broadcast packet to port 48899.
 */
object GoodWeDiscovery {
    private const val DISCOVERY_PORT = 48899
    private val DISCOVERY_PAYLOAD = "WIFIKIT-214028-READ".toByteArray(Charsets.US_ASCII)

    suspend fun discover(timeoutMs: Int = 2500): List<DiscoveredInverter> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DiscoveredInverter>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 400

            val targets = collectBroadcastAddresses()
            for (target in targets) {
                runCatching {
                    val packet = DatagramPacket(
                        DISCOVERY_PAYLOAD,
                        DISCOVERY_PAYLOAD.size,
                        target,
                        DISCOVERY_PORT,
                    )
                    socket.send(packet)
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(512)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val reply = DatagramPacket(buf, buf.size)
                    socket.receive(reply)
                    val text = String(reply.data, 0, reply.length, Charsets.UTF_8).trim()
                    val parsed = parseDiscoveryReply(text, reply.address?.hostAddress.orEmpty())
                    if (parsed != null) {
                        found[parsed.ip] = parsed
                    }
                } catch (_: SocketTimeoutException) {
                    // Continue until total deadline expires
                } catch (_: Exception) {
                    break
                }
            }
        }
        found.values.toList()
    }

    internal fun parseDiscoveryReply(reply: String, fallbackIp: String): DiscoveredInverter? {
        if (reply.isBlank() || reply == "WIFIKIT-214028-READ") return null
        // Typical GoodWe WiFi dongle reply: "192.168.1.50,D8B04C123456,GW15K-ET" or "192.168.1.50,MAC,HF-A21"
        val parts = reply.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val ip = parts.firstOrNull { isValidIpv4(it) } ?: fallbackIp
        if (ip.isBlank()) return null
        val mac = parts.getOrNull(1).orEmpty()
        val name = parts.getOrNull(2)?.ifBlank { "GoodWe Střídač" } ?: "GoodWe Střídač"
        return DiscoveredInverter(ip = ip, mac = mac, name = name)
    }

    private fun isValidIpv4(value: String): Boolean {
        val octets = value.split(".")
        if (octets.size != 4) return false
        return octets.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        runCatching { result.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    ifaceAddr.broadcast?.let { result.add(it) }
                }
            }
        }
        return result.toList()
    }
}
