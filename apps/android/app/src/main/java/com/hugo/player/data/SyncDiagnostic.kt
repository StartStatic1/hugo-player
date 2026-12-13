package com.hugo.player.data

import android.content.Context
import com.hugo.player.player.StreamTypes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Último erro ao carregar uma playlist, para Configurações > Diagnóstico.
 *
 * Antes, "provedor recusou no aparelho (403)" só existia na memória do card e no
 * Logcat: saindo do app, o motivo sumia e não dava para saber se era lista
 * vencida, bloqueio, limite ou rede. Aqui fica a cadeia de tentativas
 * (Xtream direto -> servidor -> M3U direto/VPN/rota alternativa), o código
 * HTTP final, o vencimento conhecido, o host e se o User-Agent era o padrão
 * ou um personalizado. NUNCA guarda URL completa, usuário, senha ou o valor
 * do User-Agent.
 */
object SyncDiagnostic {
    private const val PREFS = "hugo_sync_diagnostic"
    private const val KEY_LAST = "last"
    private const val KEY_LAST_PLAYLIST = "lastPlaylistId"

    data class Attempt(val route: String, val result: String)

    private val attempts = ConcurrentHashMap<String, MutableList<Attempt>>()

    fun begin(playlistId: String) {
        attempts[playlistId] = mutableListOf()
    }

    fun note(playlistId: String, route: String, result: String) {
        val list = attempts.getOrPut(playlistId) { mutableListOf() }
        synchronized(list) {
            val item = Attempt(route, sanitize(result))
            if (list.lastOrNull() != item) list.add(item)
            while (list.size > 12) list.removeAt(0)
        }
    }

    /** Sucesso: apaga o diagnóstico desta playlist (e o "último", se era dela). */
    fun clear(context: Context, playlistId: String) {
        attempts.remove(playlistId)
        val p = prefs(context)
        val e = p.edit().remove("pl:$playlistId")
        if (p.getString(KEY_LAST_PLAYLIST, null) == playlistId) e.remove(KEY_LAST).remove(KEY_LAST_PLAYLIST)
        e.apply()
    }

    fun clearAll(context: Context) {
        attempts.clear()
        prefs(context).edit().clear().apply()
    }

    fun read(context: Context): String? =
        prefs(context).getString(KEY_LAST, null)?.takeIf { it.isNotBlank() }

    fun recordError(context: Context, playlistId: String, playlistUrl: String?, error: Throwable) {
        val list = attempts.remove(playlistId)?.let { synchronized(it) { it.toList() } }.orEmpty()
        val expiry = runCatching { ListExpiry.get(context, playlistId) }.getOrNull()
        val text = format(
            now = System.currentTimeMillis(),
            playlistId = playlistId,
            host = ProviderMemory.hostOf(playlistUrl),
            cause = causeOf(error, expiry),
            expiryLabel = expiry?.label ?: "não informado/não verificado",
            userAgentKind = if (AppSettings.userAgent == StreamTypes.DEFAULT_USER_AGENT) "padrão do Hugo" else "personalizado",
            attempts = list,
        )
        prefs(context).edit()
            .putString("pl:$playlistId", text)
            .putString(KEY_LAST, text)
            .putString(KEY_LAST_PLAYLIST, playlistId)
            .apply()
    }

    internal fun format(
        now: Long,
        playlistId: String,
        host: String?,
        cause: String,
        expiryLabel: String,
        userAgentKind: String,
        attempts: List<Attempt>,
    ): String {
        val whenText = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("pt", "BR")).format(Date(now))
        return buildString {
            appendLine("Último erro ao carregar lista")
            appendLine("Quando: $whenText")
            appendLine("Playlist: $playlistId")
            appendLine("Servidor da lista (host): ${host ?: "não identificado"}")
            appendLine("Causa provável: ${sanitize(cause)}")
            appendLine("Vencimento conhecido: $expiryLabel")
            appendLine("User-Agent: $userAgentKind")
            if (attempts.isNotEmpty()) {
                appendLine("Tentativas:")
                attempts.forEach { appendLine("- ${it.route}: ${sanitize(it.result)}") }
            }
            append("Sem link, usuário ou senha neste registro.")
        }
    }

    /** Causa em linguagem clara; HTTP não prova vencimento sem a data do provedor. */
    internal fun causeOf(error: Throwable, expiry: ListExpiry.Info? = null): String {
        val raw = error.message.orEmpty()
        if (expiry?.level == ListExpiry.Level.EXPIRED && raw.contains("provedor", ignoreCase = true)) {
            return "${expiry.label.lowercase()} e o provedor recusou o acesso — renovar a lista ou editar o link"
        }
        return when {
            error is java.net.UnknownHostException || com.hugo.player.net.SecureNet.isDnsBlock(error) ->
                "sem conexão/DNS — o aparelho não achou o endereço da lista (internet, DNS/operadora ou host errado)"
            error is java.net.SocketTimeoutException ->
                "sem resposta do provedor (tempo esgotado) — rede lenta ou servidor fora"
            error is java.net.ConnectException ->
                "conexão recusada/sem rota até o servidor da lista"
            error is javax.net.ssl.SSLException ->
                "falha de certificado/HTTPS — confira data e hora do aparelho e o link"
            error is XtreamDirect.RateLimitedException ->
                "provedor pediu para esperar (429) — limite de pedidos/conexões"
            raw.isNotBlank() -> sanitize(raw)
            else -> "falha ao carregar (${error.javaClass.simpleName})"
        }
    }

    /** Remove qualquer URL/credencial que uma exceção de rede possa trazer na mensagem. */
    internal fun sanitize(text: String): String = text
        .replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "[link oculto]")
        .replace(Regex("(?i)(username|password|user|pass)=[^&\\s]+"), "$1=[oculto]")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(500)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
