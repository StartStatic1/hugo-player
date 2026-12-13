package com.hugo.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.ui.components.HugoColors
import kotlinx.coroutines.launch
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks

data class TrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    /** idioma (da tag do arquivo ou deduzido pelo nome da faixa: "Inglês", "English", "Eng"…) */
    val language: String? = null,
    /** está tocando/ligada agora (marca ✓ no menu) */
    val selected: Boolean = false,
    /** legenda "forçada" (só placas/falas estrangeiras): não serve como legenda completa */
    val forced: Boolean = false,
)

/**
 * Idioma de uma faixa. Usa a tag do arquivo; sem tag (ou "und"), deduz pelo nome da faixa.
 * Devolve código curto ("pt", "en", "es"…) ou null quando não dá para saber.
 */
fun inferLanguage(code: String?, label: String?): String? {
    val c = code?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it !in setOf("und", "null", "unknown", "zxx", "mul") }
    if (c != null) return c
    val l = " " + (label ?: "").lowercase().replace(Regex("[^a-zà-ú0-9]+"), " ") + " "
    return when {
        Regex(" (portugu[eê]s|portuguese|pt|ptbr|pt br|por|brasil|brazil|brasileiro|dublado|dub) ").containsMatchIn(l) -> "pt"
        Regex(" (ingl[eê]s|english|eng|en|ing) ").containsMatchIn(l) -> "en"
        Regex(" (espanhol|espa[nñ]ol|spanish|castellano|latino|spa|es) ").containsMatchIn(l) -> "es"
        Regex(" (franc[eê]s|fran[cç]ais|french|fre|fra) ").containsMatchIn(l) -> "fr"
        Regex(" (italiano|italian|ita) ").containsMatchIn(l) -> "it"
        Regex(" (alem[aã]o|deutsch|german|ger|deu) ").containsMatchIn(l) -> "de"
        Regex(" (japon[eê]s|japanese|jpn) ").containsMatchIn(l) -> "ja"
        Regex(" (coreano|korean|kor) ").containsMatchIn(l) -> "ko"
        else -> null
    }
}

private val forcedLabel = Regex("""forc|forç|forced""", RegexOption.IGNORE_CASE)
private fun isForced(f: Format): Boolean =
    (f.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 || forcedLabel.containsMatchIn(f.label.orEmpty())

private fun langName(code: String?): String? {
    if (code.isNullOrBlank()) return null
    val c = code.lowercase().substringBefore('-').substringBefore('_')
    return when (c) {
        "pt", "por" -> "Português"
        "en", "eng" -> "Inglês"
        "es", "spa" -> "Espanhol"
        "fr", "fra", "fre" -> "Francês"
        "de", "ger", "deu" -> "Alemão"
        "it", "ita" -> "Italiano"
        "ja", "jpn" -> "Japonês"
        "ko", "kor" -> "Coreano"
        "zh", "chi", "zho" -> "Chinês"
        "ru", "rus" -> "Russo"
        "ar", "ara" -> "Árabe"
        "und", "null", "unknown" -> null
        else -> code.uppercase()
    }
}

/** Rótulo legível; evita "Faixa 1" / "pt (pt)" / "en". */
private fun formatLabel(f: Format, index: Int, kind: String): String {
    val fromLabel = f.label?.trim()?.takeIf { it.isNotBlank() && !it.equals("und", true) }
    val fromLang = langName(f.language)
    return when {
        fromLabel != null && fromLang != null && !fromLabel.contains(fromLang, true) ->
            "$fromLang · $fromLabel"
        fromLang != null -> fromLang
        fromLabel != null -> fromLabel
        else -> "$kind ${index + 1}"
    }
}

/**
 * Muitos HLS de TV mandam uma "legenda" vazia/forçada sem texto útil.
 * Filtramos faixas de texto suspeitas para não poluir o menu.
 */
private fun isUsefulTextTrack(f: Format): Boolean {
    val lang = f.language?.lowercase()?.substringBefore('-')
    val label = f.label?.trim().orEmpty()
    // Sem idioma e sem label → quase sempre lixo de live
    if (lang.isNullOrBlank() && label.isBlank()) return false
    if (lang in setOf("und", "null", "unknown", "zxx")) return false
    // codecs de legenda vazia às vezes vêm sem sampleMimeType útil
    val mime = f.sampleMimeType?.lowercase().orEmpty()
    if (mime.contains("application/cea") || mime.contains("cea-608") || mime.contains("cea-708")) {
        // CEA em live BR quase nunca tem conteúdo real nas listas IPTV
        return false
    }
    return true
}

fun collectTrackOptions(tracks: Tracks): Pair<List<TrackOption>, List<TrackOption>> {
    val aud = mutableListOf<TrackOption>()
    val txt = mutableListOf<TrackOption>()
    for (gi in 0 until tracks.groups.size) {
        val g = tracks.groups[gi]
        for (ti in 0 until g.length) {
            if (!g.isTrackSupported(ti)) continue
            val f = g.getTrackFormat(ti)
            when (g.type) {
                C.TRACK_TYPE_AUDIO -> {
                    val lang = inferLanguage(f.language, f.label)
                    aud.add(TrackOption(gi, ti, formatLabel(f, ti, "Áudio"), lang, selected = g.isTrackSelected(ti)))
                }
                C.TRACK_TYPE_TEXT -> {
                    if (!isUsefulTextTrack(f)) continue
                    val forced = isForced(f)
                    val label = formatLabel(f, ti, "Legenda") + if (forced && !forcedLabel.containsMatchIn(f.label.orEmpty())) " (forçada)" else ""
                    txt.add(TrackOption(gi, ti, label, inferLanguage(f.language, f.label), selected = g.isTrackSelected(ti), forced = forced))
                }
            }
        }
    }
    return aud to txt
}

/** Idioma do áudio que está tocando (null = arquivo não informa). */
fun selectedAudioLanguage(tracks: Tracks): String? {
    for (g in tracks.groups) {
        if (g.type != C.TRACK_TYPE_AUDIO || !g.isSelected) continue
        for (i in 0 until g.length) if (g.isTrackSelected(i)) return g.getTrackFormat(i).let { inferLanguage(it.language, it.label) }
    }
    return null
}

/** Legenda automática só onde ela ajuda: versão legendada ([L]/LEG) ou áudio que sabidamente não é português. */
fun wantsAutoSubtitle(title: String, audioLanguage: String?): Boolean {
    val legendado = Regex("""\[\s*L\s*]|\bLEG\b|legendad[oa]""", RegexOption.IGNORE_CASE).containsMatchIn(title)
    if (legendado) return true
    val lang = audioLanguage ?: return false
    return !isPortuguese(lang)
}

/** pt, pt-BR, por, pob… */
fun isPortuguese(language: String?): Boolean =
    language?.lowercase()?.substringBefore('-')?.substringBefore('_') in setOf("pt", "por", "pob")

/** Faixa de legenda em português que já vem no arquivo (para ligar ao trocar o áudio). */
fun portugueseTextTrack(text: List<TrackOption>): TrackOption? =
    text.filterNot { it.forced }.let { full -> full.firstOrNull { isPortuguese(it.language) } ?: full.firstOrNull { it.label.startsWith("Português") } }

/**
 * Áudio escolhido é estrangeiro? Com idioma conhecido: não-português. Sem idioma: estrangeiro só se
 * outra faixa do arquivo for português (dual áudio "Português + faixa sem nome").
 */
fun isForeignAudio(picked: TrackOption, all: List<TrackOption>): Boolean {
    val lang = picked.language
    if (lang != null) return !isPortuguese(lang)
    return all.any { it !== picked && isPortuguese(it.language) }
}

/** Só mostra o botão se houver algo útil (2+ áudios ou legenda de verdade). */
fun hasUsefulTrackMenu(audio: List<TrackOption>, text: List<TrackOption>): Boolean =
    audio.size > 1 || text.isNotEmpty()

fun applyAudioTrack(player: Player, groupIndex: Int, trackIndex: Int) {
    val groups = player.currentTracks.groups
    if (groupIndex !in groups.indices) return
    val group = groups[groupIndex]
    if (trackIndex !in 0 until group.length) return
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        .apply {
            // idioma preferido também: se o vídeo for recarregado (ex.: legenda da internet), o áudio escolhido continua
            group.getTrackFormat(trackIndex).language?.takeIf { it.isNotBlank() && it != "und" }?.let { setPreferredAudioLanguage(it) }
        }
        .build()
}

fun applyTextTrack(player: Player, groupIndex: Int?, trackIndex: Int?) {
    val builder = player.trackSelectionParameters
        .buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)

    if (groupIndex == null || trackIndex == null) {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    } else {
        val groups = player.currentTracks.groups
        if (groupIndex !in groups.indices) return
        val group = groups[groupIndex]
        if (trackIndex !in 0 until group.length) return
        val format = group.getTrackFormat(trackIndex)
        builder
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        format.language?.takeIf { it.isNotBlank() }?.let { builder.setPreferredTextLanguage(it) }
    }
    player.trackSelectionParameters = builder.build()
}

/** Gradiente de foco do card (cor original violeta → rosa, igual ao painel do filme). */
private val TrackFocusGradient = Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF9333EA), Color(0xFFEC4899)))
private val TrackCyan = Color(0xFF22D3EE)

/**
 * Linha de opção da folha: selecionada = rosa cheio com ✓ à esquerda (template v6);
 * focada no D-pad = gradiente violeta→rosa + borda branca; demais = navy escuro.
 * O ✓ tem largura fixa para os rótulos alinharem com/sem seleção.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(label: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // linha focada sempre INTEIRA na tela: sem isso a selecionada (rosa) ficava
    // cortada na borda da rolagem, sem texto visível (print TV 13/12)
    val bringIntoView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .bringIntoViewRequester(bringIntoView)
            .onFocusChanged { if (it.isFocused) scope.launch { runCatching { bringIntoView.bringIntoView() } } }
            .clip(RoundedCornerShape(10.dp))
            .then(
                when {
                    focused -> Modifier.background(TrackFocusGradient).border(2.dp, Color.White, RoundedCornerShape(10.dp))
                    selected -> Modifier.background(HugoColors.Pink)
                    else -> Modifier.background(Color(0xFF1E293B))
                }
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.CenterStart) {
            if (selected) Text("✓", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Botão pequeno da sincronia (− / +). */
@Composable
private fun SyncButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (focused) Modifier.background(TrackFocusGradient).border(2.dp, Color.White, RoundedCornerShape(10.dp))
                else Modifier.background(Color(0xFF1E293B))
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

/** Legenda da internet (aparece embaixo das faixas do arquivo). */
data class ExternalRow(val label: String, val selected: Boolean = false, val onClick: () -> Unit)

/** Onde o D-pad pousa ao abrir o card. Só pode ser algo que realmente é desenhado. */
enum class TrackInitialFocus { AUDIO, TEXT, EXTERNAL, OFF, SEARCH, CLOSE }

/**
 * Causa do bug TV 13/12: filme com UM áudio (selecionado) e sem legenda no arquivo.
 * A linha de áudio só é desenhada com 2+ áudios, mas o foco inicial era reservado
 * para ela mesmo assim — o FocusRequester ficava sem dono, o card abria sem foco
 * nenhum e nenhuma seta chegava no "Buscar legenda na internet".
 * Sem nenhuma linha na lista, o foco inicial é o próprio botão de buscar.
 */
fun trackInitialFocus(
    audio: List<TrackOption>,
    text: List<TrackOption>,
    externalSelected: Boolean,
    hasExternal: Boolean,
    hasSearch: Boolean,
): TrackInitialFocus = when {
    audio.size > 1 -> TrackInitialFocus.AUDIO
    text.any { it.selected } -> TrackInitialFocus.TEXT
    externalSelected -> TrackInitialFocus.EXTERNAL
    text.isNotEmpty() || hasExternal -> TrackInitialFocus.OFF
    hasSearch -> TrackInitialFocus.SEARCH
    else -> TrackInitialFocus.CLOSE
}

/** Ajuste de sincronia (só para a legenda da internet). */
data class SubtitleSync(val label: String, val onShift: (Long) -> Unit, val onReset: () -> Unit)

/**
 * Áudio e legendas em folha lateral direita fina (template v6), desenhada sobre o vídeo
 * (não é janela de diálogo): o filme continua visível à esquerda e tocando.
 * Fecha no ✕, no Voltar (tratado por quem chama) ou tocando fora — o toque fora é
 * consumido aqui e NÃO atravessa para pausar/mostrar controles por baixo.
 * O estado da busca ("Buscando…", "não achou") fica numa faixa de altura fixa dentro
 * da folha, sem empurrar as opções. Foco inicial: opção selecionada (ou o ✕).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TrackPickerDialog(
    audio: List<TrackOption>,
    text: List<TrackOption>,
    onPickAudio: (TrackOption) -> Unit,
    onPickText: (TrackOption?) -> Unit,
    onDismiss: () -> Unit,
    external: List<ExternalRow> = emptyList(),
    /** null = sem busca (ex.: ao vivo) */
    onSearch: (() -> Unit)? = null,
    searchStatus: String? = null,
    /** legenda desligada agora (marca ✓ em "Desligada") */
    textOff: Boolean = false,
    /** null = sem legenda da internet ligada (não dá para ajustar) */
    sync: SubtitleSync? = null,
) {
    val initialFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    // onde o D-pad pousa ao abrir — só em item desenhado (ver trackInitialFocus)
    val initialKind = trackInitialFocus(audio, text, external.any { it.selected }, external.isNotEmpty(), onSearch != null)
    val focusAudio = if (initialKind == TrackInitialFocus.AUDIO) audio.firstOrNull { it.selected } ?: audio.firstOrNull() else null
    val focusText = if (initialKind == TrackInitialFocus.TEXT) text.firstOrNull { it.selected } else null
    val focusExternal = if (initialKind == TrackInitialFocus.EXTERNAL) external.firstOrNull { it.selected } else null
    val focusOff = initialKind == TrackInitialFocus.OFF
    LaunchedEffect(Unit) {
        // folha entra deslizando (AnimatedVisibility): tenta de novo até pousar,
        // senão o card abre sem foco visível no controle
        for (wait in listOf(160L, 340L, 600L)) {
            kotlinx.coroutines.delay(wait)
            if (runCatching { initialFocus.requestFocus() }.isSuccess) break
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 500.dp // celular paisagem; TV mantém respiro maior
        val sheetWidth = minOf(if (compact) 292.dp else 340.dp, maxWidth * 0.42f)
        // área fora da folha: toque fecha e é consumido (não pausa o vídeo por baixo)
        Box(
            Modifier.fillMaxSize().background(Color(0x73000000))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        )
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = if (compact) 24.dp else 28.dp, top = if (compact) 10.dp else 18.dp, bottom = if (compact) 10.dp else 18.dp)
                .fillMaxHeight()
                .width(sheetWidth)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0B0B22))
                .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(18.dp))
                // toque dentro da folha não fecha nem atravessa para o player
                // (pointerInput, não clickable: a folha não pode ser alvo de foco do D-pad)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 12.dp else 16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Áudio e legendas", color = Color.White, fontSize = if (compact) 17.sp else 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                val closeInteraction = remember { MutableInteractionSource() }
                val closeFocused by closeInteraction.collectIsFocusedAsState()
                Box(
                    Modifier.size(34.dp)
                        // ✕ sempre endereçável; ↓/← dele cai direto no "Buscar legenda"
                        // (a lista vazia no meio engolia a busca espacial do D-pad)
                        .focusRequester(closeFocus)
                        .then(if (initialKind == TrackInitialFocus.CLOSE) Modifier.focusRequester(initialFocus) else Modifier)
                        .then(if (onSearch != null) Modifier.focusProperties { down = searchFocus; left = searchFocus } else Modifier)
                        .clip(CircleShape)
                        .then(
                            if (closeFocused) Modifier.background(TrackFocusGradient).border(2.dp, Color.White, CircleShape)
                            else Modifier.background(Color(0x1AFFFFFF))
                        )
                        .clickable(interactionSource = closeInteraction, indication = null, onClick = onDismiss)
                        .semantics { contentDescription = "Fechar" },
                    contentAlignment = Alignment.Center,
                ) { Text("✕", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
            // → de qualquer linha da lista vai pro botão "Buscar legenda" embaixo
            // (no controle é natural apertar pro lado; busca espacial não achava)
            val toSearch = if (onSearch != null) Modifier.focusProperties { right = searchFocus } else Modifier
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    // ↓ saindo da lista cai direto no "Buscar legenda" (sempre alcançável no controle)
                    .focusGroup()
                    .focusProperties {
                        // sair da lista pra baixo cai no "Buscar legenda" (down no grupo
                        // não valia pros filhos; quem manda na saída é o exit)
                        exit = { if (onSearch != null && it == FocusDirection.Down) searchFocus else FocusRequester.Default }
                    }
            ) {
                Text("ÁUDIO", color = TrackCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(6.dp))
                if (audio.size > 1) {
                    audio.forEach { opt ->
                        TrackRow(
                            opt.label, selected = opt.selected,
                            modifier = toSearch.then(if (opt == focusAudio) Modifier.focusRequester(initialFocus) else Modifier),
                        ) { onPickAudio(opt) }
                        Spacer(Modifier.height(5.dp))
                    }
                } else {
                    Text("Só uma faixa de áudio" + (audio.firstOrNull()?.let { " (${it.label})" } ?: ""), color = Color(0xFFCBD5E1), fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text("LEGENDA", color = TrackCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(6.dp))
                if (text.isEmpty() && external.isEmpty()) {
                    Text("Este conteúdo não tem legendas no arquivo", color = Color(0xFFCBD5E1), fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                }
                if (text.isNotEmpty() || external.isNotEmpty()) {
                    TrackRow(
                        "Desligada", selected = textOff,
                        modifier = toSearch.then(if (focusOff) Modifier.focusRequester(initialFocus) else Modifier),
                    ) { onPickText(null) }
                    Spacer(Modifier.height(5.dp))
                    text.forEach { opt ->
                        TrackRow(
                            opt.label, selected = opt.selected,
                            modifier = toSearch.then(if (opt == focusText) Modifier.focusRequester(initialFocus) else Modifier),
                        ) { onPickText(opt) }
                        Spacer(Modifier.height(5.dp))
                    }
                    external.forEach { row ->
                        TrackRow(
                            row.label, selected = row.selected,
                            modifier = toSearch.then(if (row == focusExternal) Modifier.focusRequester(initialFocus) else Modifier),
                            onClick = row.onClick,
                        )
                        Spacer(Modifier.height(5.dp))
                    }
                }
                if (sync != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("SINCRONIA DA LEGENDA", color = TrackCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(2.dp))
                    Text("Atrasada? use +. Adiantada? use −.  Agora: ${sync.label}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SyncButton("−1s", Modifier.weight(1f)) { sync.onShift(-1000) }
                        SyncButton("−0,25", Modifier.weight(1f)) { sync.onShift(-250) }
                        SyncButton("+0,25", Modifier.weight(1f)) { sync.onShift(250) }
                        SyncButton("+1s", Modifier.weight(1f)) { sync.onShift(1000) }
                    }
                    Spacer(Modifier.height(6.dp))
                    SyncButton("Zerar (${sync.label})", Modifier.fillMaxWidth()) { sync.onReset() }
                }
            }
            // buscar legenda SEMPRE visível (faixa fixa fora da rolagem, acima do rodapé):
            // mesmo com faixa no arquivo ou legenda ligada, dá para procurar outra
            if (onSearch != null) {
                Spacer(Modifier.height(8.dp))
                TrackRow(
                    if (external.isEmpty()) "Buscar legenda na internet" else "Buscar outra legenda na internet",
                    modifier = Modifier
                        .focusProperties {
                            // ↑/← volta pra lista; se o foco inicial é este botão
                            // (lista vazia), volta pro ✕
                            val back = if (initialKind == TrackInitialFocus.SEARCH) closeFocus else initialFocus
                            up = back; left = back
                        }
                        .focusRequester(searchFocus)
                        .then(if (initialKind == TrackInitialFocus.SEARCH) Modifier.focusRequester(initialFocus) else Modifier),
                    onClick = onSearch,
                )
                Box(Modifier.fillMaxWidth().height(28.dp).padding(top = 3.dp), contentAlignment = Alignment.CenterStart) {
                    searchStatus?.let { status ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (status.contains("Buscando") || status.contains("Baixando")) {
                                CircularProgressIndicator(color = TrackCyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(status, color = Color(0xFFFBBF24), fontSize = 12.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Fecha no ✕, no Voltar ou tocando fora.", color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
