package com.carcinema.app

import com.carcinema.app.server.MdnsResponder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class MdnsResponderTest {

    private fun buildQuery(host: String, qtype: Int = 1, unicast: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        // Header: ID=0, Flags=0 (standard query), QD=1, AN=0, NS=0, AR=0
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (part in host.split('.')) {
            val b = part.toByteArray(StandardCharsets.UTF_8)
            out.write(b.size)
            out.write(b)
        }
        out.write(0)
        // QTYPE
        out.write((qtype ushr 8) and 0xFF)
        out.write(qtype and 0xFF)
        // QCLASS (IN = 1, optional QU bit)
        val qclass = if (unicast) 0x8001 else 0x0001
        out.write((qclass ushr 8) and 0xFF)
        out.write(qclass and 0xFF)
        return out.toByteArray()
    }

    @Test
    fun matchesCarCinemaLocalQueryCaseInsensitive() {
        val query = buildQuery("CarCinema.LOCAL", qtype = 1, unicast = true)
        val match = MdnsResponder.matchQuery(query, query.size, "carcinema.local")
        assertNotNull(match)
        assertTrue(match!!.unicastRequested)
    }

    @Test
    fun ignoresOtherHostsAndNonARecords() {
        val other = buildQuery("other.local", qtype = 1)
        assertNull(MdnsResponder.matchQuery(other, other.size, "carcinema.local"))

        val aaaa = buildQuery("carcinema.local", qtype = 28) // AAAA
        assertNull(MdnsResponder.matchQuery(aaaa, aaaa.size, "carcinema.local"))
    }

    @Test
    fun buildsValidRfc6762ARecordResponse() {
        val resp = MdnsResponder.buildAResponse("carcinema.local", "192.168.43.128", ttlSeconds = 120)
        assertNotNull(resp)
        val bytes = resp!!
        // QR=1, AA=1 => 0x8400
        assertEquals(0x84.toByte(), bytes[2])
        assertEquals(0x00.toByte(), bytes[3])
        // ANCOUNT = 1
        assertEquals(0x01.toByte(), bytes[7])
        // Last 4 bytes must equal 192.168.43.128
        assertEquals(192, bytes[bytes.size - 4].toInt() and 0xFF)
        assertEquals(168, bytes[bytes.size - 3].toInt() and 0xFF)
        assertEquals(43, bytes[bytes.size - 2].toInt() and 0xFF)
        assertEquals(128, bytes[bytes.size - 1].toInt() and 0xFF)
    }
}
