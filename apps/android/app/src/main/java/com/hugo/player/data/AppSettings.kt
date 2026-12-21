package com.hugo.player.data

import android.content.Context
import android.content.SharedPreferences
import com.hugo.player.player.StreamTypes

/** Configurações do app (SharedPreferences "hugo", o mesmo arquivo da ativação). */
object AppSettings {
    private const val PREFS = "hugo"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    val isReady get() = ::prefs.isInitialized

    /** Padrão da validade da lista no aparelho (quem já escolheu outra em Configurações continua com a sua). */
    const val DEFAULT_CATALOG_TTL_HOURS = 48
    val CATALOG_TTL_OPTIONS = listOf(6, 12, 24, 48)

    /** A lista guardada ainda vale? (tem itens, já foi baixada e está dentro da validade escolhida) */
    fun isCatalogFresh(total: Int, syncedAt: Long?, now: Long, ttlHours: Int): Boolean =
        total > 0 && syncedAt != null && syncedAt <= now && now - syncedAt < ttlHours * 3_600_000L

    /** Fundo da legenda: "none" (só contorno, padrão), "translucent" ou "black". */
    var subtitleBackground: String
        get() = (if (isReady) prefs.getString("subtitleBackground", null) else null)?.takeIf { it in SUBTITLE_BACKGROUNDS } ?: "none"
        set(v) { prefs.edit().putString("subtitleBackground", v).apply() }
    val SUBTITLE_BACKGROUNDS = listOf("none", "translucent", "black")

    /** Validade do cache do catálogo em disco, em horas. */
    var catalogTtlHours: Int
        get() = if (isReady) prefs.getInt("catalogTtlHours", DEFAULT_CATALOG_TTL_HOURS) else DEFAULT_CATALOG_TTL_HOURS
        set(v) { prefs.edit().putInt("catalogTtlHours", v).apply() }

    /** User-Agent único: vale para lista, EPG e player (o provedor vê sempre o mesmo). */
    var userAgent: String
        get() = (if (isReady) prefs.getString("userAgent", null) else null)?.takeIf { it.isNotBlank() } ?: StreamTypes.DEFAULT_USER_AGENT
        set(v) { prefs.edit().putString("userAgent", v.trim()).apply() }

    /** Formato dos canais ao vivo em listas Xtream: "m3u8" (HLS) ou "ts". */
    var liveFormat: String
        get() = if (isReady) prefs.getString("liveFormat", "m3u8") ?: "m3u8" else "m3u8"
        set(v) { prefs.edit().putString("liveFormat", if (v == "ts") "ts" else "m3u8").apply() }

    /** Modo de tela do player ao vivo ("fit", "fill", "zoom", "16:9", "4:3"); padrão Ajustar. */
    var liveScreenMode: String
        get() = if (isReady) prefs.getString("liveScreenMode", "fit") ?: "fit" else "fit"
        set(v) { prefs.edit().putString("liveScreenMode", v).apply() }

    /** Abrir automaticamente a última playlist ao iniciar. */
    var autoOpenLastPlaylist: Boolean
        // padrão desligado: quem não mexeu continua vendo a lista de playlists ao abrir o app
        get() = if (isReady) prefs.getBoolean("autoOpenLastV2", false) else false
        set(v) { prefs.edit().putBoolean("autoOpenLastV2", v).apply() }

    /** DNS seguro: "auto" (padrão: só quando a operadora não acha o endereço), "on" (sempre) ou "off". */
    var secureDns: String
        get() = (if (isReady) prefs.getString("secureDns", null) else null)?.takeIf { it in listOf("auto", "on", "off") } ?: "auto"
        set(v) { val m = if (v in listOf("auto", "on", "off")) v else "auto"; prefs.edit().putString("secureDns", m).apply(); com.hugo.player.net.SecureDns.mode = m; com.hugo.player.net.SecureDns.clearCache() }

    /** Priorizar IPv4 nos streams (padrão ligado): IPv4 antes do IPv6 ao conectar. */
    var preferIpv4: Boolean
        get() = if (isReady) prefs.getBoolean("preferIpv4", true) else true
        set(v) { prefs.edit().putBoolean("preferIpv4", v).apply(); com.hugo.player.net.SecureDns.preferIpv4 = v; com.hugo.player.net.SecureDns.clearCache() }

    /** Idioma do app: "pt" (padrão), "en" ou "es". */
    var language: String
        get() = (if (isReady) prefs.getString("appLanguage", null) else null)?.takeIf { it in listOf("pt", "en", "es") } ?: "pt"
        set(v) { prefs.edit().putString("appLanguage", if (v in listOf("pt", "en", "es")) v else "pt").apply() }

    var lastPlaylistId: String?
        get() = if (isReady) prefs.getString("lastPlaylistId", null) else null
        set(v) { prefs.edit().putString("lastPlaylistId", v).apply() }

    var lastPlaylistName: String?
        get() = if (isReady) prefs.getString("lastPlaylistName", null) else null
        set(v) { prefs.edit().putString("lastPlaylistName", v).apply() }

    /** Link próprio de EPG (XMLTV) por playlist, persistido: vale mesmo reabrindo direto na lista. */
    fun epgLink(playlistId: String): String? =
        if (isReady) prefs.getString("epgLink_$playlistId", null)?.takeIf { it.isNotBlank() } else null

    fun setEpgLink(playlistId: String, url: String?) {
        if (!isReady) return
        prefs.edit().apply { if (url.isNullOrBlank()) remove("epgLink_$playlistId") else putString("epgLink_$playlistId", url) }.apply()
    }

    var lastPlaylistUrl: String?
        get() = if (isReady) prefs.getString("lastPlaylistUrl", null) else null
        set(v) { prefs.edit().putString("lastPlaylistUrl", v).apply() }

    /** Ao vivo: juntar o mesmo canal em SD/HD/FHD/4K numa linha só (padrão ligado). */
    var groupLiveQualities: Boolean
        get() = if (isReady) prefs.getBoolean("groupLiveQualities", true) else true
        set(v) { prefs.edit().putBoolean("groupLiveQualities", v).apply() }

    /** Qualidade que abre primeiro num canal agrupado: "best", "FHD", "HD" ou "SD". */
    var preferredLiveQuality: String
        get() = (if (isReady) prefs.getString("preferredLiveQuality", null) else null)?.takeIf { v -> LiveQuality.PREFERRED.any { it.first == v } } ?: "best"
        set(v) { prefs.edit().putString("preferredLiveQuality", v).apply() }

    /** Última qualidade escolhida para um canal agrupado (rótulo "FHD", "HD 2"…). */
    fun rememberedLiveQuality(playlistId: String, channelKey: String): String? =
        if (isReady) prefs.getString("liveQ:$playlistId:$channelKey", null) else null

    fun rememberLiveQuality(playlistId: String, channelKey: String, label: String) {
        if (isReady) prefs.edit().putString("liveQ:$playlistId:$channelKey", label).apply()
    }

    /** Marca de "repetidos já calculados" desta playlist (some a cada atualização da lista). */
    fun isDedupReady(playlistId: String): Boolean = isReady && prefs.getBoolean("dedupV1:$playlistId", false)
    fun setDedupReady(playlistId: String, ready: Boolean) {
        if (!isReady) return
        prefs.edit().apply { if (ready) putBoolean("dedupV1:$playlistId", true) else remove("dedupV1:$playlistId") }.apply()
    }
}
