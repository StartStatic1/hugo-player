package com.hugo.player.net

import okhttp3.Dns
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class SecureDnsTest {
    private val v6a = InetAddress.getByName("2804:14d:1::10")
    private val v6b = InetAddress.getByName("2804:14d:1::11")
    private val v4a = InetAddress.getByName("104.21.93.241")
    private val v4b = InetAddress.getByName("104.21.93.242")

    private var systemCalls = 0
    private var dohCalls = 0
    private var systemResult: List<InetAddress> = listOf(v6a, v4a, v6b, v4b)
    private var dohResult: List<InetAddress>? = listOf(v4b, v6b)

    @Before fun setup() {
        systemCalls = 0; dohCalls = 0
        SecureDns.mode = "auto"
        SecureDns.preferIpv4 = true
        SecureDns.clearCache()
        SecureDns.systemDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> { systemCalls++; return systemResult }
        }
        SecureDns.dohLookup = { dohCalls++; dohResult }
    }

    @After fun tearDown() {
        SecureDns.systemDns = Dns.SYSTEM
        SecureDns.mode = "auto"
        SecureDns.preferIpv4 = true
        SecureDns.clearCache()
        SecureDns.dohLookup = realDoh
    }

    @Test fun blockAddressesDetected() {
        assertTrue(SecureDns.looksBlocked(listOf(InetAddress.getByName("0.0.0.0"))))
        assertTrue(SecureDns.looksBlocked(listOf(InetAddress.getByName("127.0.0.1"))))
        assertTrue(SecureDns.looksBlocked(listOf(InetAddress.getByName("10.1.2.3"))))
        assertFalse(SecureDns.looksBlocked(listOf(InetAddress.getByName("104.21.93.241"))))
    }

    @Test fun ipv4ComesFirstWhenPreferenceOn() {
        assertTrue(SecureDns.preferIpv4) // padrão ligado
        val got = SecureDns.lookup("lista.exemplo.com")
        assertEquals(listOf(v4a, v4b, v6a, v6b), got) // IPv4 primeiro, IPv6 continua como reserva
        assertTrue(got[0] is Inet4Address && got[1] is Inet4Address)
        assertTrue(got[2] is Inet6Address)
        assertEquals(0, dohCalls) // caminho feliz sem DoH
    }

    @Test fun keepsOriginalOrderWhenPreferenceOff() {
        SecureDns.preferIpv4 = false
        assertEquals(listOf(v6a, v4a, v6b, v4b), SecureDns.lookup("lista.exemplo.com"))
    }

    @Test fun ipv4FirstAlsoWhenSecureDnsOff() {
        SecureDns.mode = "off"
        assertEquals(listOf(v4a, v4b, v6a, v6b), SecureDns.lookup("lista.exemplo.com"))
    }

    @Test fun ipv6OnlyStaysUsable() {
        systemResult = listOf(v6a, v6b)
        assertEquals(listOf(v6a, v6b), SecureDns.lookup("so-ipv6.exemplo.com"))
    }

    @Test fun orderHelper() {
        assertEquals(listOf(v4a, v6a), SecureDns.order(listOf(v6a, v4a), prefer = true))
        assertEquals(listOf(v6a, v4a), SecureDns.order(listOf(v6a, v4a), prefer = false))
    }

    @Test fun promotesToDohAfterVideoConnectionFailure() {
        // antes da falha: DNS do aparelho
        SecureDns.lookup("video.exemplo.com")
        assertEquals(1, systemCalls)
        assertEquals(0, dohCalls)

        SecureDns.noteConnectionFailure("Video.Exemplo.com")
        assertTrue(SecureDns.isConnectionFailed("video.exemplo.com"))

        val got = SecureDns.lookup("video.exemplo.com")
        assertEquals(1, dohCalls) // próxima tentativa usa o DNS seguro
        assertEquals(listOf(v4b, v6b), got)

        // outro host não é afetado
        SecureDns.lookup("outro.exemplo.com")
        assertEquals(1, dohCalls)
    }

    @Test fun fallsBackToSystemDnsWhenDohFailsAfterConnectionFailure() {
        dohResult = null
        SecureDns.noteConnectionFailure("video.exemplo.com")
        assertEquals(listOf(v4a, v4b, v6a, v6b), SecureDns.lookup("video.exemplo.com"))
        assertEquals(1, dohCalls)
    }

    @Test fun ipLiteralIsNotTracked() {
        SecureDns.noteConnectionFailure("1.2.3.4")
        SecureDns.noteConnectionFailure("[2804:14d:1::10]")
        SecureDns.noteConnectionFailure(null)
        assertFalse(SecureDns.isConnectionFailed("1.2.3.4"))
        assertFalse(SecureDns.isConnectionFailed("2804:14d:1::10"))
    }

    @Test fun connectionFailureClassification() {
        assertTrue(VideoConnectionFailureTracker.isConnectionFailure(java.net.SocketTimeoutException("timeout")))
        assertTrue(VideoConnectionFailureTracker.isConnectionFailure(java.net.ConnectException("failed to connect")))
        assertTrue(VideoConnectionFailureTracker.isConnectionFailure(java.io.IOException("wrapped", java.net.SocketTimeoutException("t"))))
        assertFalse(VideoConnectionFailureTracker.isConnectionFailure(java.net.UnknownHostException("dns")))
        assertFalse(VideoConnectionFailureTracker.isConnectionFailure(java.io.IOException("Canceled")))
    }

    /** DoH de verdade (precisa de internet no CI): o host bloqueado pela operadora resolve pelo Cloudflare/Google. */
    @Test fun dohResolvesBlockedHost() {
        SecureDns.systemDns = Dns.SYSTEM
        SecureDns.mode = "on"
        SecureDns.dohLookup = realDoh
        val got = SecureDns.lookup("cerejadoce.live")
        SecureDns.mode = "auto"
        assertTrue("sem endereço", got.isNotEmpty())
        assertFalse(SecureDns.looksBlocked(got))
    }

    // guarda o resolvedor real (antes do @Before trocar)
    private val realDoh: (String) -> List<InetAddress>? = SecureDns.dohLookup
}
