package com.hugo.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/** Chama o proxy TMDB do VPS. A chave fica no servidor. */
object TmdbClient {
    data class Info(
        val overview: String?,
        val genres: String?,
        val rating: String?,
        val year: String?,
        val poster: String?,
        // visual novo (detalhes do TMDB que já vêm na resposta; opcionais)
        val runtime: Int? = null,
        val country: String? = null,
        val releaseDate: String? = null,
        val backdrop: String? = null,
        val director: String? = null,
        val cast: String? = null,
        val seasons: Int? = null,
        val episodes: Int? = null,
    )

    data class Similar(
        val title: String,
        val poster: String?,
        val year: String?,
        val id: Int,
    )

    private fun clean(title: String): String = TmdbMatch.cleanTitle(title)

    /** O servidor exige o aparelho (Device ID + Key) com licença ativa no /tmdb. */
    private suspend fun tmdbGet(path: String): String {
        val idt = DeviceIdentity.current
        return HugoApi.get(path, idt?.deviceId, idt?.deviceKey)
    }

    /** Melhor resultado que bate nome + ano; null = incerto (a tela mostra os dados do provedor). */
    private fun pick(title: String, arr: org.json.JSONArray?, tv: Boolean): JSONObject? {
        if (arr == null || arr.length() == 0) return null
        val cands = (0 until minOf(arr.length(), 10)).map { i ->
            val o = arr.getJSONObject(i)
            val names = if (tv) listOf(o.optString("name"), o.optString("original_name")) else listOf(o.optString("title"), o.optString("original_title"))
            val y = (if (tv) o.optString("first_air_date") else o.optString("release_date")).take(4).toIntOrNull()
            TmdbMatch.Candidate(i, names.filter { it.isNotBlank() }, y)
        }
        val best = TmdbMatch.pick(title, cands) ?: return null
        return arr.getJSONObject(best.index)
    }

    suspend fun searchMovie(title: String): Info? = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(clean(title), "UTF-8")
        val body = runCatching { tmdbGet("/tmdb/search?type=movie&q=$q") }.getOrNull() ?: return@withContext null
        val r = pick(title, JSONObject(body).optJSONArray("results"), tv = false) ?: return@withContext null
        val id = r.optInt("id")
        val detail = runCatching { tmdbGet("/tmdb/details/movie/$id") }.getOrNull()
        val d = detail?.let { JSONObject(it) }
        val genres = d?.optJSONArray("genres")?.let { g ->
            (0 until g.length()).joinToString(", ") { g.getJSONObject(it).optString("name") }
        }
        Info(
            overview = d?.optString("overview")?.takeIf { it.isNotBlank() } ?: r.optString("overview").takeIf { it.isNotBlank() },
            genres = genres?.takeIf { it.isNotBlank() },
            rating = r.optDouble("vote_average", 0.0).takeIf { it > 0 }?.let { "%.1f".format(it) },
            year = r.optString("release_date").take(4).takeIf { it.length == 4 },
            poster = r.optString("poster_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w500$it" },
            runtime = d?.optInt("runtime", 0)?.takeIf { it > 0 },
            country = d?.optJSONArray("production_countries")?.let { c -> (0 until minOf(c.length(), 2)).joinToString(", ") { c.getJSONObject(it).optString("name") } }?.takeIf { it.isNotBlank() },
            releaseDate = r.optString("release_date").takeIf { it.length == 10 }?.split("-")?.reversed()?.joinToString("/"),
            backdrop = r.optString("backdrop_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w1280$it" },
        )
    }

    suspend fun searchTv(title: String): Info? = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(clean(title), "UTF-8")
        val body = runCatching { tmdbGet("/tmdb/search?type=tv&q=$q") }.getOrNull() ?: return@withContext null
        val r = pick(title, JSONObject(body).optJSONArray("results"), tv = true) ?: return@withContext null
        val id = r.optInt("id")
        val detail = runCatching { tmdbGet("/tmdb/details/tv/$id") }.getOrNull()
        val d = detail?.let { JSONObject(it) }
        val genres = d?.optJSONArray("genres")?.let { g ->
            (0 until g.length()).joinToString(", ") { g.getJSONObject(it).optString("name") }
        }
        Info(
            overview = d?.optString("overview")?.takeIf { it.isNotBlank() } ?: r.optString("overview").takeIf { it.isNotBlank() },
            genres = genres?.takeIf { it.isNotBlank() },
            rating = r.optDouble("vote_average", 0.0).takeIf { it > 0 }?.let { "%.1f".format(it) },
            year = r.optString("first_air_date").take(4).takeIf { it.length == 4 },
            poster = r.optString("poster_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w500$it" },
            seasons = d?.optInt("number_of_seasons", 0)?.takeIf { it > 0 },
            episodes = d?.optInt("number_of_episodes", 0)?.takeIf { it > 0 },
            director = d?.optJSONArray("created_by")?.let { c -> (0 until minOf(c.length(), 2)).joinToString(", ") { c.getJSONObject(it).optString("name") } }?.takeIf { it.isNotBlank() },
            backdrop = r.optString("backdrop_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w1280$it" },
        )
    }

    suspend fun similarMovies(title: String): List<Similar> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(clean(title), "UTF-8")
        val search = runCatching { tmdbGet("/tmdb/search?type=movie&q=$q") }.getOrNull() ?: return@withContext emptyList()
        val id = pick(title, JSONObject(search).optJSONArray("results"), tv = false)?.optInt("id") ?: return@withContext emptyList()
        val sim = runCatching { tmdbGet("/tmdb/similar/movie/$id") }.getOrNull() ?: return@withContext emptyList()
        val sArr = JSONObject(sim).optJSONArray("results") ?: return@withContext emptyList()
        (0 until minOf(sArr.length(), 12)).map { i ->
            val o = sArr.getJSONObject(i)
            Similar(
                title = o.optString("title"),
                poster = o.optString("poster_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w500$it" },
                year = o.optString("release_date").take(4).takeIf { it.length == 4 },
                id = o.optInt("id"),
            )
        }
    }
}
