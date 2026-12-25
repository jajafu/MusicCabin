/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

/**
 * Discovers MusicCabin wireless microphone hosts on the local network / car hotspot
 * via lightweight UDP broadcast probes.
 */
internal object WirelessMicDiscovery {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun discover(
        discoveryPort: Int = WirelessMicConstants.DISCOVERY_UDP_PORT,
        timeoutMs: Long = 900L,
    ): List<DiscoveredMicHost> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredMicHost>()
        val probe = WirelessMicConstants.DISCOVERY_PROBE_TEXT.toByteArray(StandardCharsets.UTF_8)
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 200

                val targets = collectBroadcastAddresses()
                for (target in targets) {
                    runCatching {
                        socket.send(DatagramPacket(probe, probe.size, target, discoveryPort))
                    }
                }

                val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
                val rxBuf = ByteArray(1024)
                val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
                while (isActive && System.nanoTime() < deadlineNs) {
                    try {
                        rxPacket.length = rxBuf.size
                        socket.receive(rxPacket)
                        val body = String(rxBuf, 0, rxPacket.length, StandardCharsets.UTF_8)
                        val host = runCatching { json.decodeFromString<DiscoveredMicHost>(body) }.getOrNull()
                        if (host != null && host.host.isNotBlank()) {
                            found[host.host] = host
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continue waiting until deadline
                    }
                }
            }
        }
        found.values.toList()
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        runCatching { result.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    addr.broadcast?.let { result.add(it) }
                }
            }
        }
        return result.toList()
    }
}
