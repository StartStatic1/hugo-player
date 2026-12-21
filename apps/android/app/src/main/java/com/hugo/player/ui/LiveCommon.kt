package com.hugo.player.ui

import android.app.ActivityManager
import android.content.Context
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.data.epg.EpgProgram
import com.hugo.player.player.StreamTypes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Selos de qualidade do canal agrupado no escopo da tela ("SD,HD,FHD"); vazio = não agrupado. */
fun liveVariantTags(c: ChannelEntity, group: String?): List<String> {
    if (!com.hugo.player.data.AppSettings.groupLiveQualities) return emptyList()
    val t = if (group == null) c.variantTagsAll else c.variantTags
    return t?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
}

/** Selo da linha: a MAIOR qualidade que o canal tem (tags vêm "SD,HD,FHD" — mostrar a 1ª enganava). */
fun bestQualityTag(tags: List<String>): String? {
    val rank = mapOf("SD" to 1, "HD" to 2, "FHD" to 3, "4K" to 4, "UHD" to 4)
    return tags.maxByOrNull { rank[it.uppercase()] ?: 0 }
}

/** Nome na lista: sem "FHD/HD/SD…" quando as qualidades viraram selos. */
fun liveRowName(c: ChannelEntity, group: String?): String =
    if (liveVariantTags(c, group).isNotEmpty()) com.hugo.player.data.LiveQuality.displayName(c.name) else c.name

/** De onde veio a lista que o player usa para zapear (mesma ordem/numeração da tela). */
data class LiveListSource(
    val playlistId: String,
    /** "__fav", "__rec", "__all" ou o nome da categoria */
    val filter: String,
    val query: String,
    val title: String,
)

/** Pedido do player ao vivo: canal + lista para CH+/-, números e lista lateral. */
data class LivePlayRequest(
    val source: LiveListSource,
    val channel: ChannelEntity,
    /** número (1-based) do canal na lista da tela */
    val number: Int,
    /** só favoritos/recentes: a lista inteira já vem pronta */
    val fixedList: List<ChannelEntity>? = null,
)

object LiveSession {
    @Volatile var current: LivePlayRequest? = null
    /** último canal assistido no player (a tela volta com o foco nele) */
    @Volatile var lastPlayedUrl: String? = null
}

object LiveFilters {
    const val FAV = "__fav"
    const val REC = "__rec"
    const val ALL = "__all"
    fun group(filter: String): String? = if (filter == FAV || filter == REC || filter == ALL) null else filter
    fun isCategory(filter: String): Boolean = group(filter) != null
}

/** Título da lista ao vivo para um filtro (mesmo texto da tela de canais). */
fun liveFilterTitle(filter: String, query: String = ""): String = when (filter) {
    LiveFilters.FAV -> "Favoritos"
    LiveFilters.REC -> "Recentes"
    LiveFilters.ALL -> "Todos"
    else -> filter
}.let { if (query.isNotBlank()) "Busca: $query" else it }

/**
 * Painel de canais do player: a categoria aberta no painel é a mesma lista que está
 * tocando (zap/numeração valem)? Só quando não é favoritos/recentes, não há busca
 * e a categoria aberta é o filtro ativo. Fora disso, escolher um canal troca a
 * lista ativa para a categoria aberta, sem sair do player.
 */
fun livePanelIsPlayingList(browsingFilter: String, activeFilter: String, activeQuery: String, fixedList: Boolean): Boolean =
    !fixedList && activeQuery.isBlank() && browsingFilter == activeFilter

/** Categoria que o painel abre mostrando: a do filtro ativo, ou a do canal tocando (Todos/Favoritos/Recentes/busca). */
fun livePanelInitialFilter(activeFilter: String, activeQuery: String, currentGroup: String): String = when {
    activeQuery.isBlank() && LiveFilters.isCategory(activeFilter) -> activeFilter
    currentGroup.isNotBlank() -> currentGroup
    else -> LiveFilters.ALL
}

/** Prévia ao vivo só em aparelhos com memória suficiente (Fire TV Lite / 1 GB fica sem). */
fun livePreviewAllowed(context: Context): Boolean {
    if (com.hugo.player.data.CrashLog.previewDisabled(context)) return false
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
    if (am.isLowRamDevice) return false
    val mi = ActivityManager.MemoryInfo()
    am.getMemoryInfo(mi)
    return mi.totalMem >= 1_300_000_000L && am.memoryClass >= 128
}

private val q4k = Regex("\\b(4k|uhd|2160p?)\\b", RegexOption.IGNORE_CASE)
private val qFhd = Regex("\\b(fhd|full ?hd|1080p?)\\b", RegexOption.IGNORE_CASE)
private val qHd = Regex("\\b(hd|720p?)\\b", RegexOption.IGNORE_CASE)
private val qSd = Regex("\\bsd\\b", RegexOption.IGNORE_CASE)
private val qHevc = Regex("\\b(h\\.?265|hevc)\\b", RegexOption.IGNORE_CASE)

/** Etiquetas de qualidade pelo nome do canal + formato do stream. */
/**
 * Selos do canal. O formato (TS/HLS) só aparece quando se sabe o que está TOCANDO de verdade
 * ([playing] = "TS"/"HLS"); a extensão da URL da lista não conta, porque o app pode cair no outro formato.
 */
fun qualityChips(c: ChannelEntity, videoHeight: Int = 0, playing: String? = null): List<String> {
    val out = ArrayList<String>()
    when {
        videoHeight >= 2000 -> out.add("4K")
        videoHeight >= 1000 -> out.add("FHD")
        videoHeight >= 700 -> out.add("HD")
        videoHeight in 1..699 -> out.add("SD")
        q4k.containsMatchIn(c.name) -> out.add("4K")
        qFhd.containsMatchIn(c.name) -> out.add("FHD")
        qHd.containsMatchIn(c.name) -> out.add("HD")
        qSd.containsMatchIn(c.name) -> out.add("SD")
    }
    if (videoHeight > 0) out.add("${videoHeight}p")
    if (qHevc.containsMatchIn(c.name)) out.add("H.265")
    playing?.let { out.add(it) }
    return out
}

/** "TS" / "HLS" de uma tentativa que está tocando (null = ainda não se sabe). */
fun playingFormat(url: String, forceHls: Boolean): String? = when {
    forceHls || StreamTypes.detect(url) == StreamTypes.Kind.HLS -> "HLS"
    StreamTypes.detect(url) == StreamTypes.Kind.TS -> "TS"
    else -> null
}

/** Xtream: mesmo canal em .ts <-> .m3u8 (alguns painéis só entregam um dos dois). */
fun liveAltVariant(url: String): String? {
    val q = url.indexOf('?').let { if (it < 0) url.length else it }
    val path = url.substring(0, q)
    val rest = url.substring(q)
    return when {
        path.endsWith(".ts", true) -> path.dropLast(3) + ".m3u8" + rest
        path.endsWith(".m3u8", true) -> path.dropLast(5) + ".ts" + rest
        else -> null
    }
}

fun formatHm(ms: Long): String = SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(ms))

/** Formato escolhido no painel de fonte do player ao vivo. */
enum class LiveFormat(val label: String) { AUTO("Automático"), TS("Forçar TS (.ts)"), HLS("Forçar HLS (.m3u8)") }

/** Uma tentativa de abrir o canal: URL + se força HLS (MIME m3u8). */
data class LiveAttempt(val url: String, val forceHls: Boolean)

/**
 * Lembra por servidor qual extensão funcionou (ex.: painel XUI que devolve página HTML no .m3u8
 * e só entrega vídeo no .ts). Assim o próximo canal do mesmo servidor já abre no formato certo.
 */
object LiveFormatMemory {
    private val preferred = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun host(url: String): String? = runCatching { java.net.URI(url).let { "${it.host}:${it.port}" } }.getOrNull()
    private fun ext(url: String): String? = when (StreamTypes.detect(url)) {
        StreamTypes.Kind.HLS -> "m3u8"; StreamTypes.Kind.TS -> "ts"; else -> null
    }
    fun preferredExt(url: String): String? = host(url)?.let { preferred[it] }
    fun remember(url: String) { val h = host(url) ?: return; val e = ext(url) ?: return; preferred[h] = e }
    fun clear() = preferred.clear()
}

/**
 * Ordem de tentativas para um canal ao vivo. No automático: TS (.ts) primeiro e HLS (.m3u8) de reserva,
 * a não ser que neste servidor o TS já tenha falhado e o HLS funcionado; sem extensão: detecta pelo conteúdo, depois HLS.
 */
fun liveAttempts(base: String, format: LiveFormat = LiveFormat.AUTO): List<LiveAttempt> {
    val kind = StreamTypes.detect(base)
    val alt = liveAltVariant(base)
    val ts = if (kind == StreamTypes.Kind.TS) base else if (kind == StreamTypes.Kind.HLS) alt else null
    val hls = if (kind == StreamTypes.Kind.HLS) base else if (kind == StreamTypes.Kind.TS) alt else null
    return when (format) {
        LiveFormat.TS -> listOf(LiveAttempt(ts ?: base, false))
        LiveFormat.HLS -> listOf(LiveAttempt(hls ?: base, true))
        LiveFormat.AUTO -> when {
            ts != null && hls != null -> {
                val tsFirst = LiveFormatMemory.preferredExt(base) != "m3u8"
                if (tsFirst) listOf(LiveAttempt(ts, false), LiveAttempt(hls, true)) else listOf(LiveAttempt(hls, true), LiveAttempt(ts, false))
            }
            else -> listOf(LiveAttempt(base, false), LiveAttempt(base, true))
        }
    }
}

/**
 * Falha de "formato" (vale tentar a outra variante): conteúdo não reconhecido / manifesto inválido
 * (painel devolvendo HTML), content-type errado ou HTTP 4xx do canal.
 */
fun isLiveFormatFailure(errorCode: Int, httpStatus: Int?): Boolean = when (errorCode) {
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> true
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> httpStatus != null && httpStatus in 400..499
    else -> false
}

/** Título-placeholder que alguns provedores mandam no XMLTV quando não há programação. */
fun isEpgPlaceholder(title: String): Boolean {
    val n = title.lowercase()
    return "no programmes" in n || "no programs" in n || "sem programação" in n
}

/** Programação para mostrar: só o que ainda não acabou, sem horários repetidos, em ordem. */
fun epgDisplayList(guide: List<EpgProgram>, fallback: List<EpgProgram>, now: Long): List<EpgProgram> {
    fun clean(list: List<EpgProgram>) = list.asSequence()
        .filter { it.stop > now && it.stop > it.start && !isEpgPlaceholder(it.title) }
        .distinctBy { it.start }
        .sortedBy { it.start }
        .toList()
    val base = clean(guide)
    return if (base.isNotEmpty()) base else clean(fallback)
}

/**
 * Prévia da 3ª coluna: caixa na largura toda da coluna; a altura é limitada para a programação ficar
 * com pelo menos ~3 linhas (ou ~38% da altura). O vídeo é sempre 16:9 ([videoWidth] x [videoHeight]);
 * se a caixa for mais baixa, corta no máximo ~11% em cima e embaixo. Só se nem assim couber, a caixa estreita.
 */
data class PreviewLayout(
    val boxWidth: Float, val boxHeight: Float,
    val videoWidth: Float, val videoHeight: Float,
    val cardHeight: Float, val pad: Float, val short: Boolean,
)

fun previewLayout(widthRaw: Float, heightRaw: Float): PreviewLayout {
    // medidas inválidas (0, infinito, NaN) não podem virar tamanho negativo/NaN no layout
    val widthDp = if (widthRaw.isFinite() && widthRaw > 0f) widthRaw.coerceAtMost(2000f) else 320f
    val heightDp = if (heightRaw.isFinite() && heightRaw > 0f) heightRaw.coerceAtMost(2000f) else 400f
    val short = heightDp < 440f
    val pad = if (short) 8f else 12f
    val card = if (short) 40f else 48f
    val inner = (widthDp - 2 * pad).coerceAtLeast(80f)
    val full = inner * 9f / 16f
    val epgMin = maxOf(if (short) 3 * 44f else 3 * 56f, heightDp * 0.38f)
    val cap = (heightDp - 3 * pad - card - epgMin).coerceAtLeast(60f)
    val minCrop = full * 0.78f
    return when {
        cap >= full -> PreviewLayout(inner, full, inner, full, card, pad, short)
        cap >= minCrop -> PreviewLayout(inner, cap, inner, full, card, pad, short)
        else -> {
            val vh = cap / 0.78f
            val vw = vh * 16f / 9f
            PreviewLayout(vw, cap, vw, vh, card, pad, short)
        }
    }
}

/**
 * Quantos chips do topo cabem (em ordem de prioridade) numa largura em dp.
 * [textLens] = nº de caracteres de cada chip; estimativa ~6.5dp/char (7.2 na TV) + ícone e margens.
 */
fun headerChipsThatFit(widthDp: Float, textLens: List<Int>, compact: Boolean): Int {
    val perChar = if (compact) 6.5f else 7.2f
    var used = 0f
    var n = 0
    for (len in textLens) {
        val w = 46f + minOf(len, 24) * perChar + 6f
        if (used + w > widthDp) break
        used += w; n++
    }
    return n
}

/** Tecla DIREITA do controle (só ao apertar, não ao soltar). */
fun liveDpadRight(keyCode: Int, isDown: Boolean): Boolean =
    isDown && keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT

/** Player ao vivo: ▲▼ trocam de canal só com a barra do canal visível (com ela escondida, o toque só a mostra). */
fun liveArrowZaps(bannerVisible: Boolean): Boolean = bannerVisible

/** Modos de tela do player ao vivo. */
enum class LiveScreenMode(val key: String, val label: String) {
    FIT("fit", "Ajustar"), FILL("fill", "Esticar"), ZOOM("zoom", "Zoom"), R16_9("16:9", "16:9"), R4_3("4:3", "4:3");
    companion object { fun from(key: String?): LiveScreenMode = entries.firstOrNull { it.key == key } ?: FIT }
}

/**
 * Tamanho (dp) da área do vídeo, centralizada na tela, para cada modo. [videoAspect] = largura/altura
 * real do vídeo (0 = ainda não se sabe -> 16:9).
 *  Ajustar: maior retângulo do formato do vídeo que cabe (tarjas pretas se preciso);
 *  Esticar: tela toda (deforma); Zoom: cobre a tela cortando as bordas (se o vídeo já tem o formato
 *  da tela, aproxima 20% para cortar tarjas embutidas); 16:9 / 4:3: força esse formato, centralizado.
 */
fun liveVideoRect(mode: LiveScreenMode, screenW: Float, screenH: Float, videoAspect: Float): Pair<Float, Float> {
    val w = if (screenW.isFinite() && screenW > 0f) screenW else 960f
    val h = if (screenH.isFinite() && screenH > 0f) screenH else 540f
    val va = if (videoAspect.isFinite() && videoAspect > 0.2f && videoAspect < 5f) videoAspect else 16f / 9f
    val sa = w / h
    fun fit(a: Float) = if (a > sa) w to w / a else h * a to h
    return when (mode) {
        LiveScreenMode.FIT -> fit(va)
        LiveScreenMode.FILL -> w to h
        LiveScreenMode.ZOOM -> {
            val cover = if (va > sa) h * va to h else w to w / va
            if (kotlin.math.abs(va - sa) / sa < 0.03f) cover.first * 1.2f to cover.second * 1.2f else cover
        }
        LiveScreenMode.R16_9 -> fit(16f / 9f)
        LiveScreenMode.R4_3 -> fit(4f / 3f)
    }
}
