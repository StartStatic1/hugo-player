package com.hugo.player.net

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * DNS over HTTPS por IP literal (1.1.1.1 / 8.8.8.8): a consulta vai direto ao IP do Cloudflare/Google,
 * então NÃO depende do DNS do aparelho/operadora (nem de resolver "cloudflare-dns.com").
 * Só registros A (IPv4), com cache em memória de 10 min. Certificado TLS verificado normalmente
 * (1.1.1.1 e 8.8.8.8 estão no certificado desses serviços).
 */
object DohResolver {
    private const val TTL_MS = 10 * 60_000L
    private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

    /** endpoints em ordem; "name=" vai no fim. Trocável nos testes. */
    @Volatile internal var endpoints: List<String> = listOf(
        "https://1.1.1.1/dns-query?type=A&name=",
        "https://1.0.0.1/dns-query?type=A&name=",
        "https://8.8.8.8/resolve?type=A&name=",
        "https://8.8.4.4/resolve?type=A&name=",
    )

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /** Extrai os IPv4 (type 1) da resposta JSON do DoH (formato Cloudflare/Google). */
    fun parseA(json: String): List<InetAddress> = runCatching {
        val o = JSONObject(json)
        if (o.optInt("Status", -1) != 0) return emptyList()
        val ans = o.optJSONArray("Answer") ?: return emptyList()
        (0 until ans.length()).mapNotNull { i ->
            val a = ans.optJSONObject(i) ?: return@mapNotNull null
            if (a.optInt("type") != 1) return@mapNotNull null
            val ip = a.optString("data").trim()
            if (!IPV4.matches(ip)) return@mapNotNull null
            val addr = InetAddress.getByAddress(ip.split('.').map { it.toInt().toByte() }.toByteArray())
            addr.takeIf { it is Inet4Address && !SecureDns.looksBlocked(listOf(it)) }
        }
    }.getOrDefault(emptyList())

    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /** IPv4 do host via DoH (cache 10 min). Vazio se todos os resolvedores falharem. */
    fun lookupIpv4(host: String): List<InetAddress> {
        val h = host.lowercase()
        val now = System.currentTimeMillis()
        cache[h]?.let { (exp, v) -> if (exp > now) return v }
        for (ep in endpoints) {
            val body = runCatching {
                val req = Request.Builder().url(ep + h).header("Accept", "application/dns-json").build()
                client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
            }.getOrNull() ?: continue
            val got = parseA(body)
            if (got.isNotEmpty()) { cache[h] = (now + TTL_MS) to got; return got }
        }
        return emptyList()
    }

    internal fun clearCache() = cache.clear()
}

/**
 * Conexões com o servidor do Hugo Player (API) com saída automática quando o DNS/IPv6 do aparelho falha.
 *
 * Caminho normal: igual ao de antes (HttpURLConnection do sistema, zero custo extra).
 * Se a conexão falhar por rede (DNS não achou, conexão recusada/sem rota, tempo esgotado ao conectar):
 *   1. mesmo endereço, conectando no IPv4 achado por DoH (1.1.1.1 / 8.8.8.8), com SNI + Host + certificado
 *      verificados para o domínio original;
 *   2. se ainda falhar: domínio reserva https://api.playmidiaflow.lat (normal e, se precisar, DoH IPv4).
 * Erros de certificado/TLS NÃO ativam fallback. O domínio reserva nunca é usado enquanto o principal responde.
 */
object HugoApiNet {
    const val MIRROR_BASE = "https://api.playmidiaflow.lat"
    private const val TTL_MS = 10 * 60_000L

    /** host -> rota que funcionou por último (evita repetir a falha lenta a cada chamada). */
    private val preferred = ConcurrentHashMap<String, Pair<Long, Int>>()

    /** só testes: simula o DNS/rede do aparelho falhando na conexão normal. */
    @Volatile internal var testDirectFailure: IOException? = null

    internal fun clearState() { preferred.clear(); DohResolver.clearCache() }

    /** Abre a conexão. Só entra no modo fallback para https no host da API do Hugo. */
    fun open(url: URL, apiBase: String): HttpURLConnection {
        val apiHost = runCatching { URL(apiBase).host.lowercase() }.getOrNull()
        val direct = url.openConnection() as HttpURLConnection
        if (apiHost == null || url.protocol != "https" || !url.host.equals(apiHost, true)) return direct
        return FallbackConnection(url, direct, apiHost)
    }

    internal fun isFallbackError(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 8) {
            if (c is javax.net.ssl.SSLException || c is java.security.cert.CertificateException) return false
            c = c.cause; depth++
        }
        c = e; depth = 0
        while (c != null && depth < 8) {
            when (c) {
                is UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException,
                is java.net.SocketException -> return true
                is java.net.SocketTimeoutException ->
                    if (c.message?.contains("connect", ignoreCase = true) != false) return true
            }
            c = c.cause; depth++
        }
        return false
    }

    /** OkHttp que conecta no IPv4 do DoH, mantendo o nome do host (SNI/Host/certificado). */
    private fun dohClient(host: String, connectMs: Int, readMs: Int): OkHttpClient? {
        val ips = DohResolver.lookupIpv4(host)
        if (ips.isEmpty()) return null
        return OkHttpClient.Builder()
            .dns(object : Dns { override fun lookup(hostname: String) = if (hostname.equals(host, true)) ips else Dns.SYSTEM.lookup(hostname) })
            .connectTimeout(connectMs.coerceIn(1_000, 15_000).toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readMs.coerceAtLeast(1_000).toLong(), TimeUnit.MILLISECONDS)
            .build()
    }

    private fun systemClient(connectMs: Int, readMs: Int) = OkHttpClient.Builder()
        .connectTimeout(connectMs.coerceIn(1_000, 15_000).toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(readMs.coerceAtLeast(1_000).toLong(), TimeUnit.MILLISECONDS)
        .build()

    internal class FallbackConnection(
        private val u: URL,
        private val direct: HttpURLConnection,
        private val apiHost: String,
    ) : HttpURLConnection(u) {
        private val props = LinkedHashMap<String, String>()
        private var body: java.io.ByteArrayOutputStream? = null
        private var redirect = true
        private var caches = true

        // resultado
        private var resp: okhttp3.Response? = null
        private var code = -1
        private var failure: IOException? = null
        private var done = false

        override fun setRequestProperty(key: String, value: String?) { if (value != null) props[key] = value; direct.setRequestProperty(key, value) }
        override fun addRequestProperty(key: String, value: String?) { direct.addRequestProperty(key, value); if (value != null) props[key] = value }
        override fun getRequestProperty(key: String): String? = direct.getRequestProperty(key)
        override fun setRequestMethod(method: String) { direct.requestMethod = method }
        override fun getRequestMethod(): String = direct.requestMethod
        override fun setConnectTimeout(timeout: Int) { direct.connectTimeout = timeout }
        override fun getConnectTimeout(): Int = direct.connectTimeout
        override fun setReadTimeout(timeout: Int) { direct.readTimeout = timeout }
        override fun getReadTimeout(): Int = direct.readTimeout
        override fun setDoOutput(dooutput: Boolean) { direct.doOutput = dooutput; super.setDoOutput(dooutput) }
        override fun setDoInput(doinput: Boolean) { direct.doInput = doinput; super.setDoInput(doinput) }
        override fun setUseCaches(usecaches: Boolean) { caches = usecaches; direct.useCaches = usecaches }
        override fun setInstanceFollowRedirects(followRedirects: Boolean) { redirect = followRedirects; direct.instanceFollowRedirects = followRedirects }
        override fun getInstanceFollowRedirects(): Boolean = redirect
        override fun setFixedLengthStreamingMode(contentLength: Int) { direct.setFixedLengthStreamingMode(contentLength) }
        override fun setChunkedStreamingMode(chunklen: Int) { direct.setChunkedStreamingMode(chunklen) }

        override fun getOutputStream(): java.io.OutputStream {
            // guarda o corpo para poder reenviar pela rota reserva se a conexão normal falhar
            val buf = java.io.ByteArrayOutputStream()
            body = buf
            return object : java.io.FilterOutputStream(buf) {
                private var closed = false
                override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len) }
                override fun close() {
                    if (closed) return
                    closed = true
                    if (preferredRoute() > 0) return
                    try {
                        direct.outputStream.use { it.write(buf.toByteArray()) }
                    } catch (e: IOException) {
                        if (!isFallbackError(e)) throw e
                        failure = e
                    }
                }
            }
        }

        private fun buffer() = java.io.ByteArrayOutputStream().also { body = it }

        private fun preferredRoute(): Int {
            val p = preferred[apiHost] ?: return 0
            return if (p.first > System.currentTimeMillis()) p.second else 0
        }

        override fun connect() { direct.connect() }
        override fun usingProxy(): Boolean = false

        private fun execute() {
            if (done) return
            done = true
            val start = preferredRoute()
            var firstError: IOException? = failure
            if (start == 0 && failure == null) {
                try {
                    testDirectFailure?.let { throw it }
                    code = direct.responseCode
                    return
                } catch (e: IOException) {
                    if (!isFallbackError(e)) throw e
                    firstError = e
                }
            }
            val conn = direct.connectTimeout
            val read = direct.readTimeout
            val routes = listOf(1, 2, 3) // 1: principal via DoH IPv4; 2: reserva normal; 3: reserva via DoH IPv4
            // se uma rota funcionou há pouco, tenta ela primeiro
            val order = if (start > 0) listOf(start) + routes.filter { it != start } + listOf(0) else routes
            var lastError: IOException? = firstError
            for (r in order) {
                try {
                    val ok = tryRoute(r, conn, read) ?: continue
                    resp = ok
                    code = ok.code
                    preferred[apiHost] = (System.currentTimeMillis() + TTL_MS) to r
                    return
                } catch (e: IOException) {
                    if (!isFallbackError(e)) { lastError = e; if (r == 0) break else continue }
                    lastError = e
                }
            }
            if (start > 0) preferred.remove(apiHost)
            throw (firstError ?: lastError ?: UnknownHostException(u.host))
        }

        /** null = rota indisponível (ex.: DoH não resolveu). */
        private fun tryRoute(route: Int, connMs: Int, readMs: Int): okhttp3.Response? {
            val mirror = route >= 2
            val target = if (mirror) URL(MIRROR_BASE + u.file) else u
            val client = when (route) {
                0 -> systemClient(connMs, readMs)
                1 -> dohClient(apiHost, connMs, readMs)
                2 -> systemClient(connMs, readMs)
                else -> dohClient(target.host.lowercase(), connMs, readMs)
            } ?: return null
            val c = client.newBuilder().followRedirects(redirect).followSslRedirects(redirect).build()
            val method = direct.requestMethod.uppercase()
            val bytes = body?.toByteArray()
            val rb = if (method == "GET" || method == "HEAD") null
                else okhttp3.RequestBody.create(null, bytes ?: ByteArray(0))
            val req = okhttp3.Request.Builder().url(target).method(method, rb)
            props.forEach { (k, v) -> if (!k.equals("Host", true)) req.header(k, v) }
            runCatching { direct.disconnect() }
            return c.newCall(req.build()).execute()
        }

        override fun getResponseCode(): Int { execute(); return code }
        override fun getResponseMessage(): String? = resp?.message ?: direct.responseMessage

        override fun getInputStream(): java.io.InputStream {
            execute()
            resp?.let { r ->
                if (code >= 400) throw java.io.IOException("HTTP $code")
                return r.body?.byteStream() ?: java.io.ByteArrayInputStream(ByteArray(0))
            }
            return direct.inputStream
        }

        override fun getErrorStream(): java.io.InputStream? {
            if (!done) runCatching { execute() }
            resp?.let { r -> return if (code >= 400) r.body?.byteStream() else null }
            return direct.errorStream
        }

        override fun getHeaderField(name: String?): String? {
            if (!done) runCatching { execute() }
            resp?.let { return if (name == null) null else it.header(name) }
            return direct.getHeaderField(name)
        }

        override fun getHeaderField(n: Int): String? {
            resp?.let { return it.headers.value(n) }
            return direct.getHeaderField(n)
        }

        override fun getHeaderFieldKey(n: Int): String? {
            resp?.let { return it.headers.name(n) }
            return direct.getHeaderFieldKey(n)
        }

        override fun getContentLength(): Int = getHeaderField("Content-Length")?.toIntOrNull() ?: -1
        override fun getContentType(): String? = getHeaderField("Content-Type")

        override fun disconnect() {
            resp?.close()
            runCatching { direct.disconnect() }
        }
    }
}
