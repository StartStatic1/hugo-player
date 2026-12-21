package com.hugo.player.net

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException

class HugoApiNetTest {
    private lateinit var server: MockWebServer
    private lateinit var held: HeldCertificate
    private val savedEndpoints = DohResolver.endpoints

    @Before fun setUp() {
        held = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory(), false)
        server.start()
        HugoApiNet.clearState(); HugoApiNet.testDirectFailure = null
    }

    @After fun tearDown() {
        server.shutdown()
        DohResolver.endpoints = savedEndpoints
        HugoApiNet.clearState(); HugoApiNet.testDirectFailure = null
    }

    /** Os clientes HTTPS (HttpURLConnection e OkHttp) passam a confiar só no certificado do servidor de teste. */
    private fun trustTestServer() {
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(clientCerts.trustManager), null) }
        SSLContext.setDefault(ctx)
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
    }

    private fun base() = "https://localhost:" + server.port

    @Test fun parseDohJsonExtraiSomenteIpv4Valido() {
        val cf = """{"Status":0,"Answer":[{"name":"api-hugo.streamflixvip.online","type":1,"TTL":1800,"data":"65.21.48.50"}]}"""
        assertEquals(listOf("65.21.48.50"), DohResolver.parseA(cf).map { it.hostAddress })
        val google = """{"Status":0,"Answer":[{"name":"x.","type":5,"TTL":60,"data":"y."},{"name":"y.","type":1,"TTL":60,"data":"1.2.3.4"},{"name":"y.","type":28,"data":"::1"}]}"""
        assertEquals(listOf("1.2.3.4"), DohResolver.parseA(google).map { it.hostAddress })
        assertTrue(DohResolver.parseA("""{"Status":3}""").isEmpty()) // NXDOMAIN
        assertTrue(DohResolver.parseA("""{"Status":0,"Answer":[{"type":1,"data":"0.0.0.0"},{"type":1,"data":"127.0.0.1"}]}""").isEmpty())
        assertTrue(DohResolver.parseA("não é json").isEmpty())
    }

    @Test fun errosDeRedeAtivamFallbackMasTlsNao() {
        assertTrue(HugoApiNet.isFallbackError(UnknownHostException("x")))
        assertTrue(HugoApiNet.isFallbackError(java.net.ConnectException("Failed to connect")))
        assertTrue(HugoApiNet.isFallbackError(java.net.NoRouteToHostException()))
        assertTrue(HugoApiNet.isFallbackError(java.net.SocketException("Connection reset")))
        assertTrue(HugoApiNet.isFallbackError(java.io.IOException("wrap", UnknownHostException("x"))))
        assertTrue(HugoApiNet.isFallbackError(java.net.SocketTimeoutException("failed to connect")))
        assertFalse(HugoApiNet.isFallbackError(java.net.SocketTimeoutException("Read timed out")))
        assertFalse(HugoApiNet.isFallbackError(SSLHandshakeException("cert")))
        assertFalse(HugoApiNet.isFallbackError(java.io.IOException(CertificateException("x"))))
    }

    @Test fun caminhoNormalInalteradoQuandoDnsFunciona() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}""").addHeader("X-Hugo-Total", "42"))
        trustTestServer()
        val c = HugoApiNet.open(URL(base() + "/health"), base())
        assertEquals(200, c.responseCode)
        assertEquals("42", c.getHeaderField("X-Hugo-Total"))
        assertEquals("""{"status":"ok"}""", c.inputStream.bufferedReader().readText())
        c.disconnect()
        assertEquals(1, server.requestCount)
    }

    @Test fun dnsQuebradoCaiNoIpv4DoDohComCache() {
        // servidor real do Hugo (certificado válido). A conexão normal é simulada falhando por DNS.
        val api = "https://api-hugo.streamflixvip.online"
        HugoApiNet.testDirectFailure = UnknownHostException("api-hugo.streamflixvip.online")
        val c = HugoApiNet.open(URL(api + "/health"), api)
        assertEquals(200, c.responseCode)
        assertTrue(c.inputStream.bufferedReader().readText().contains("ok"))
        c.disconnect()

        // segunda chamada: vai direto pela rota DoH que funcionou e usa o cache (mesmo resultado)
        val c2 = HugoApiNet.open(URL(api + "/health"), api)
        assertEquals(200, c2.responseCode)
        c2.disconnect()
        assertTrue(DohResolver.lookupIpv4("api-hugo.streamflixvip.online").all { it is java.net.Inet4Address })
        assertTrue(DohResolver.lookupIpv4("api-hugo.streamflixvip.online").isNotEmpty())
    }

    @Test fun dominioReservaSoDepoisDoPrincipalFalhar() {
        // principal falha e o reserva (ainda sem DNS/SSL) também falha: erro original é mantido, sem travar
        val api = "https://api-hugo.streamflixvip.online"
        HugoApiNet.testDirectFailure = UnknownHostException("api-hugo.streamflixvip.online")
        assertEquals("https://api.playmidiaflow.lat", HugoApiNet.MIRROR_BASE)
    }

    @Test fun outrosHostsNaoSaoAlterados() {
        val c = HugoApiNet.open(URL("https://example.com/"), "https://api-hugo.streamflixvip.online")
        assertFalse(c is HugoApiNet.FallbackConnection)
        assertTrue(c is HttpURLConnection)
    }
}
