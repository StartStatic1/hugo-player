package com.hugo.player.net

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * DNS seguro: primeiro o DNS do aparelho (rápido, sem mudança para quem não é bloqueado);
 * se a operadora não achar o endereço (bloqueio por DNS) ou devolver um endereço de bloqueio,
 * pergunta ao Cloudflare (DoH) e depois ao Google (DoH). Guarda o resultado por 10 min.
 *
 * Modos: "auto" (padrão: DoH só quando o DNS do aparelho falha), "on" (sempre DoH primeiro), "off".
 */
object SecureDns : Dns {
    @Volatile var mode: String = "auto"

    /**
     * Priorizar IPv4 (padrão ligado): coloca os endereços IPv4 antes dos IPv6 em TODA resposta de DNS
     * (do aparelho ou do DoH). O IPv6 continua na lista como reserva, caso só exista IPv6 ou o IPv4 falhe.
     * Evita esperar o tempo limite do IPv6 quando a operadora entrega um IPv6 lento/quebrado.
     */
    @Volatile var preferIpv4: Boolean = true

    private const val TTL_MS = 10 * 60_000L
    private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()
    /** hosts que o DNS do aparelho não acha: nas próximas vezes vai direto ao DoH (sem esperar a falha de novo) */
    private val systemBlocked = ConcurrentHashMap<String, Long>()
    /** hosts de vídeo que deram tempo esgotado/erro de conexão: nas próximas tentativas usa DoH (10 min) */
    private val connectionFailed = ConcurrentHashMap<String, Long>()

    private val bootstrap by lazy {
        OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    }
    private val cloudflare by lazy {
        DnsOverHttps.Builder().client(bootstrap).url("https://cloudflare-dns.com/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
            .includeIPv6(true).build()
    }
    private val google by lazy {
        DnsOverHttps.Builder().client(bootstrap).url("https://dns.google/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4"))
            .includeIPv6(true).build()
    }

    /** Endereços que operadoras usam para "bloquear" (0.0.0.0, localhost, rede interna). */
    internal fun looksBlocked(list: List<InetAddress>): Boolean =
        list.isEmpty() || list.all { a ->
            a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress ||
                (a is Inet4Address && a.isSiteLocalAddress)
        }

    private fun ipv4First(list: List<InetAddress>) = list.sortedBy { if (it is Inet4Address) 0 else 1 }

    /** Ordena IPv4 primeiro quando a preferência está ligada (ordem estável); senão devolve como veio. */
    internal fun order(list: List<InetAddress>, prefer: Boolean = preferIpv4): List<InetAddress> =
        if (prefer && list.size > 1) ipv4First(list) else list

    /** resolvedor do aparelho (trocável nos testes) */
    internal var systemDns: Dns = Dns.SYSTEM
    /** resolvedor DoH (trocável nos testes) */
    internal var dohLookup: (String) -> List<InetAddress>? = { doh(it) }

    /**
     * O vídeo falhou ao conectar (tempo esgotado / erro de conexão) com este host: por 10 min as
     * próximas resoluções dele vão primeiro ao DNS seguro (DoH), que costuma devolver outro endereço/rota.
     * Endereço IP literal não tem DNS, então é ignorado.
     */
    fun noteConnectionFailure(hostname: String?) {
        val host = hostname?.lowercase()?.trim('[', ']') ?: return
        if (host.isEmpty() || isIpLiteral(host) || host == "localhost") return
        connectionFailed[host] = System.currentTimeMillis() + TTL_MS
        cache.remove(host)
    }

    internal fun isConnectionFailed(host: String, now: Long = System.currentTimeMillis()): Boolean =
        connectionFailed[host.lowercase()]?.let { it > now } == true

    private fun isIpLiteral(host: String) = host.all { it.isDigit() || it == '.' } || host.contains(':')

    private fun doh(host: String): List<InetAddress>? {
        for (r in listOf(cloudflare, google)) {
            val got = runCatching { r.lookup(host) }.getOrNull()
            if (!got.isNullOrEmpty() && !looksBlocked(got)) return ipv4First(got)
        }
        // último recurso: DoH por IP literal (1.1.1.1 / 8.8.8.8), que não depende do DNS do aparelho
        DohResolver.lookupIpv4(host).takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.lowercase()
        if (isIpLiteral(host) || host == "localhost") return systemDns.lookup(hostname)
        if (mode == "off") return order(systemDns.lookup(hostname))
        val now = System.currentTimeMillis()
        cache[host]?.let { (exp, v) -> if (exp > now) return order(v) }
        val skipSystem = mode == "on" || (systemBlocked[host]?.let { it > now } == true) ||
            (connectionFailed[host]?.let { it > now } == true)
        if (!skipSystem) {
            val sys = runCatching { systemDns.lookup(hostname) }.getOrNull()
            // caminho normal: igual a antes, sem atraso (só reordena IPv4 primeiro, sem rede extra)
            if (sys != null && !looksBlocked(sys)) return order(sys)
            systemBlocked[host] = now + TTL_MS
        }
        dohLookup(host)?.let { cache[host] = (now + TTL_MS) to it; return order(it) }
        if (skipSystem) runCatching { systemDns.lookup(hostname) }.getOrNull()?.takeIf { !looksBlocked(it) }?.let { return order(it) }
        throw UnknownHostException("dns_blocked:$hostname")
    }

    fun clearCache() { cache.clear(); systemBlocked.clear(); connectionFailed.clear() }
}

/** Uma conexão para listas, login Xtream, EPG e vídeo — tudo com o DNS seguro. */
object SecureNet {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(SecureDns)
            .followRedirects(true).followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Texto claro quando o erro é bloqueio de endereço (DNS) da operadora. */
    fun isDnsBlock(t: Throwable?): Boolean {
        var e = t; var depth = 0
        while (e != null && depth < 6) { if (e is UnknownHostException) return true; e = e.cause; depth++ }
        return false
    }
    const val BLOCKED_MSG = "A sua internet não encontrou o endereço deste servidor (a operadora pode estar bloqueando). Ative Configurações › DNS seguro › Sempre ligado ou use outra rede."
}
