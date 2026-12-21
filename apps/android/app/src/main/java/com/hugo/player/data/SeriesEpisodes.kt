package com.hugo.player.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.player.PlaybackRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL

/**
 * Episódios de uma série: os salvos no aparelho ou, em Xtream (marcador xtream://series/ID),
 * o get_series_info direto do aparelho — com cache em disco de alguns dias — e, se o direto
 * falhar, a lista do servidor (fluxo antigo). O direto evita o 403 que o provedor dá no IP
 * da VPS e não depende do servidor estar de pé.
 * Usado pela tela da série e pelo "Continuar assistindo" da Home (para manter o próximo episódio).
 */
object SeriesEpisodes {
    data class EpisodeMeta(val plot: String?, val durationSecs: Int?)
    data class Loaded(val episodes: List<ChannelEntity>, val meta: Map<String, EpisodeMeta>, val error: String?)

    /** Cache dos episódios no aparelho: temporadas mudam pouco; 3 dias sem pedir de novo. */
    private const val CACHE_TTL_MS = 3L * 24 * 3_600_000L

    suspend fun load(context: Context, playlistId: String, name: String): Loaded {
        val repo = CatalogRepository.get(context)
        val local = withContext(Dispatchers.IO) { repo.episodes(playlistId, name) }
        val marker = local.firstOrNull()?.url
        if (marker == null || !marker.startsWith("xtream://series/")) return Loaded(local, emptyMap(), null)
        val seriesId = marker.removePrefix("xtream://series/")

        // 1) direto do aparelho (cache fresco nem vai à rede)
        val playlistUrl = PlaylistRepository.urlFor(playlistId)
            ?: AppSettings.lastPlaylistUrl?.takeIf { AppSettings.lastPlaylistId == playlistId }
        val creds = XtreamDirect.creds(playlistUrl)
        var staleCache: Loaded? = null
        if (playlistUrl != null && creds != null) {
            val cached = withContext(Dispatchers.IO) { readCache(context, playlistId, seriesId) }
            if (cached != null) {
                val loaded = buildLoaded(cached.rows, creds, playlistId, name, cached.cover)
                if (loaded.episodes.isNotEmpty()) {
                    if (System.currentTimeMillis() - cached.savedAt < CACHE_TTL_MS) return loaded
                    staleCache = loaded // vencido: só usa se direto e servidor falharem
                }
            }
            // bloqueio recente do direto (403/451): não martela; servidor/cache vencido resolvem
            if (ProviderMemory.directBlocked(context, playlistId, playlistUrl)) {
                val fromServer = loadFromServer(context, playlistId, name, seriesId, local)
                if (fromServer.error == null && fromServer.episodes.isNotEmpty()) return fromServer
                if (staleCache != null) return staleCache
                return fromServer
            }
            try {
                val parsed = withContext(Dispatchers.IO) {
                    XtreamDirect.fetch(playlistUrl, "get_series_info", "series_id=${HugoApi.enc(seriesId)}") { r ->
                        parseSeriesInfo(r)
                    }
                }
                if (parsed.rows.isNotEmpty()) {
                    ProviderMemory.clearDirectBlock(context, playlistId, playlistUrl)
                    withContext(Dispatchers.IO) { writeCache(context, playlistId, seriesId, parsed) }
                    android.util.Log.i("Hugo", "episódios direto do aparelho: ${parsed.rows.size}")
                    return buildLoaded(parsed.rows, creds, playlistId, name, parsed.cover)
                }
                android.util.Log.w("Hugo", "episódios direto vazio; tentando o servidor")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 429 aqui já esperou/tentou no XtreamDirect; o servidor é outra rota (1 pedido)
                val code = (e as? XtreamDirect.HttpException)?.code
                if (code != null && ProviderMemory.isBlockCode(code)) {
                    ProviderMemory.markDirectBlocked(context, playlistId, playlistUrl)
                }
                android.util.Log.w("Hugo", "episódios direto falhou (${e.javaClass.simpleName}${code?.let { " HTTP $it" } ?: ""}); tentando o servidor")
            }
        }

        // 2) servidor (fluxo antigo)
        val fromServer = loadFromServer(context, playlistId, name, seriesId, local)
        if (fromServer.error == null && fromServer.episodes.isNotEmpty()) return fromServer
        // 3) cache vencido ainda é melhor que só o marcador da série
        if (staleCache != null) return staleCache
        return fromServer
    }

    /** Fluxo antigo: episódios pelo nosso servidor (ele usa o link guardado; sem usuário/senha na URL). */
    private suspend fun loadFromServer(
        context: Context, playlistId: String, name: String, seriesId: String, local: List<ChannelEntity>,
    ): Loaded {
        val identity = DeviceIdentity.get(context)
        val endpoint = "${HugoApi.baseUrl}/channels/series-episodes?playlistId=${java.net.URLEncoder.encode(playlistId, "UTF-8")}&seriesId=$seriesId"
        return try {
            val body = withContext(Dispatchers.IO) {
                val conn = com.hugo.player.net.HugoApiNet.open(URL(endpoint), HugoApi.baseUrl)
                conn.setRequestProperty("x-device-id", identity.deviceId)
                conn.setRequestProperty("x-device-key", identity.deviceKey)
                conn.connectTimeout = 20000
                conn.readTimeout = 30000
                val code = conn.responseCode
                val b = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw Exception("HTTP $code: ${b.take(200)}")
                b
            }
            val arr = JSONObject(body).optJSONArray("episodes")
            val list = mutableListOf<ChannelEntity>()
            val metaOut = HashMap<String, EpisodeMeta>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    val plot = e.optString("plot").takeIf { it.isNotBlank() && it != "null" }
                    val dur = e.optInt("durationSecs", 0).takeIf { it > 0 }
                    if (plot != null || dur != null) metaOut[e.getString("url")] = EpisodeMeta(plot, dur)
                    list.add(ChannelEntity(name = e.optString("name", name), url = e.getString("url"), logo = e.optString("logo").takeIf { it.isNotEmpty() }, group = "", type = "series", playlistId = playlistId, seriesName = name, season = e.optInt("season", 1), episode = e.optInt("episode", i + 1)))
                }
            }
            Loaded(list, metaOut, null)
        } catch (ex: Exception) {
            Loaded(
                local, emptyMap(),
                "Não deu para carregar os episódios do servidor" + (if (local.size > 1) " — mostrando os salvos." else ".") +
                    " (" + (ex.message?.substringBefore(':')?.take(40) ?: ex.javaClass.simpleName) + ")",
            )
        }
    }

    // ---------------- direto: get_series_info ----------------

    /** Episódio sem URL montada (id+extensão): o cache em disco não guarda credencial. */
    private data class EpRow(
        val id: String, val ext: String?, val title: String?,
        val season: Int, val episode: Int,
        val cover: String?, val plot: String?, val durationSecs: Int?,
    )

    private data class ParsedInfo(val cover: String?, val rows: List<EpRow>, val savedAt: Long = 0L)

    private fun buildLoaded(rows: List<EpRow>, creds: XtreamDirect.Creds, playlistId: String, name: String, seriesCover: String?): Loaded {
        val list = ArrayList<ChannelEntity>(rows.size)
        val meta = HashMap<String, EpisodeMeta>()
        for (row in rows.sortedWith(compareBy({ it.season }, { it.episode }))) {
            val url = creds.episodeUrl(row.id, row.ext)
            if (row.plot != null || row.durationSecs != null) meta[url] = EpisodeMeta(row.plot, row.durationSecs)
            list.add(
                ChannelEntity(
                    name = row.title?.takeIf { it.isNotBlank() }
                        ?: "$name S${row.season.toString().padStart(2, '0')}E${row.episode.toString().padStart(2, '0')}",
                    url = url, logo = row.cover ?: seriesCover, group = "", type = "series",
                    playlistId = playlistId, seriesName = name, season = row.season, episode = row.episode,
                )
            )
        }
        return Loaded(list, meta, null)
    }

    /** {info:{cover,...}, episodes:{"1":[...]} ou [[...]]} em streaming. */
    private fun parseSeriesInfo(reader: JsonReader): ParsedInfo {
        var cover: String? = null
        val rows = ArrayList<EpRow>()
        if (reader.peek() != JsonToken.BEGIN_OBJECT) throw Exception("series_info: resposta inesperada")
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "info" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "cover" -> cover = XtreamDirect.imgOrNull(reader.nextScalarOrNull())
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else reader.skipValue()
                }
                "episodes" -> when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val seasonKey = reader.nextName().toIntOrNull()
                            if (reader.peek() == JsonToken.BEGIN_ARRAY) parseEpisodeArray(reader, seasonKey, rows)
                            else reader.skipValue()
                        }
                        reader.endObject()
                    }
                    JsonToken.BEGIN_ARRAY -> {
                        // array de arrays (um por temporada) ou array simples de episódios
                        reader.beginArray()
                        var seasonIdx = 0
                        while (reader.hasNext()) {
                            seasonIdx++
                            when (reader.peek()) {
                                JsonToken.BEGIN_ARRAY -> parseEpisodeArray(reader, seasonIdx, rows)
                                JsonToken.BEGIN_OBJECT -> parseEpisode(reader, null, rows.size + 1)?.let { rows.add(it) }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return ParsedInfo(cover, rows)
    }

    private fun parseEpisodeArray(reader: JsonReader, seasonKey: Int?, rows: MutableList<EpRow>) {
        reader.beginArray()
        var idx = 0
        while (reader.hasNext()) {
            idx++
            if (reader.peek() == JsonToken.BEGIN_OBJECT) parseEpisode(reader, seasonKey, idx)?.let { rows.add(it) }
            else reader.skipValue()
        }
        reader.endArray()
    }

    private fun parseEpisode(reader: JsonReader, seasonKey: Int?, indexInSeason: Int): EpRow? {
        reader.beginObject()
        var id: String? = null
        var title: String? = null
        var season: Int? = null
        var episode: Int? = null
        var ext: String? = null
        var cover: String? = null
        var plot: String? = null
        var durationSecs: Int? = null
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "id" -> id = reader.nextScalarOrNull()
                "title" -> title = reader.nextScalarOrNull()
                "season" -> season = reader.nextScalarOrNull()?.toIntOrNull()
                "episode_num" -> episode = reader.nextScalarOrNull()?.toIntOrNull()
                "container_extension" -> ext = reader.nextScalarOrNull()
                "info" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "movie_image" -> cover = XtreamDirect.imgOrNull(reader.nextScalarOrNull())
                                "plot" -> plot = reader.nextScalarOrNull()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                                "duration_secs" -> durationSecs = reader.nextScalarOrNull()?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
                                "duration" -> if (durationSecs == null) durationSecs = XtreamDirect.hmsToSecs(reader.nextScalarOrNull())
                                    else reader.skipValue()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else reader.skipValue()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        val epId = id?.trim()?.takeIf { it.isNotEmpty() && it != "0" } ?: return null
        return EpRow(
            id = epId, ext = ext, title = title?.trim()?.takeIf { it.isNotEmpty() },
            season = season ?: seasonKey ?: 1, episode = episode ?: indexInSeason,
            cover = cover, plot = plot, durationSecs = durationSecs,
        )
    }

    // ---------------- cache em disco (sem credencial: só id/extensão/meta) ----------------

    private fun cacheFile(context: Context, playlistId: String, seriesId: String): File {
        val dir = File(context.applicationContext.filesDir, "xtream-episodes").apply { mkdirs() }
        val safe = { s: String -> s.replace(Regex("[^A-Za-z0-9._-]"), "_") }
        return File(dir, "${safe(playlistId)}-${safe(seriesId)}.json")
    }

    private fun readCache(context: Context, playlistId: String, seriesId: String): ParsedInfo? {
        val f = cacheFile(context, playlistId, seriesId)
        if (!f.exists()) return null
        return try {
            val env = JSONObject(f.readText())
            val arr = env.optJSONArray("episodes") ?: return null
            val rows = ArrayList<EpRow>(arr.length())
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                rows.add(
                    EpRow(
                        id = e.getString("id"), ext = e.optString("ext").takeIf { it.isNotEmpty() },
                        title = e.optString("title").takeIf { it.isNotEmpty() },
                        season = e.optInt("season", 1), episode = e.optInt("episode", i + 1),
                        cover = e.optString("cover").takeIf { it.isNotEmpty() },
                        plot = e.optString("plot").takeIf { it.isNotEmpty() },
                        durationSecs = e.optInt("durationSecs", 0).takeIf { it > 0 },
                    )
                )
            }
            ParsedInfo(
                cover = env.optString("cover").takeIf { it.isNotEmpty() },
                rows = rows, savedAt = env.optLong("savedAt"),
            )
        } catch (_: Exception) {
            f.delete()
            null
        }
    }

    private fun writeCache(context: Context, playlistId: String, seriesId: String, parsed: ParsedInfo) {
        try {
            val arr = JSONArray()
            for (r in parsed.rows) {
                arr.put(
                    JSONObject()
                        .put("id", r.id).put("ext", r.ext ?: "").put("title", r.title ?: "")
                        .put("season", r.season).put("episode", r.episode)
                        .put("cover", r.cover ?: "").put("plot", r.plot ?: "")
                        .put("durationSecs", r.durationSecs ?: 0)
                )
            }
            val env = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("cover", parsed.cover ?: "")
                .put("episodes", arr)
            val f = cacheFile(context, playlistId, seriesId)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(env.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) {
            // cache é só otimização
        }
    }

    /** Ordem de reprodução: temporadas em ordem, episódios na ordem da lista. */
    fun ordered(episodes: List<ChannelEntity>): List<ChannelEntity> =
        episodes.groupBy { it.season ?: 1 }.toSortedMap().values.flatten()

    /** "T2 · E05" do subtítulo salvo no Continuar assistindo → (2, 5). */
    fun parseCode(subtitle: String?): Pair<Int, Int>? {
        val m = Regex("""^T(\d+) · E(\d+)""").find(subtitle ?: return null) ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    /** Próximos episódios depois do que está em [url] (ou do T/E do subtítulo). Vazio se não achar. */
    fun queueAfter(
        episodes: List<ChannelEntity>, url: String, subtitle: String?,
        build: (ChannelEntity) -> PlaybackRequest,
    ): List<PlaybackRequest> {
        val ordered = ordered(episodes)
        var idx = ordered.indexOfFirst { it.url == url }
        if (idx < 0) {
            val code = parseCode(subtitle) ?: return emptyList()
            idx = ordered.indexOfFirst { (it.season ?: 1) == code.first && it.episode == code.second }
        }
        if (idx < 0) return emptyList()
        return ordered.drop(idx + 1).take(50).map(build)
    }
}
