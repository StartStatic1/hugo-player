package com.hugo.player.data

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.delay
import java.util.zip.GZIPInputStream

/**
 * Explicação curta do HTTP do provedor para o card da playlist.
 * 401/403 não provam sozinhos que venceu: também podem ser senha trocada,
 * limite de conexões ou bloqueio da internet/IP. A data conhecida de
 * vencimento, quando existe, é acrescentada pela tela de playlists.
 */
internal fun providerHttpMessage(code: Int): String = when (code) {
    401 -> "provedor recusou o login (401) — lista vencida ou usuário/senha trocados"
    403 -> "provedor bloqueou o acesso (403) — pode ser lista vencida, limite de conexões ou bloqueio desta internet"
    404 -> "servidor da lista não encontrado (404) — confira o link em Editar"
    410 -> "lista não existe mais no provedor (410) — pode ter vencido ou sido removida"
    429 -> "provedor pediu para esperar (429) — limite de pedidos/conexões; tente em alguns minutos"
    451 -> "provedor bloqueou o acesso nesta região/internet (451)"
    in 500..599 -> "servidor do provedor falhou ($code) — tente de novo mais tarde"
    else -> "provedor recusou a lista (HTTP $code) — confira se ela está ativa ou edite o link"
}

/**
 * Acesso direto do aparelho à player_api do provedor Xtream (lista, episódios).
 *
 * Antes tudo passava pelo nosso servidor (VPS), que vários provedores bloqueiam por IP
 * (403) — aí a lista caía no M3U completo no aparelho, bem mais pesado. Aqui o aparelho
 * pede as ações da player_api uma a uma, em sequência (nunca em paralelo, para não
 * estourar o limite de conexões do painel), lendo o JSON em streaming.
 *
 * Regras:
 * - credenciais saem do link da playlist e NUNCA vão para o log (só ação/contagem/erro);
 * - 429 (limite de pedidos): respeita o Retry-After, com espera crescente (2s/5s/15s),
 *   no máximo 3 tentativas por ação; esgotou, [RateLimitedException] — quem chama NÃO
 *   deve responder baixando o M3U completo (mais pesado ainda) nessa tentativa;
 * - qualquer outro erro HTTP/rede sobe na hora para quem chama decidir a reserva
 *   (servidor -> M3U local, com VPN/relay, no caso da lista).
 */
object XtreamDirect {

    /** Provedor pediu para esperar (429 mesmo depois das novas tentativas). */
    class RateLimitedException :
        Exception("o provedor pediu para esperar um pouco (limite de pedidos). Tente atualizar de novo em alguns minutos.")

    /** Erro HTTP do provedor no aparelho (só o código; nunca a URL). */
    class HttpException(val code: Int) : Exception(providerHttpMessage(code))

    /** Provedor respondeu uma página HTML em vez de JSON. */
    class HtmlResponseException : Exception("o provedor respondeu uma página HTML em vez de JSON")

    internal fun looksLikeHtml(head: String): Boolean {
        val t = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return t.startsWith("<!doctype html", ignoreCase = true) ||
            t.startsWith("<html", ignoreCase = true) ||
            t.startsWith("<head", ignoreCase = true) ||
            t.startsWith("<body", ignoreCase = true) ||
            t.startsWith("<title", ignoreCase = true)
    }

    /** Base + credenciais extraídas do link get.php/player_api.php da playlist. */
    data class Creds(val base: String, val user: String, val pass: String) {
        private fun seg(s: String): String = android.net.Uri.encode(s)

        /** Ao vivo: .ts (ou o direct_source que o painel mandar, quando houver). */
        fun liveUrl(streamId: String, directSource: String?): String =
            directSource?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?: "$base/live/${seg(user)}/${seg(pass)}/$streamId.ts"

        fun movieUrl(streamId: String, containerExtension: String?): String =
            "$base/movie/${seg(user)}/${seg(pass)}/$streamId.${ext(containerExtension)}"

        fun episodeUrl(episodeId: String, containerExtension: String?): String =
            "$base/series/${seg(user)}/${seg(pass)}/$episodeId.${ext(containerExtension)}"

        private fun ext(e: String?): String =
            e?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } } ?: "mp4"
    }

    /**
     * Credenciais do link da playlist; null = não é Xtream (mesmo critério de
     * [XtreamGroups.apiUrl]: get.php/player_api.php com username+password).
     * A base mantém o prefixo do caminho (ex.: http://host:8080/iptv), igual à player_api.
     */
    fun creds(playlistUrl: String?): Creds? {
        val url = playlistUrl?.takeIf { it.isNotBlank() } ?: return null
        if (XtreamGroups.apiUrl(url, "x") == null) return null
        val u = android.net.Uri.parse(url)
        val user = u.getQueryParameter("username")?.takeIf { it.isNotEmpty() } ?: return null
        val pass = u.getQueryParameter("password")?.takeIf { it.isNotEmpty() } ?: return null
        val base = url.substringBefore('?').substringBeforeLast('/')
        if (base.isEmpty()) return null
        return Creds(base, user, pass)
    }

    /** Link da player_api para a ação (+ query extra, ex.: "series_id=123"); null = não é Xtream. */
    fun apiUrl(playlistUrl: String, action: String, extraQuery: String? = null): String? =
        XtreamGroups.apiUrl(playlistUrl, action)?.let { if (extraQuery.isNullOrEmpty()) it else "$it&$extraQuery" }

    /** Só http(s) vira capa/logo (painel manda "" ou texto qualquer em stream_icon/cover). */
    fun imgOrNull(s: String?): String? =
        s?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }

    /** "01:02:03" / "45:10" -> segundos (info.duration dos episódios). */
    fun hmsToSecs(s: String?): Int? {
        val parts = s?.trim()?.split(':')?.map { it.trim().toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.any { it < 0 }) return null
        return parts.fold(0) { acc, x -> acc * 60 + x }.takeIf { it > 0 }
    }

    private val BACKOFF_MS = longArrayOf(2_000L, 5_000L, 15_000L)
    private const val MAX_ATTEMPTS = 3
    /** Teto da espera de um 429: Retry-After absurdo não trava a tela por minutos. */
    private const val MAX_WAIT_MS = 60_000L

    /** Retry-After em segundos ou data HTTP -> ms de espera; null = cabeçalho ausente/inválido. */
    fun retryAfterMs(header: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val h = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        h.toLongOrNull()?.let { return (it * 1000L).coerceAtLeast(0L) }
        return try {
            val f = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
            (f.parse(h)?.time?.minus(nowMs))?.coerceAtLeast(0L)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * GET numa ação da player_api, lendo a resposta em streaming com [parse].
     * Só o 429 tenta de novo (a resposta ainda não foi lida, então nada foi gravado);
     * erro no meio da leitura sobe para quem chama (repetir duplicaria itens).
     */
    suspend fun <T> fetch(
        playlistUrl: String,
        action: String,
        extraQuery: String? = null,
        parse: suspend (JsonReader) -> T,
    ): T {
        val url = apiUrl(playlistUrl, action, extraQuery)
            ?: throw IllegalArgumentException("não é Xtream: $action")
        val client = com.hugo.player.net.SecureNet.client.newBuilder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(75, java.util.concurrent.TimeUnit.SECONDS).build()
        var attempt = 0
        while (true) {
            attempt++
            val resp = client.newCall(
                okhttp3.Request.Builder().url(url)
                    .header("User-Agent", AppSettings.userAgent)
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "gzip")
                    .build()
            ).execute()
            if (resp.code == 429) {
                val retryAfter = resp.header("Retry-After")
                resp.close() // não segura a conexão durante a espera
                if (attempt >= MAX_ATTEMPTS) {
                    android.util.Log.w("Hugo", "player_api direta $action: 429 após $attempt tentativas")
                    throw RateLimitedException()
                }
                val wait = maxOf(BACKOFF_MS[attempt - 1], retryAfterMs(retryAfter) ?: 0L)
                    .coerceAtMost(MAX_WAIT_MS)
                android.util.Log.w("Hugo", "player_api direta $action: 429, esperando ${wait}ms (tentativa $attempt)")
                delay(wait)
                continue
            }
            resp.use {
                if (resp.code !in 200..299) throw HttpException(resp.code)
                val raw = resp.body?.byteStream() ?: throw HttpException(resp.code)
                val gz = resp.header("Content-Encoding")?.contains("gzip", ignoreCase = true) == true
                val input = java.io.BufferedInputStream(if (gz) GZIPInputStream(raw, 64 * 1024) else raw, 64 * 1024)
                input.mark(512)
                val peekBuf = ByteArray(512)
                val peekN = input.read(peekBuf)
                input.reset()
                if (peekN > 0 && looksLikeHtml(String(peekBuf, 0, peekN, Charsets.UTF_8))) {
                    throw HtmlResponseException()
                }
                val reader = JsonReader(input.bufferedReader(Charsets.UTF_8)).apply { isLenient = true }
                try {
                    return parse(reader)
                } finally {
                    try { reader.close() } catch (_: Exception) {}
                }
            }
        }
    }
}

/**
 * Valor escalar como texto (a player_api mistura número e texto no mesmo campo:
 * stream_id/category_id vêm ora 123, ora "123"). Objeto/array/null -> null (pulando o valor).
 */
fun JsonReader.nextScalarOrNull(): String? = when (peek()) {
    JsonToken.STRING, JsonToken.NUMBER -> nextString()
    JsonToken.BOOLEAN -> nextBoolean().toString()
    JsonToken.NULL -> { nextNull(); null }
    else -> { skipValue(); null }
}
