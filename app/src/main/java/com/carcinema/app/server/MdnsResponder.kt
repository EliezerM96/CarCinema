package com.carcinema.app.server

import android.util.Log
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal RFC 6762 mDNS responder so devices on the same Wi-Fi or Hotspot
 * (Android Chrome, macOS, Windows 10/11, iOS, Linux) can resolve:
 *   http://carcinema.local:8080/admin
 * without ever memorizing the Pixel 4 XL's IP address.
 */
class MdnsResponder(
    private val hostName: String = DEFAULT_HOSTNAME,
    private val ipProvider: () -> String
) {
    private val running = AtomicBoolean(false)
    private var socket: MulticastSocket? = null
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread({
            var lastJoinedIp: String? = null
            try {
                val group = InetAddress.getByName(MDNS_GROUP)
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(MDNS_PORT))
                    timeToLive = 255
                    soTimeout = 3000
                }
                socket = sock
                joinAllWifiInterfaces(sock, group)

                // Send an unsolicited announcement on startup
                ipProvider().takeIf { it != "127.0.0.1" }?.let { ip ->
                    lastJoinedIp = ip
                    sendAnnouncement(sock, group, ip)
                }

                val buf = ByteArray(1500)
                while (running.get() && !sock.isClosed) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        handlePacket(sock, group, packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        // Re-join multicast & re-announce if Wi-Fi/Hotspot IP changed
                        val curIp = ipProvider()
                        if (curIp != "127.0.0.1" && curIp != lastJoinedIp) {
                            lastJoinedIp = curIp
                            joinAllWifiInterfaces(sock, group)
                            sendAnnouncement(sock, group, curIp)
                        }
                    } catch (e: Throwable) {
                        if (running.get()) {
                            Log.w(TAG, "mDNS receive error: ${e.message}")
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "mDNS responder error: ${e.message}")
            } finally {
                running.set(false)
                try {
                    socket?.close()
                } catch (_: Throwable) {
                }
                socket = null
            }
        }, "CarCinema-mDNS")
        worker?.start()
    }

    fun stop() {
        running.set(false)
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
    }

    private fun joinAllWifiInterfaces(sock: MulticastSocket, group: InetAddress) {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return
            var joinedAny = false
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback || !ni.supportsMulticast()) continue
                val hasV4 = ni.inetAddresses.toList().any { it is Inet4Address && !it.isLoopbackAddress }
                if (!hasV4) continue
                try {
                    sock.joinGroup(InetSocketAddress(group, MDNS_PORT), ni)
                    joinedAny = true
                } catch (_: Throwable) {
                }
            }
            if (!joinedAny) {
                @Suppress("DEPRECATION")
                sock.joinGroup(group)
            }
        } catch (_: Throwable) {
        }
    }

    private fun handlePacket(sock: MulticastSocket, group: InetAddress, packet: DatagramPacket) {
        val data = packet.data
        val length = packet.length
        val match = matchQuery(data, length, hostName) ?: return

        val ip = ipProvider()
        if (ip == "127.0.0.1") return
        val response = buildAResponse(hostName, ip) ?: return

        // Multicast response (RFC 6762)
        try {
            sock.send(DatagramPacket(response, response.size, group, MDNS_PORT))
        } catch (_: Throwable) {
        }

        // Also send unicast if requested (QU bit) or legacy non-5353 query port
        if (match.unicastRequested || packet.port != MDNS_PORT) {
            try {
                sock.send(DatagramPacket(response, response.size, packet.address, packet.port))
            } catch (_: Throwable) {
            }
        }
    }

    private fun sendAnnouncement(sock: MulticastSocket, group: InetAddress, ip: String) {
        val response = buildAResponse(hostName, ip) ?: return
        try {
            sock.send(DatagramPacket(response, response.size, group, MDNS_PORT))
        } catch (_: Throwable) {
        }
    }

    data class QueryMatch(val unicastRequested: Boolean)

    companion object {
        const val DEFAULT_HOSTNAME = "carcinema.local"
        const val MDNS_GROUP = "224.0.0.251"
        const val MDNS_PORT = 5353
        private const val TAG = "CarCinemaMdns"

        /**
         * Parses an incoming DNS/mDNS packet and returns a QueryMatch if any question
         * asks for A (1) or ANY (255) record matching [targetHost] (case-insensitive).
         */
        fun matchQuery(data: ByteArray, length: Int, targetHost: String): QueryMatch? {
            if (length < 12) return null
            val flags = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
            val isQuery = (flags and 0x8000) == 0
            if (!isQuery) return null

            val qdCount = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
            if (qdCount <= 0 || qdCount > 32) return null

            val normalizedTarget = targetHost.trimEnd('.').lowercase(Locale.ROOT)
            var offset = 12
            repeat(qdCount) {
                val decoded = decodeDnsName(data, length, offset) ?: return null
                val name = decoded.first.trimEnd('.').lowercase(Locale.ROOT)
                offset = decoded.second
                if (offset + 4 > length) return null

                val qtype = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
                val qclassRaw = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
                offset += 4

                val qclass = qclassRaw and 0x7FFF
                val unicast = (qclassRaw and 0x8000) != 0

                if (name == normalizedTarget &&
                    (qtype == 1 || qtype == 255) &&
                    (qclass == 1 || qclass == 255)
                ) {
                    return QueryMatch(unicastRequested = unicast)
                }
            }
            return null
        }

        /**
         * Builds an RFC 6762 authoritative DNS response containing a single A record
         * mapping [hostName] to [ipv4].
         */
        fun buildAResponse(hostName: String, ipv4: String, ttlSeconds: Int = 120): ByteArray? {
            val addrBytes = parseIpv4Bytes(ipv4) ?: return null
            val out = ByteArrayOutputStream(64)

            // Header (12 bytes): ID=0, Flags=0x8400 (QR=1, AA=1), QD=0, AN=1, NS=0, AR=0
            out.write(0x00); out.write(0x00)
            out.write(0x84); out.write(0x00)
            out.write(0x00); out.write(0x00)
            out.write(0x00); out.write(0x01)
            out.write(0x00); out.write(0x00)
            out.write(0x00); out.write(0x00)

            // QNAME labels
            for (label in hostName.trimEnd('.').split('.')) {
                val lb = label.toByteArray(StandardCharsets.UTF_8)
                if (lb.isEmpty() || lb.size > 63) return null
                out.write(lb.size)
                out.write(lb)
            }
            out.write(0x00)

            // TYPE = A (0x0001)
            out.write(0x00); out.write(0x01)
            // CLASS = IN (1) with mDNS cache-flush bit (0x8001)
            out.write(0x80); out.write(0x01)
            // TTL (4 bytes)
            out.write((ttlSeconds ushr 24) and 0xFF)
            out.write((ttlSeconds ushr 16) and 0xFF)
            out.write((ttlSeconds ushr 8) and 0xFF)
            out.write(ttlSeconds and 0xFF)
            // RDLENGTH = 4
            out.write(0x00); out.write(0x04)
            // RDATA = IPv4
            out.write(addrBytes)

            return out.toByteArray()
        }

        private fun parseIpv4Bytes(ipv4: String): ByteArray? {
            val parts = ipv4.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0 until 4) {
                val v = parts[i].toIntOrNull() ?: return null
                if (v !in 0..255) return null
                bytes[i] = v.toByte()
            }
            return bytes
        }

        private fun decodeDnsName(data: ByteArray, length: Int, startOffset: Int): Pair<String, Int>? {
            val sb = StringBuilder()
            var offset = startOffset
            var endOffset = -1
            var jumps = 0

            while (offset < length) {
                val len = data[offset].toInt() and 0xFF
                if (len == 0) {
                    if (endOffset == -1) endOffset = offset + 1
                    return sb.toString() to endOffset
                }
                if ((len and 0xC0) == 0xC0) {
                    if (offset + 1 >= length) return null
                    if (endOffset == -1) endOffset = offset + 2
                    val ptr = ((len and 0x3F) shl 8) or (data[offset + 1].toInt() and 0xFF)
                    if (ptr >= length || ++jumps > 10) return null
                    offset = ptr
                    continue
                }
                offset++
                if (offset + len > length) return null
                if (sb.isNotEmpty()) sb.append('.')
                sb.append(String(data, offset, len, StandardCharsets.UTF_8))
                offset += len
            }
            return null
        }
    }
}
