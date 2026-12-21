package com.hugo.player.data.epg

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import android.util.Log
import android.util.Xml
import com.hugo.player.data.ApiException
import com.hugo.player.data.AppSettings
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.DeviceMemory
import com.hugo.player.data.HugoApi
import com.hugo.player.data.PlaylistRepository
import com.hugo.player.data.ProviderMemory
import com.hugo.player.data.db.ChannelEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

data class EpgProgram(val title: String, val start: Long, val stop: Long, val desc: String? = null) {
    fun isLive(at: Long = System.currentTimeMillis()) = start <= at && stop > at
    fun progress(at: Long = System.currentTimeMillis()): Float =
        if (stop <= start) 0f else ((at - start).toFloat() / (stop - start)).coerceIn(0f, 1f)
}

/** channelId = id do canal no XMLTV (usado para pedir a programação completa). */
data class EpgNowNext(val channelId: String, val now: EpgProgram?, val next: EpgProgram?)

/**
 * EPG da aba TV ao vivo.
 * 1) Direto no aparelho quando a fonte é conhecida localmente, sem perguntar ao backend:
 *    link próprio de EPG da playlist ou xmltv.php montado do link Xtream. Baixa o XMLTV
 *    (gzip ou não) só com os canais desta playlist e janela de -2h a +24h, com cache de 6h.
 *    (O provedor costuma bloquear o IP da VPS; do aparelho ele responde.)
 * 2) Se o direto falhar (download/parse/vazio) ou a fonte não for conhecida localmente,
 *    pergunta ao backend (/epg/now-next e /epg/channel).
 * 3) Se a VPS for bloqueada pelo provedor (upstream_403 etc.), volta ao aparelho
 *    (deviceMode) pedindo a fonte ao backend (/epg/source) se preciso.
 * Cache fresco nunca é rebaixado: entrada now/next vale 15 min (e só enquanto o "agora"
 * não acabou) e o XMLTV do aparelho vale 6h — dentro disso nenhuma fonte é consultada.
 * Casamento: tvg-id / epg_channel_id primeiro, depois nome normalizado.
 */
object LiveEpg {
    private const val TAG = "LiveEpg"
    private const val ENTRY_TTL_MS = 15 * 60_000L
    private const val DEVICE_TTL_MS = 6 * 3_600_000L

    private class Entry(val value: EpgNowNext?, val at: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    /** playlists em que o EPG é baixado no aparelho (VPS bloqueada); persiste 6h entre aberturas */
    private val deviceMode = ConcurrentHashMap<String, Boolean>()
    @Volatile private var appCtx: Context? = null
    /** invalidate() sem contexto: o cache em disco desta playlist é apagado no próximo uso */
    private val diskInvalidated = ConcurrentHashMap.newKeySet<String>()

    private fun isDeviceMode(context: Context, playlistId: String): Boolean {
        appCtx = context.applicationContext
        if (deviceMode[playlistId] == true) return true
        val persisted = ProviderMemory.epgDeviceMode(context, playlistId)
        if (persisted) deviceMode[playlistId] = true
        return persisted
    }

    private fun setDeviceMode(context: Context, playlistId: String) {
        appCtx = context.applicationContext
        deviceMode[playlistId] = true
        ProviderMemory.markEpgDeviceMode(context, playlistId)
    }
    /** playlists sem EPG nenhum (não pergunta de novo por um tempo) */
    private val unavailable = ConcurrentHashMap<String, Long>()
    private val deviceEpg = ConcurrentHashMap<String, DeviceEpg>()
    /** última falha do download direto (não repete o XMLTV pesado a cada expiração de entrada) */
    private val deviceFailAt = ConcurrentHashMap<String, Long>()
    private const val DEVICE_FAIL_COOLDOWN_MS = 60 * 60_000L
    private val deviceLock = Mutex()

    fun invalidate(playlistId: String) {
        cache.keys.removeAll { it.startsWith("$playlistId|") }
        deviceMode.remove(playlistId)
        diskInvalidated.add(playlistId)
        appCtx?.let { ctx ->
            ProviderMemory.clearEpgDeviceMode(ctx, playlistId)
            runCatching { epgFile(ctx, playlistId).delete() }
        }
        unavailable.remove(playlistId)
        deviceEpg.remove(playlistId)
        deviceFailAt.remove(playlistId)
    }

    private fun key(playlistId: String, c: ChannelEntity) = "$playlistId|${c.url}"

    /** O que já está em cache (para pintar a lista sem esperar a rede). */
    fun cached(playlistId: String, c: ChannelEntity): EpgNowNext? {
        val e = cache[key(playlistId, c)] ?: return null
        return e.value?.let { refreshNow(it) }
    }

    /** Se o "agora" acabou, promove o "a seguir". */
    private fun refreshNow(v: EpgNowNext): EpgNowNext {
        val t = System.currentTimeMillis()
        if (v.now != null && v.now.stop <= t && v.next != null && v.next.isLive(t)) return v.copy(now = v.next, next = null)
        return v
    }

    private fun fresh(e: Entry?): Boolean {
        if (e == null) return false
        val t = System.currentTimeMillis()
        if (t - e.at > ENTRY_TTL_MS) return false
        val now = e.value?.now
        return now == null || now.stop > t || e.value?.next?.isLive(t) == true
    }

    /** Agora / a seguir para vários canais (resultado por url do canal). */
    suspend fun nowNext(context: Context, playlistId: String, channels: List<ChannelEntity>): Map<String, EpgNowNext> {
        val out = HashMap<String, EpgNowNext>()
        val missing = ArrayList<ChannelEntity>()
        for (c in channels) {
            val e = cache[key(playlistId, c)]
            if (fresh(e)) e?.value?.let { out[c.url] = refreshNow(it) } else missing.add(c)
        }
        if (missing.isEmpty()) return out
        val devMode = isDeviceMode(context, playlistId)
        // fonte direta conhecida sem rede (link próprio ou xmltv.php do Xtream): ela vai primeiro
        val directSrc = if (devMode) null else localDeviceSource(playlistId)
        unavailable[playlistId]?.let {
            // "sem EPG" recente só bloqueia o backend; o direto ainda pode responder
            if (System.currentTimeMillis() - it < ENTRY_TTL_MS && directSrc == null && !devMode) return out
        }
        try {
            val fetched = when {
                devMode ->
                    deviceNowNext(context, playlistId, missing) ?: emptyMap()
                directSrc != null -> {
                    val direct = deviceNowNext(context, playlistId, missing, directSrc)
                    when {
                        direct == null -> remoteWithDeviceFallback(context, playlistId, missing)
                        direct.size >= missing.size -> direct
                        else -> {
                            // direto casou só parte (ou nada): o backend pode ter a fonte
                            // completa (XML salvo no site, cache dele) — completa por ele.
                            // Se a VPS estiver bloqueada, marca e não insiste por 15 min.
                            val rest = missing.filter { it.url !in direct }
                            val blockedRecently = unavailable[playlistId]
                                ?.let { System.currentTimeMillis() - it < ENTRY_TTL_MS } == true
                            if (blockedRecently) direct else try {
                                direct + remoteNowNext(context, playlistId, rest)
                            } catch (e: ApiException) {
                                if (shouldFallBack(e)) unavailable[playlistId] = System.currentTimeMillis()
                                direct
                            } catch (e: Exception) {
                                direct
                            }
                        }
                    }
                }
                else -> remoteWithDeviceFallback(context, playlistId, missing)
            }
            val t = System.currentTimeMillis()
            for (c in missing) {
                val v = fetched[c.url]
                cache[key(playlistId, c)] = Entry(v, t)
                if (v != null) out[c.url] = v
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "EPG indisponível: ${e.message}")
            unavailable[playlistId] = System.currentTimeMillis()
        }
        return out
    }

    /** Backend primeiro; se a VPS estiver bloqueada pelo provedor, baixa no aparelho (e fica assim). */
    private suspend fun remoteWithDeviceFallback(
        context: Context, playlistId: String, channels: List<ChannelEntity>,
    ): Map<String, EpgNowNext> = try {
        remoteNowNext(context, playlistId, channels)
    } catch (e: ApiException) {
        if (shouldFallBack(e)) {
            Log.i(TAG, "VPS sem acesso ao EPG (${e.apiError}); baixando no aparelho")
            setDeviceMode(context, playlistId)
            deviceNowNext(context, playlistId, channels) ?: emptyMap()
        } else throw e
    }

    /** Próximos programas de um canal (lista curta no painel de prévia). */
    suspend fun guide(context: Context, playlistId: String, channel: ChannelEntity, limit: Int = 8): List<EpgProgram> {
        val nn = nowNext(context, playlistId, listOf(channel))[channel.url] ?: return emptyList()
        // EPG já baixado no aparelho (direto ou deviceMode) responde o guia sem rede
        deviceEpg[playlistId]?.let { dev ->
            if (System.currentTimeMillis() - dev.loadedAt < DEVICE_TTL_MS) {
                return dev.programmes[nn.channelId].orEmpty()
                    .filter { it.stop > System.currentTimeMillis() }.take(limit)
            }
        }
        return try {
            if (isDeviceMode(context, playlistId)) {
                listOfNotNull(nn.now, nn.next)
            } else {
                val id = DeviceIdentity.get(context)
                val json = JSONObject(
                    HugoApi.get(
                        "/epg/channel/${HugoApi.enc(nn.channelId)}?playlistId=${HugoApi.enc(playlistId)}&limit=$limit",
                        id.deviceId, id.deviceKey, readTimeoutMs = 130_000,
                    )
                )
                parsePrograms(json.optJSONArray("programmes"))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "guia: ${e.message}")
            deviceEpg[playlistId]?.programmes?.get(nn.channelId).orEmpty()
                .filter { it.stop > System.currentTimeMillis() }.take(limit)
                .ifEmpty { listOfNotNull(nn.now, nn.next) }
        }
    }

    private fun shouldFallBack(e: ApiException): Boolean {
        val code = e.apiError ?: return false
        return code.startsWith("upstream_4") || code == "epg_fetch_failed" || code == "timeout_fetching_epg"
    }

    // ---------------- backend ----------------

    private suspend fun remoteNowNext(context: Context, playlistId: String, channels: List<ChannelEntity>): Map<String, EpgNowNext> {
        val id = DeviceIdentity.get(context)
        val out = HashMap<String, EpgNowNext>()
        for (chunk in channels.chunked(400)) {
            val ids = JSONArray()
            val seen = HashSet<String>()
            for (c in chunk) {
                c.epgId?.takeIf { it.isNotBlank() && seen.add(it) }?.let { ids.put(it) }
                if (seen.add(c.name)) ids.put(c.name)
            }
            val res = JSONObject(
                HugoApi.post(
                    "/epg/now-next?playlistId=${HugoApi.enc(playlistId)}",
                    JSONObject().put("ids", ids).toString(), id.deviceId, id.deviceKey,
                    readTimeoutMs = 130_000,
                )
            )
            if (!res.optBoolean("available", true)) {
                unavailable[playlistId] = System.currentTimeMillis()
                return out
            }
            val map = res.optJSONObject("channels") ?: continue
            for (c in chunk) {
                val o = c.epgId?.let { map.optJSONObject(it) } ?: map.optJSONObject(c.name) ?: continue
                out[c.url] = EpgNowNext(
                    channelId = o.optString("channelId"),
                    now = o.optJSONObject("now")?.let(::parseProgram),
                    next = o.optJSONObject("next")?.let(::parseProgram),
                )
            }
        }
        return out
    }

    private fun parsePrograms(arr: JSONArray?): List<EpgProgram> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseProgram) }

    private fun parseProgram(o: JSONObject): EpgProgram? {
        val start = isoMs(o.optString("start")) ?: return null
        val stop = isoMs(o.optString("stop")) ?: return null
        return EpgProgram(o.optString("title", "Sem título"), start, stop, o.optString("desc", "").takeIf { it.isNotBlank() })
    }

    private fun isoMs(s: String): Long? = try {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        f.parse(s)?.time
    } catch (_: Exception) { null }

    // ---------------- no aparelho ----------------

    private class DeviceEpg(
        val loadedAt: Long,
        val programmes: Map<String, List<EpgProgram>>,
        val idsLower: Map<String, String>,
        val byName: Map<String, String>,
    )

    /** null = não deu para baixar/ler o XMLTV no aparelho; mapa vazio = baixou, sem casamento. */
    private suspend fun deviceNowNext(
        context: Context, playlistId: String, channels: List<ChannelEntity>, src: String? = null,
    ): Map<String, EpgNowNext>? {
        val epg = loadDevice(context, playlistId, src) ?: return null
        val t = System.currentTimeMillis()
        val out = HashMap<String, EpgNowNext>()
        for (c in channels) {
            val chId = c.epgId?.lowercase()?.let { epg.idsLower[it] } ?: epg.byName[epgNameKey(c.name)] ?: continue
            val list = epg.programmes[chId].orEmpty()
            val i = list.indexOfFirst { it.stop > t }
            if (i < 0) continue
            val now = list[i].takeIf { it.start <= t }
            val next = if (now != null) list.getOrNull(i + 1) else list[i]
            out[c.url] = EpgNowNext(chId, now, next)
        }
        return out
    }

    private suspend fun loadDevice(context: Context, playlistId: String, knownSrc: String? = null): DeviceEpg? = deviceLock.withLock {
        appCtx = context.applicationContext
        deviceEpg[playlistId]?.let { if (System.currentTimeMillis() - it.loadedAt < DEVICE_TTL_MS) return@withLock it }
        // disco (reabriu o app): programas já parseados, mesmo TTL de 6h, sem rebaixar o XMLTV.
        // A fonte é conferida por impressão digital (hash), nunca guardada em claro.
        if (diskInvalidated.remove(playlistId)) {
            withContext(Dispatchers.IO) { runCatching { epgFile(context, playlistId).delete() } }
        } else {
            val srcKnown = knownSrc ?: localDeviceSource(playlistId)
            val lowRam = DeviceMemory.isLowRam(context)
            val fromDisk = withContext(Dispatchers.IO) { readDisk(context, playlistId, srcKnown, lowRam) }
            if (fromDisk != null) {
                deviceEpg.clear()
                deviceEpg[playlistId] = fromDisk
                return@withLock fromDisk
            }
        }
        deviceFailAt[playlistId]?.let { if (System.currentTimeMillis() - it < DEVICE_FAIL_COOLDOWN_MS) return@withLock null }
        val src = knownSrc ?: deviceSource(context, playlistId) ?: return@withLock null
        val keys = CatalogRepository.get(context).liveEpgKeys(playlistId)
        val ids = keys.mapNotNullTo(HashSet()) { it.epgId?.lowercase() }
        val names = keys.mapTo(HashSet()) { epgNameKey(it.name) }
        val lowRam = DeviceMemory.isLowRam(context)
        val parsed = withContext(Dispatchers.IO) { download(context, src, ids, names, lowRam) }
        // XMLTV sem nenhum programa (fonte errada/vazia) não envenena o cache por 6h:
        // conta como falha e quem chama pode cair no backend
        if (parsed == null || parsed.programmes.isEmpty()) {
            deviceFailAt[playlistId] = System.currentTimeMillis()
            return@withLock null
        }
        deviceFailAt.remove(playlistId)
        deviceEpg.clear() // só uma lista de EPG na memória
        deviceEpg[playlistId] = parsed
        withContext(Dispatchers.IO) { writeDisk(context, playlistId, src, parsed) }
        parsed
    }

    // ---------------- cache do EPG em disco ----------------
    // Só programas parseados + mapas de casamento, gzip, TTL de 6h (o mesmo da memória).
    // Nenhuma credencial: a fonte entra só como hash, para não reusar EPG de outra fonte.

    private fun epgFile(context: Context, playlistId: String): java.io.File {
        val name = sha256(playlistId)
        return java.io.File(java.io.File(context.applicationContext.cacheDir, "epg"), "$name.json.gz")
    }

    private fun sha256(s: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Libera os caches de EPG em memória quando o Android sinaliza pressão de RAM (disco continua intacto). */
    fun trimMemory() {
        cache.clear()
        deviceEpg.clear()
    }

    internal fun windowHours(lowRam: Boolean): Int = if (lowRam) 12 else 24
    internal fun maxProgrammes(lowRam: Boolean): Int = if (lowRam) 20_000 else 150_000

    private fun writeDisk(context: Context, playlistId: String, src: String, epg: DeviceEpg) {
        val file = epgFile(context, playlistId)
        val tmp = java.io.File(file.parentFile, file.name + ".tmp")
        try {
            file.parentFile?.mkdirs()
            JsonWriter(
                java.util.zip.GZIPOutputStream(tmp.outputStream().buffered(), 64 * 1024)
                    .bufferedWriter(Charsets.UTF_8)
            ).use { w ->
                w.beginObject()
                w.name("v").value(1)
                w.name("loadedAt").value(epg.loadedAt)
                w.name("src").value(sha256(src))
                w.name("programmes").beginObject()
                for ((ch, list) in epg.programmes) {
                    w.name(ch).beginArray()
                    for (pr in list) {
                        w.beginArray()
                        w.value(pr.title)
                        w.value(pr.start)
                        w.value(pr.stop)
                        if (pr.desc != null) w.value(pr.desc) else w.nullValue()
                        w.endArray()
                    }
                    w.endArray()
                }
                w.endObject()
                w.name("idsLower").beginObject()
                for ((k, v) in epg.idsLower) w.name(k).value(v)
                w.endObject()
                w.name("byName").beginObject()
                for ((k, v) in epg.byName) w.name(k).value(v)
                w.endObject()
                w.endObject()
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Throwable) {
            // cache em disco é otimização: falhar aqui nunca quebra o EPG em memória
            if (e is OutOfMemoryError) System.gc()
            Log.w(TAG, "EPG em disco não gravou: ${e.javaClass.simpleName}")
            runCatching { tmp.delete() }
        }
    }

    private fun readDisk(context: Context, playlistId: String, srcKnown: String?, lowRam: Boolean): DeviceEpg? {
        val file = epgFile(context, playlistId)
        if (!file.isFile) return null
        val expectedSrc = srcKnown?.let { sha256(it) }
        val now = System.currentTimeMillis()
        val from = now - 2 * 3_600_000L
        val to = now + windowHours(lowRam) * 3_600_000L
        val limit = maxProgrammes(lowRam)
        return try {
            var version = 0
            var loadedAt = 0L
            var srcHash: String? = null
            var count = 0
            val programmes = HashMap<String, List<EpgProgram>>()
            val idsLower = HashMap<String, String>()
            val byName = HashMap<String, String>()
            JsonReader(
                GZIPInputStream(file.inputStream().buffered(), 64 * 1024)
                    .bufferedReader(Charsets.UTF_8)
            ).use { r ->
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "v" -> {
                            version = r.nextInt()
                            if (version != 1) return null
                        }
                        "loadedAt" -> {
                            loadedAt = r.nextLong()
                            val age = now - loadedAt
                            if (age < 0 || age >= DEVICE_TTL_MS) return null
                        }
                        "src" -> {
                            srcHash = r.nextString()
                            if (expectedSrc != null && srcHash != expectedSrc) {
                                runCatching { file.delete() } // fonte mudou: não reusa
                                return null
                            }
                        }
                        "programmes" -> {
                            r.beginObject()
                            while (r.hasNext()) {
                                val ch = r.nextName()
                                val list = ArrayList<EpgProgram>()
                                r.beginArray()
                                while (r.hasNext()) {
                                    if (count >= limit) {
                                        r.skipValue()
                                        continue
                                    }
                                    r.beginArray()
                                    val title = if (r.hasNext() && r.peek() != JsonToken.NULL) r.nextString() else { if (r.hasNext()) r.nextNull(); "Sem título" }
                                    val start = if (r.hasNext()) r.nextLong() else 0L
                                    val stop = if (r.hasNext()) r.nextLong() else 0L
                                    val desc = if (r.hasNext()) {
                                        if (r.peek() == JsonToken.NULL) { r.nextNull(); null }
                                        else r.nextString().takeIf { it.isNotEmpty() && it != "null" }
                                    } else null
                                    while (r.hasNext()) r.skipValue()
                                    r.endArray()
                                    if (stop > start && stop > from && start < to) {
                                        list.add(EpgProgram(title.ifEmpty { "Sem título" }, start, stop, desc))
                                        count++
                                    }
                                }
                                r.endArray()
                                if (list.isNotEmpty()) programmes[ch] = list.sortedBy { it.start }
                            }
                            r.endObject()
                        }
                        "idsLower" -> {
                            r.beginObject()
                            while (r.hasNext()) {
                                val k = r.nextName()
                                val v = if (r.peek() == JsonToken.NULL) { r.nextNull(); "" } else r.nextString()
                                if (v.isNotEmpty()) idsLower[k] = v
                            }
                            r.endObject()
                        }
                        "byName" -> {
                            r.beginObject()
                            while (r.hasNext()) {
                                val k = r.nextName()
                                val v = if (r.peek() == JsonToken.NULL) { r.nextNull(); "" } else r.nextString()
                                if (v.isNotEmpty()) byName[k] = v
                            }
                            r.endObject()
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
            }
            if (version != 1) return null
            val age = now - loadedAt
            if (age < 0 || age >= DEVICE_TTL_MS) return null
            if (expectedSrc != null && srcHash != expectedSrc) {
                runCatching { file.delete() }
                return null
            }
            if (programmes.isEmpty()) return null
            Log.i(TAG, "EPG do disco: ${programmes.size} canais / $count programas (lowRam=$lowRam)")
            DeviceEpg(loadedAt, programmes, idsLower, byName)
        } catch (e: Throwable) {
            if (e is OutOfMemoryError) System.gc()
            Log.w(TAG, "EPG em disco ilegível, baixando de novo: ${e.javaClass.simpleName}")
            runCatching { file.delete() }
            null
        }
    }

    /**
     * Fonte do EPG conhecida sem rede: link próprio da playlist > xmltv.php montado do
     * link Xtream guardado. É o que permite o direto ir antes do backend.
     */
    private fun localDeviceSource(playlistId: String): String? {
        PlaylistRepository.epgUrlFor(playlistId)?.let { return it }
        val url = PlaylistRepository.urlFor(playlistId)
            ?: AppSettings.lastPlaylistUrl?.takeIf { AppSettings.lastPlaylistId == playlistId }
            ?: return null
        return xtreamXmltv(url)
    }

    /** Link próprio da playlist > o que o backend calcula (xmltv.php) > xmltv.php montado aqui. */
    private suspend fun deviceSource(context: Context, playlistId: String): String? {
        localDeviceSource(playlistId)?.let { return it }
        try {
            val id = DeviceIdentity.get(context)
            val o = JSONObject(HugoApi.get("/epg/source?playlistId=${HugoApi.enc(playlistId)}", id.deviceId, id.deviceKey, 20_000))
            o.optString("epgUrl", "").takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        } catch (_: Exception) {}
        return null
    }

    fun xtreamXmltv(playlistUrl: String): String? = try {
        val u = URL(playlistUrl)
        val q = (u.query ?: "").split("&").mapNotNull {
            val p = it.split("=", limit = 2); if (p.size == 2) p[0].lowercase() to URLDecoder.decode(p[1], "UTF-8") else null
        }.toMap()
        val base = u.path.substringAfterLast('/').lowercase()
        val user = q["username"]; val pass = q["password"]
        // prefixo do caminho igual ao da player_api (painel em /iptv/get.php -> /iptv/xmltv.php)
        val prefix = if (u.path.endsWith(".php", true)) u.path.substringBeforeLast('/') else ""
        if (base !in setOf("get.php", "player_api.php", "xmltv.php") || user.isNullOrBlank() || pass.isNullOrBlank()) null
        else "${u.protocol}://${u.authority}$prefix/xmltv.php?username=${HugoApi.enc(user)}&password=${HugoApi.enc(pass)}"
    } catch (_: Exception) { null }



    private fun download(context: Context, src: String, ids: Set<String>, names: Set<String>, lowRam: Boolean): DeviceEpg? {
        var resp: okhttp3.Response? = null
        return try {
            // DNS seguro (o host do EPG costuma ser o mesmo do provedor bloqueado pela operadora)
            resp = com.hugo.player.net.SecureNet.client.newBuilder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(okhttp3.Request.Builder().url(src).header("User-Agent", AppSettings.userAgent).header("Accept", "*/*").build())
                .execute()
            if (resp.code !in 200..299) {
                // 429: não repete o XMLTV (pesado) na hora; quem chama cai no backend,
                // que pode responder do cache dele sem pedir de novo ao provedor
                Log.w(TAG, "EPG no aparelho: HTTP ${resp.code}")
                return null
            }
            val raw = BufferedInputStream(resp.body!!.byteStream(), 64 * 1024)
            raw.mark(2)
            val b0 = raw.read(); val b1 = raw.read()
            raw.reset()
            val input: InputStream = if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(raw, 64 * 1024) else raw
            input.use { parse(it, ids, names, lowRam) }
        } catch (e: Exception) {
            Log.w(TAG, "EPG no aparelho falhou: ${e.message}")
            null
        } finally {
            resp?.close()
        }
    }

    private fun parse(input: InputStream, ids: Set<String>, names: Set<String>, lowRam: Boolean): DeviceEpg {
        val now = System.currentTimeMillis()
        val from = now - 2 * 3_600_000L
        val to = now + windowHours(lowRam) * 3_600_000L
        val maxProgrammes = maxProgrammes(lowRam)
        val filter = ids.isNotEmpty() || names.isNotEmpty()
        val kept = HashSet<String>()
        val idsLower = HashMap<String, String>()
        val byName = HashMap<String, String>()
        val nameKeysById = HashMap<String, List<String>>()
        val programmes = HashMap<String, ArrayList<EpgProgram>>()
        var count = 0

        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // XMLTV de IPTV costuma ter &nbsp; e afins: modo tolerante do kXML
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setInput(input, null)
        var chId: String? = null
        val chNames = ArrayList<String>()
        var progCh: String? = null
        var progStart = 0L; var progStop = 0L
        var title: String? = null; var desc: String? = null
        try {
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "channel" -> { chId = p.getAttributeValue(null, "id"); chNames.clear() }
                        "display-name" -> if (chId != null) p.nextText()?.trim()?.takeIf { it.isNotEmpty() }?.let { chNames.add(it) }
                        "programme" -> {
                            val ch = p.getAttributeValue(null, "channel")
                            val s = xmltvTime(p.getAttributeValue(null, "start"))
                            val e = xmltvTime(p.getAttributeValue(null, "stop")) ?: s?.plus(3_600_000L)
                            val wanted = ch != null && (!filter || kept.contains(ch) || ids.contains(ch.lowercase()))
                            if (wanted && s != null && e != null && e > from && s < to && count < maxProgrammes) {
                                progCh = ch; progStart = s; progStop = e; title = null; desc = null
                            } else progCh = null
                        }
                        "title" -> if (progCh != null && title == null) title = p.nextText()?.trim()
                        "desc" -> if (progCh != null && desc == null && !lowRam) desc = p.nextText()?.trim()?.let { if (it.length > 200) it.take(199) + "…" else it }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    when (p.name) {
                        "channel" -> {
                            val id = chId
                            if (!id.isNullOrEmpty()) {
                                val nameKeys = chNames.map(::epgNameKey)
                                val accept = !filter || ids.contains(id.lowercase()) || nameKeys.any { names.contains(it) }
                                if (accept) {
                                    kept.add(id)
                                    idsLower.putIfAbsent(id.lowercase(), id)
                                    nameKeysById[id] = nameKeys.filter { it.isNotEmpty() }
                                }
                            }
                            chId = null
                        }
                        "programme" -> {
                            val ch = progCh
                            if (ch != null) {
                                programmes.getOrPut(ch) { ArrayList() }
                                    .add(EpgProgram(title?.takeIf { it.isNotEmpty() } ?: "Sem título", progStart, progStop, desc?.takeIf { it.isNotEmpty() }))
                                count++
                                idsLower.putIfAbsent(ch.lowercase(), ch)
                            }
                            progCh = null
                        }
                    }
                }
                ev = p.next()
            }
        } catch (e: Exception) {
            // XML de IPTV às vezes vem quebrado no fim: fica com o que já leu
            Log.w(TAG, "XMLTV parcial ($count programas): ${e.message}")
        }
        programmes.values.forEach { it.sortBy { x -> x.start } }
        // display-name duplicado: quem tem programas na janela ganha o casamento
        for ((id, keys) in nameKeysById) if (!programmes[id].isNullOrEmpty()) keys.forEach { byName.putIfAbsent(it, id) }
        for ((id, keys) in nameKeysById) keys.forEach { byName.putIfAbsent(it, id) }
        Log.i(TAG, "EPG no aparelho: ${kept.size} canais, $count programas")
        return DeviceEpg(System.currentTimeMillis(), programmes, idsLower, byName)
    }

    private val timeRe = Regex("^(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})?\\s*([+-])?(\\d{2})?(\\d{2})?")

    fun xmltvTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        val m = timeRe.find(s.trim()) ?: return null
        val g = m.groupValues
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
        var t = cal.timeInMillis
        if (g[7].isNotEmpty()) {
            val sign = if (g[7] == "-") -1 else 1
            t -= sign * ((g[8].ifEmpty { "0" }.toInt() * 60 + g[9].ifEmpty { "0" }.toInt()) * 60_000L)
        }
        return t
    }

    private val marks = Regex("[\\u0300-\\u036f\\u064b-\\u065f\\u0670]")
    private val brackets = Regex("\\[.*?]|\\(.*?\\)")
    private val quality = Regex("\\b(fhd|uhd|hd|sd|4k|h265|hevc)\\b")
    private val nonAlnum = Regex("[^a-z0-9\\u0600-\\u06ff]+")

    /** Igual ao epgNameKey do backend: sem acento, minúsculo, sem tags de qualidade. */
    private val countryPrefix = Regex("^[^a-z0-9]*[a-z]{2,3}\\s*[|:]\\s*")

    fun epgNameKey(name: String): String {
        val n = marks.replace(Normalizer.normalize(name, Normalizer.Form.NFD), "").lowercase().trim()
        return nonAlnum.replace(quality.replace(brackets.replace(countryPrefix.replace(n, ""), " "), " "), "")
    }
}
