package com.hugo.player.data

import android.content.Context

/**
 * Memória persistente do comportamento do provedor (motor v11), por playlist/host:
 * - direto Xtream recusado com 403/451: pula o direto por [BLOCK_TTL_MS] e vai direto
 *   ao servidor -> M3U local (VPN/relay), sem martelar o provedor a cada atualização;
 *   sucesso limpa, prazo vencido tenta o direto de novo;
 * - EPG em modo aparelho (VPS bloqueada): persiste entre aberturas pelo mesmo prazo;
 * - validadores do M3U (ETag/Last-Modified) para download condicional (304 = sem mudança).
 * Nunca guarda URL, usuário ou senha — só playlistId, host e prazos/validadores.
 */
object ProviderMemory {
    const val BLOCK_TTL_MS = 6 * 3_600_000L

    fun isBlockCode(code: Int): Boolean = code == 403 || code == 451

    /** Prazo ainda valendo? Relógio mexido (prazo absurdamente no futuro) não bloqueia para sempre. */
    fun isActive(until: Long, now: Long): Boolean = until > now && until - now <= BLOCK_TTL_MS

    fun untilFrom(now: Long): Long = now + BLOCK_TTL_MS

    /** Host (com porta, se houver) do link; null se não der para ler. Nunca devolve credencial. */
    fun hostOf(url: String?): String? = try {
        val u = java.net.URI(url?.trim().orEmpty())
        val host = u.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (u.port > 0) "$host:${u.port}" else host
    } catch (_: Exception) {
        null
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("hugo_provider_memory", Context.MODE_PRIVATE)

    private fun directKey(playlistId: String, url: String?) = "directBlock:$playlistId:${hostOf(url) ?: "?"}"

    /** Direto Xtream desta playlist/host bloqueado recentemente (403/451 dentro do prazo)? */
    fun directBlocked(context: Context, playlistId: String, url: String?, now: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val key = directKey(playlistId, url)
        val until = p.getLong(key, 0L)
        if (until == 0L) return false
        if (!isActive(until, now)) {
            p.edit().remove(key).apply() // venceu: tenta o direto de novo
            return false
        }
        return true
    }

    fun markDirectBlocked(context: Context, playlistId: String, url: String?, now: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(directKey(playlistId, url), untilFrom(now)).apply()
    }

    fun clearDirectBlock(context: Context, playlistId: String, url: String?) {
        prefs(context).edit().remove(directKey(playlistId, url)).apply()
    }

    // ---------------- EPG: modo aparelho (VPS bloqueada) ----------------

    private fun epgKey(playlistId: String) = "epgDevice:$playlistId"

    fun epgDeviceMode(context: Context, playlistId: String, now: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val until = p.getLong(epgKey(playlistId), 0L)
        if (until == 0L) return false
        if (!isActive(until, now)) {
            p.edit().remove(epgKey(playlistId)).apply()
            return false
        }
        return true
    }

    fun markEpgDeviceMode(context: Context, playlistId: String, now: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(epgKey(playlistId), untilFrom(now)).apply()
    }

    fun clearEpgDeviceMode(context: Context, playlistId: String) {
        prefs(context).edit().remove(epgKey(playlistId)).apply()
    }

    // ---------------- M3U: ETag / Last-Modified ----------------

    data class Validators(val etag: String?, val lastModified: String?) {
        val isEmpty get() = etag.isNullOrBlank() && lastModified.isNullOrBlank()
    }

    /** Cabeçalhos do download condicional (vazio = download normal). */
    fun conditionalHeaders(v: Validators?): Map<String, String> {
        if (v == null || v.isEmpty) return emptyMap()
        val out = LinkedHashMap<String, String>()
        v.etag?.takeIf { it.isNotBlank() }?.let { out["If-None-Match"] = it }
        v.lastModified?.takeIf { it.isNotBlank() }?.let { out["If-Modified-Since"] = it }
        return out
    }

    /** Validadores guardados; só valem para o mesmo host de onde vieram. */
    fun m3uValidators(context: Context, playlistId: String, url: String?): Validators? {
        val p = prefs(context)
        if (p.getString("m3uHost:$playlistId", null) != (hostOf(url) ?: return null)) return null
        val v = Validators(p.getString("m3uEtag:$playlistId", null), p.getString("m3uModified:$playlistId", null))
        return v.takeUnless { it.isEmpty }
    }

    /**
     * Guarda os validadores da resposta que virou a lista atual. Resposta sem nenhum
     * validador apaga os antigos (senão um ETag velho geraria 304 para sempre).
     */
    fun saveM3uValidators(context: Context, playlistId: String, url: String?, etag: String?, lastModified: String?) {
        val host = hostOf(url)
        val v = Validators(etag?.trim()?.takeIf { it.isNotEmpty() }, lastModified?.trim()?.takeIf { it.isNotEmpty() })
        val e = prefs(context).edit()
        if (host == null || v.isEmpty) {
            e.remove("m3uHost:$playlistId").remove("m3uEtag:$playlistId").remove("m3uModified:$playlistId")
        } else {
            e.putString("m3uHost:$playlistId", host)
            if (v.etag == null) e.remove("m3uEtag:$playlistId") else e.putString("m3uEtag:$playlistId", v.etag)
            if (v.lastModified == null) e.remove("m3uModified:$playlistId") else e.putString("m3uModified:$playlistId", v.lastModified)
        }
        e.apply()
    }

    /** "Limpar" das Configurações: esquece bloqueios, modo EPG e validadores. */
    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
