package com.hugo.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.TmdbClient
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.player.PlaybackRequest
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoCompactDialog
import com.hugo.player.ui.components.HugoPillButton
import com.hugo.player.ui.components.HugoGradient
import com.hugo.player.ui.components.HugoLogo
import com.hugo.player.ui.components.hugoBackdrop
import com.hugo.player.ui.components.lazyFocusRestore

// ── Direção B (mockup hugo-b-detalhe-serie): navy quase preto, vidro escuro,
//    violeta → rosa no foco/ação principal, ciano nos detalhes. ──────────────
private val Violet = Color(0xFF8B5CF6)
private val Pink = Color(0xFFEC4899)
private val Cyan = Color(0xFF22D3EE)
private val Glass = Color(0xB312142E)
private val GlassBorder = Color(0xFF8B5CF6).copy(alpha = 0.38f)
private val Muted = Color(0xFFA7B0C4)
private val Dim = Color(0xFF7C869E)
private val Gold = Color(0xFFFBBF24)
private val FocusGradient = Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFC026D3), Pink))

internal fun episodeTitle(ep: ChannelEntity): String = cleanEpisodeTitle(ep.name, ep.seriesName)

/** Botão de vidro focável (D-pad): foco = gradiente violeta→rosa + borda clara. */
@Composable
private fun GlassButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.White,
    active: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    fontSize: Int = 15,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused && enabled) 1.04f else 1f, label = "glassBtnScale")
    val shape = RoundedCornerShape(13.dp)
    Row(
        modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(shape)
            .then(
                when {
                    focused && enabled -> Modifier.background(HugoGradient)
                    active -> Modifier.background(Pink.copy(alpha = 0.28f))
                    else -> Modifier.background(Glass)
                }
            )
            .border(if (focused && enabled) 2.dp else 1.dp, if (focused && enabled) Color.White else if (active) Pink.copy(alpha = 0.7f) else GlassBorder, shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (focused) Color.White else iconTint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, color = Color.White, fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Botão grande em gradiente do painel direito: "Continuar E03" + título do episódio. */
@Composable
private fun ContinueButton(
    label: String,
    subtitle: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp? = null,
    fontSize: Float = 19f,
    subtitleSize: Float = 13f,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused && enabled) 1.03f else 1f, label = "continueScale")
    val shape = RoundedCornerShape(15.dp)
    val btnH = height ?: if (subtitle != null) 66.dp else 56.dp
    Row(
        modifier
            .height(btnH)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(shape)
            .background(FocusGradient)
            .border(if (focused && enabled) 2.dp else 1.dp, if (focused && enabled) Color.White else Color.White.copy(alpha = 0.35f), shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(btnH * 0.55f).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(btnH * 0.34f))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = Color.White, fontSize = fontSize.sp, lineHeight = (fontSize * 1.15f).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = subtitleSize.sp, lineHeight = (subtitleSize * 1.15f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BackChip(onBack: () -> Unit, size: Dp = 42.dp) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .then(if (focused) Modifier.background(HugoGradient) else Modifier.background(Glass))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else GlassBorder, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun SeriesDetailScreen(
    playlistId: String,
    seriesName: String,
    onPlay: (PlaybackRequest) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { CatalogRepository.get(context) }
    var episodes by remember { mutableStateOf<List<ChannelEntity>?>(null) }
    // sinopse/duração por URL do episódio (quando o servidor manda)
    var meta by remember { mutableStateOf<Map<String, EpisodeMeta>>(emptyMap()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var selectedSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    var info by remember { mutableStateOf<TmdbClient.Info?>(null) }
    val favKey = remember(seriesName) { "series:$playlistId:$seriesName" }
    var isFav by remember { mutableStateOf(WatchHistory.isFavorite(context, favKey)) }
    val firstEpisodeFocus = remember { FocusRequester() }
    var isWide by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()

    // versões dublada/legendada (mesma série) — a escolha fica guardada por série
    var twin by remember { mutableStateOf<com.hugo.player.data.db.SeriesTwinEntity?>(null) }
    var activeName by rememberSaveable(seriesName) { mutableStateOf<String?>(null) }
    LaunchedEffect(playlistId, seriesName) {
        val t = runCatching { repo.seriesTwinOf(playlistId, seriesName) }.getOrNull()
        twin = t
        if (activeName == null) activeName = t?.let { SeriesVersionPrefs.choice(context, playlistId, it) } ?: seriesName
    }
    LaunchedEffect(seriesName) { info = TmdbClient.searchTv(seriesName) }

    LaunchedEffect(playlistId, activeName) {
        val name = activeName ?: return@LaunchedEffect
        episodes = null; meta = emptyMap(); errorMsg = null
        val loaded = com.hugo.player.data.SeriesEpisodes.load(context, playlistId, name)
        meta = loaded.meta.mapValues { (_, m) -> EpisodeMeta(m.plot, m.durationSecs) }
        errorMsg = loaded.error
        episodes = loaded.episodes
    }
    val bySeason = remember(episodes) { episodes.orEmpty().groupBy { it.season ?: 1 }.toSortedMap() }
    LaunchedEffect(bySeason) { if (selectedSeason == null || selectedSeason !in bySeason.keys) selectedSeason = bySeason.keys.firstOrNull() }
    LaunchedEffect(selectedSeason) { if (selectedSeason != null) listState.scrollToItem(0) }
    // TV/tela larga: começa no 1º episódio; celular em pé não (o topo sumiria)
    var initialFocusDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(episodes != null) {
        // só na 1ª carga (trocar Dublado/Legendado não tira o foco do botão)
        if (episodes != null && !initialFocusDone) { initialFocusDone = true; kotlinx.coroutines.delay(100); if (isWide) runCatching { firstEpisodeFocus.requestFocus() } }
    }

    val poster = info?.poster ?: episodes?.firstOrNull { !it.logo.isNullOrBlank() }?.logo
    val seasonEps = selectedSeason?.let { bySeason[it] }.orEmpty()

    // assistidos / progresso parcial — relê ao voltar do player
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val watched = remember(resumeTick) { WatchHistory.watchedKeys(context) }
    val partial = remember(resumeTick) { WatchHistory.progressFractions(context) }

    val shownName = activeName ?: seriesName

    fun play(ep: ChannelEntity) {
        val ordered = com.hugo.player.data.SeriesEpisodes.ordered(episodes.orEmpty())
        val idx = ordered.indexOf(ep)
        // playlistId + pôster também nos próximos episódios (senão somem do "Continuar assistindo")
        val queue = ordered.drop(idx + 1).take(50).map { PlaybackRequest(url = it.url, title = shownName, subtitle = epLabel(it), isLive = false, playlistId = playlistId, logo = poster) }
        onPlay(PlaybackRequest(url = ep.url, title = shownName, subtitle = epLabel(ep), isLive = false, queue = queue, playlistId = playlistId, logo = poster))
    }

    // foco: última linha de episódio focada (restauração manual, sem focusRestorer)
    var lastEp by rememberSaveable(selectedSeason) { mutableIntStateOf(0) }
    val playFocus = remember { FocusRequester() }
    val favFocus = remember { FocusRequester() }
    // foco explícito da coluna central (TV): a busca espacial sozinha não
    // atravessava episódio -> temporada -> Dublado/Legendado (print Solo Leveling)
    val versionFocus = remember { listOf(FocusRequester(), FocusRequester()) }
    val seasonFocus = remember(bySeason.keys.toList()) { bySeason.keys.associateWith { FocusRequester() } }
    val selectedSeasonFocus = selectedSeason?.let { seasonFocus[it] }
    val activeVersionFocus = if (twin != null && activeName == twin!!.legName) versionFocus[1] else versionFocus[0]
    var synopsisOpen by rememberSaveable { mutableStateOf(false) }
    val seasonList = selectedSeason?.let { bySeason[it] }.orEmpty()
    val firstUnwatched = seasonList.firstOrNull { WatchHistory.contentKey(playlistId, it.url) !in watched } ?: seasonList.firstOrNull()
    val episodeVisible = { runCatching { listState.layoutInfo.visibleItemsInfo.any { it.index == lastEp } }.getOrDefault(false) }
    // "Continuar" quando já há progresso/assistido nesta temporada; senão "Assistir"
    val continueTarget = firstUnwatched
    val hasProgress = continueTarget != null && (
        WatchHistory.contentKey(playlistId, continueTarget.url) in partial ||
            seasonList.any { WatchHistory.contentKey(playlistId, it.url) in watched }
        )
    val continueLabel = continueTarget?.let {
        val code = "E%02d".format(it.episode ?: (seasonList.indexOf(it) + 1))
        if (hasProgress) "Continuar $code" else "Assistir $code"
    } ?: "Assistir"
    val continueSubtitle = continueTarget?.let { episodeTitle(it).ifBlank { null } }

    fun toggleFav() {
        isFav = WatchHistory.toggleFavorite(context, favKey)
        if (isFav) WatchHistory.saveFavoriteMeta(context, favKey, seriesName, "", poster, playlistId)
    }

    @Composable
    fun Poster(modifier: Modifier = Modifier) {
        val shape = RoundedCornerShape(16.dp)
        Box(
            modifier.aspectRatio(2f / 3f).clip(shape)
                .border(1.dp, Violet.copy(alpha = 0.65f), shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF1E1B3A), Color(0xFF0D0F24)))),
            contentAlignment = Alignment.Center,
        ) {
            if (poster != null) {
                SubcomposeAsyncImage(model = poster, contentDescription = shownName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Movie, null, tint = Violet.copy(alpha = 0.7f), modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(shownName, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /**
     * Coluna esquerda do mockup: pôster, título, ano/nota/temporadas, gêneros,
     * chips, Favoritar logo abaixo dos metadados (não ancorado embaixo).
     * Em paisagem [fillHeight] cabe na altura recebida sem rolagem: pôster
     * limitado por [posterMaxH] e título máx. 2 linhas com fonte pela escala [s].
     */
    @Composable
    fun LeftColumn(
        modifier: Modifier = Modifier, s: Float = 1f,
        fillHeight: Boolean = false, posterMaxH: Dp = 1000.dp,
    ) {
        val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
        BoxWithConstraints(modifier) {
            // com erro para mostrar, o pôster encolhe e o botão continua visível
            val effectivePosterMaxH = if (errorMsg != null) posterMaxH * 0.72f else posterMaxH
            val posterW = if (fillHeight) {
                minOf(maxWidth.value, effectivePosterMaxH.value * 2f / 3f).dp
            } else maxWidth
            Column(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
                Poster(Modifier.width(posterW).align(Alignment.CenterHorizontally))
                Spacer(Modifier.height((16f * s).coerceAtLeast(8f).dp))
                val titleSp = (25f * s).coerceIn(17f, 25f)
                Text(
                    shownName, color = Color.White, fontSize = titleSp.sp, lineHeight = (titleSp * 1.16f).sp,
                    fontWeight = FontWeight.Bold, maxLines = if (fillHeight) 2 else 3, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height((8f * s).dp))
                if (info?.year != null || info?.rating != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        info?.year?.let {
                            Text(it, color = Muted, fontSize = (14f * fs).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (info?.rating != null) Text("  •  ", color = Dim, fontSize = (14f * fs).sp, maxLines = 1)
                        }
                        info?.rating?.let {
                            Icon(Icons.Default.Star, null, tint = Gold, modifier = Modifier.size((16f * s).coerceAtLeast(13f).dp))
                            Spacer(Modifier.width(4.dp))
                            Text(it, color = Color.White, fontSize = (14f * fs).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                }
                // temporadas em linha própria: cabe inteiro, sem virar "1 temp…"
                Text(
                    when {
                        episodes == null -> "Carregando…"
                        bySeason.size == 1 -> "1 temporada"
                        else -> "${bySeason.size} temporadas"
                    },
                    color = Muted, fontSize = (14f * fs).sp, lineHeight = (17f * fs).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // gêneros já estão nas linhas do painel de sinopse; em altura
                // baixa saem daqui para o Favoritar continuar visível
                if (s >= 0.78f) {
                    info?.genres?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it.replace(", ", " • "), color = Muted, fontSize = (14f * fs).sp, lineHeight = (17f * fs).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height((12f * s).coerceAtLeast(8f).dp))
                GlassButton(
                    label = if (isFav) "Favorito" else "Favoritar",
                    icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    iconTint = Pink,
                    active = isFav,
                    height = (46f * s).coerceIn(38f, 46f).dp,
                    fontSize = (15f * fs).toInt().coerceAtLeast(12),
                    onClick = { toggleFav() },
                    modifier = Modifier.focusRequester(favFocus).then(
                        if (!isWide) Modifier else Modifier.focusProperties {
                            right = if (episodeVisible()) firstEpisodeFocus else FocusRequester.Default
                        }
                    ),
                )
                errorMsg?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = Color(0xFFFCA5A5), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /**
     * Painel SINOPSE de vidro (coluna direita do mockup; reusado nas larguras
     * menores). Em paisagem [fillHeight] o painel ocupa a altura toda sem
     * rolagem: a sinopse ganha as linhas que sobram (ellipsis) e o botão
     * Continuar fica sempre visível embaixo (Favoritar mora na coluna esquerda).
     */
    @Composable
    fun SynopsisPanel(
        modifier: Modifier = Modifier, showActions: Boolean = true,
        continueLeftToEpisodes: Boolean = true, s: Float = 1f, fillHeight: Boolean = false,
    ) {
        val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
        val shape = RoundedCornerShape(18.dp)
        Column(
            modifier.clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
                .padding(
                    horizontal = (20f * s).coerceAtLeast(13f).dp,
                    vertical = (18f * s).coerceAtLeast(11f).dp,
                ),
        ) {
            Text("SINOPSE", color = Cyan, fontSize = (13f * fs).sp, lineHeight = (16f * fs).sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(Modifier.height((6f * s).dp))
            Box(Modifier.width(44.dp).height(2.dp).clip(RoundedCornerShape(50)).background(HugoGradient))
            Spacer(Modifier.height((10f * s).coerceAtLeast(6f).dp))
            // sinopse: no painel mostra algumas linhas; "mais…" abre o popup fino
            // com o texto inteiro (antes expandia inline e cortava na altura da tela)
            FocusSurface(
                onClick = { if (info?.overview != null) synopsisOpen = true },
                color = Color.Transparent, focusedColor = Color(0x1AFFFFFF), focusScale = 1f,
                shape = RoundedCornerShape(10.dp),
                modifier = if (fillHeight) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth(),
            ) { focused ->
                @Composable
                fun SynopsisText(lines: Int) {
                    Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                        Text(
                            info?.overview ?: "Sinopse não disponível.",
                            color = Color(0xFFD5DAE8), fontSize = (15f * fs).sp, lineHeight = (15f * fs * 1.42f).sp,
                            maxLines = lines, overflow = TextOverflow.Ellipsis,
                        )
                        if (info?.overview != null) {
                            Spacer(Modifier.height(4.dp))
                            Text("mais…", color = if (focused) Color.White else Cyan, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
                if (fillHeight) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val lineH = 15f * fs * 1.42f
                        val fits = ((maxHeight.value - if (info?.overview != null) 20f else 4f) / lineH)
                            .toInt().coerceIn(1, 30)
                        val closedCap = when {
                            s < 0.75f -> 3
                            s < 0.9f -> 4
                            else -> 5
                        }
                        SynopsisText(minOf(fits, closedCap))
                    }
                } else {
                    SynopsisText(5)
                }
            }
            Spacer(Modifier.height((10f * s).coerceAtLeast(6f).dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
            // linhas de dados — só o que a lista/TMDB realmente fornece (sem Qualidade inventada)
            val rows = listOfNotNull(
                info?.genres?.let { "Gênero:" to it },
                if (twin != null) "Áudio:" to "DUB / LEG" else null,
                if (episodes != null && bySeason.isNotEmpty()) {
                    "Temporadas:" to "${bySeason.size}" +
                        if (seasonList.isNotEmpty()) " · ${seasonList.size} " + if (seasonList.size == 1) "episódio" else "episódios" else ""
                } else null,
            )
            // em altura baixa ficam as 2 primeiras linhas; o resto já está na
            // coluna esquerda (temporadas) e nas abas (episódios)
            val shownRows = if (fillHeight && s < 0.75f) rows.take(2) else rows
            shownRows.forEach { (label, value) ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = (8f * s).coerceIn(4f, 8f).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = Dim, fontSize = (14f * fs).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(12.dp))
                    Text(value, color = Color.White, fontSize = (14f * fs).sp, lineHeight = (17f * fs).sp, fontWeight = FontWeight.Medium, maxLines = if (label == "Gênero:") 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
            }
            if (showActions) {
                Spacer(Modifier.height((12f * s).coerceAtLeast(7f).dp))
                ContinueButton(
                    label = continueLabel,
                    subtitle = continueSubtitle,
                    enabled = continueTarget != null,
                    onClick = { continueTarget?.let { play(it) } },
                    height = if (continueSubtitle != null) (66f * s).coerceIn(50f, 66f).dp else (56f * s).coerceIn(46f, 56f).dp,
                    fontSize = 19f * fs,
                    subtitleSize = 13f * fs,
                    modifier = Modifier.fillMaxWidth().focusRequester(playFocus).then(
                        if (!isWide || !continueLeftToEpisodes) Modifier else Modifier.focusProperties {
                            left = if (episodeVisible()) firstEpisodeFocus else FocusRequester.Default
                        }
                    ),
                )
            }
        }
    }

    // popup fino da sinopse completa ("mais…"): texto inteiro rolável, Fechar com foco inicial
    val fullOverview = info?.overview
    if (synopsisOpen && fullOverview != null) {
        val closeFocus = remember { FocusRequester() }
        HugoCompactDialog(onDismissRequest = { synopsisOpen = false }, maxWidth = 460.dp) {
            Text("SINOPSE", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(Modifier.height(3.dp))
            Text(shownName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(fullOverview, color = Color(0xFFD5DAE8), fontSize = 14.sp, lineHeight = 20.sp)
            }
            Spacer(Modifier.height(12.dp))
            HugoPillButton(
                label = "Fechar", primary = true, onClick = { synopsisOpen = false },
                modifier = Modifier.fillMaxWidth().focusRequester(closeFocus), minHeight = 42.dp, fontSize = 14.sp,
            )
        }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { closeFocus.requestFocus() } }
    }

    /** Versões dublada/legendada (pílulas; a ativa em gradiente). */
    @Composable
    fun Versions(s: Float = 1f) {
        val t = twin ?: return
        val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Dublado" to t.dubName, "Legendado" to t.legName).forEachIndexed { vi, (label, name) ->
                val selected = activeName == name
                val interaction = remember(name) { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val shape = RoundedCornerShape(50)
                Row(
                    Modifier.focusRequester(versionFocus[vi])
                        .focusProperties {
                            left = if (vi > 0) versionFocus[vi - 1] else FocusRequester.Default
                            right = if (vi < 1) versionFocus[vi + 1] else FocusRequester.Default
                            down = selectedSeasonFocus ?: FocusRequester.Default
                        }
                        .height((36f * s).coerceIn(30f, 36f).dp).clip(shape)
                        .then(if (selected || focused) Modifier.background(HugoGradient) else Modifier.background(Glass))
                        .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else GlassBorder, shape)
                        .clickable(interactionSource = interaction, indication = null) {
                            if (!selected) {
                                SeriesVersionPrefs.save(context, playlistId, t, name)
                                selectedSeason = null; lastEp = 0
                                activeName = name
                            }
                        }
                        .padding(horizontal = (16f * s).coerceAtLeast(11f).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = Color.White, fontSize = (13f * fs).sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /** Abas de temporada do mockup: barra de vidro, ativa em gradiente "Temporada N". */
    @Composable
    fun Seasons(s: Float = 1f) {
        val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
        val barShape = RoundedCornerShape(16.dp)
        val seasonsState = rememberLazyListState()
        val seasonKeys = bySeason.keys.toList()
        // aba selecionada sempre composta/visível: sem isso o foco explícito
        // vindo do episódio apontava para um item fora da tela e morria
        LaunchedEffect(selectedSeason, seasonKeys) {
            val idx = seasonKeys.indexOf(selectedSeason)
            val visible = seasonsState.layoutInfo.visibleItemsInfo.any { it.index == idx }
            if (idx >= 0 && !visible) runCatching { seasonsState.scrollToItem(idx) }
        }
        LazyRow(
            state = seasonsState,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(5.dp),
            modifier = Modifier.clip(barShape).background(Glass).border(1.dp, GlassBorder, barShape),
        ) {
            itemsIndexed(seasonKeys, key = { _, it -> it }) { si, season ->
                val selected = season == selectedSeason
                val interaction = remember(season) { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.then(seasonFocus[season]?.let { Modifier.focusRequester(it) } ?: Modifier)
                        .focusProperties {
                            // vizinha fora da tela: deixa a busca do LazyRow rolar até ela
                            left = if (seasonsState.layoutInfo.visibleItemsInfo.any { it.index == si - 1 })
                                seasonKeys.getOrNull(si - 1)?.let { seasonFocus[it] } ?: FocusRequester.Default
                            else FocusRequester.Default
                            right = if (seasonsState.layoutInfo.visibleItemsInfo.any { it.index == si + 1 })
                                seasonKeys.getOrNull(si + 1)?.let { seasonFocus[it] } ?: FocusRequester.Default
                            else FocusRequester.Default
                            up = if (twin != null) activeVersionFocus else FocusRequester.Default
                            down = if (episodeVisible()) firstEpisodeFocus else FocusRequester.Default
                        }
                        .height((44f * s).coerceIn(36f, 44f).dp).clip(shape)
                        .then(if (selected) Modifier.background(FocusGradient) else if (focused) Modifier.background(Violet.copy(alpha = 0.35f)) else Modifier.background(Color.Transparent))
                        .border(if (focused) 2.dp else 0.dp, if (focused) Color.White else Color.Transparent, shape)
                        .clickable(interactionSource = interaction, indication = null) { selectedSeason = season }
                        .padding(horizontal = (20f * s).coerceAtLeast(12f).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Temporada $season",
                        color = if (selected || focused) Color.White else Muted,
                        fontSize = (16f * fs).sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    @Composable
    fun EpisodeRow(index: Int, ep: ChannelEntity, thumbW: Dp, plotLines: Int, sideFocus: Boolean, compact: Boolean = false) {
        val m = meta[ep.url]
        val epKey = WatchHistory.contentKey(playlistId, ep.url)
        val isWatched = epKey in watched
        val frac = partial[epKey]
        val number = ep.episode ?: (index + 1)
        // título útil: o do provedor sem o nome da série; se não sobrar nada, "Episódio N"
        val title = episodeTitle(ep).ifBlank { "Episódio $number" }
        val code = "E%02d".format(number)
        val interaction = remember(ep.id, index) { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = thumbW * 9f / 16f + if (compact) 16.dp else 24.dp)
                .clip(shape)
                .then(if (focused) Modifier.background(FocusGradient) else Modifier.background(Glass))
                .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else GlassBorder, shape)
                .onFocusChanged { if (it.isFocused) lastEp = index }
                .then(if (index == lastEp) Modifier.focusRequester(firstEpisodeFocus) else Modifier)
                .focusProperties {
                    if (sideFocus) { left = favFocus; right = playFocus }
                    // ↑ do 1º episódio cai na aba da temporada selecionada
                    if (index == 0) up = selectedSeasonFocus ?: FocusRequester.Default
                }
                .clickable(interactionSource = interaction, indication = null) { play(ep) }
                .padding(horizontal = if (compact) 11.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // miniatura 16:9 (ou placeholder em gradiente) com o código no canto
            Box(
                Modifier.width(thumbW).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2A1B4E), Color(0xFF101A33)))),
                contentAlignment = Alignment.Center,
            ) {
                val thumb = ep.logo?.takeIf { it.isNotBlank() } ?: poster
                if (!thumb.isNullOrBlank()) {
                    SubcomposeAsyncImage(model = thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Default.Movie, null, tint = Violet.copy(alpha = 0.65f), modifier = Modifier.size(26.dp))
                }
                Box(
                    Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .clip(RoundedCornerShape(5.dp)).background(Color(0xAA070818))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(code, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(code, color = if (focused) Color.White.copy(alpha = 0.9f) else Cyan, fontSize = if (compact) 11.sp else 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(title, color = Color.White, fontSize = if (compact) 16.sp else 20.sp, lineHeight = if (compact) 19.sp else 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(
                    formatEpisodeDuration(m?.durationSecs),
                    if (isWatched) "Assistido" else null,
                ).joinToString("  •  ")
                if (sub.isNotBlank()) {
                    Text(sub, color = if (focused) Color.White.copy(alpha = 0.85f) else Dim, fontSize = if (compact) 12.sp else 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                m?.plot?.let {
                    Spacer(Modifier.height(3.dp))
                    Text(it, color = if (focused) Color.White.copy(alpha = 0.85f) else Muted, fontSize = if (compact) 12.sp else 13.sp, lineHeight = if (compact) 15.sp else 18.sp, maxLines = plotLines, overflow = TextOverflow.Ellipsis)
                }
                if (frac != null && !isWatched) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.18f))) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Brush.horizontalGradient(listOf(Violet, Pink))))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("${(frac * 100).toInt()}%", color = if (focused) Color.White else Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            when {
                focused -> Box(
                    Modifier.size(if (compact) 38.dp else 44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))
                        .border(2.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
                isWatched -> Box(
                    Modifier.size(30.dp).clip(CircleShape).background(Cyan),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Check, "Assistido", tint = Color(0xFF06202B), modifier = Modifier.size(18.dp))
                }
                else -> Spacer(Modifier.width(18.dp))
            }
        }
    }

    /** Coluna central: versões + temporadas + lista de episódios (rola por dentro). */
    @Composable
    fun CenterColumn(
        modifier: Modifier, thumbW: Dp, plotLines: Int, sideFocus: Boolean,
        s: Float = 1f, compact: Boolean = false,
    ) {
        Column(modifier) {
            when {
                episodes == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Violet)
                        Spacer(Modifier.height(12.dp))
                        Text("Carregando episódios…", color = Dim, fontSize = 14.sp)
                    }
                }
                episodes!!.isEmpty() -> Text("Nenhum episódio encontrado.", color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
                else -> {
                    if (twin != null) {
                        Versions(s)
                        Spacer(Modifier.height((10f * s).coerceAtLeast(6f).dp))
                    }
                    Seasons(s)
                    Spacer(Modifier.height((12f * s).coerceAtLeast(7f).dp))
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .lazyFocusRestore(listState, firstEpisodeFocus) { lastEp },
                        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp, start = 2.dp, end = 2.dp, top = 2.dp),
                    ) {
                        itemsIndexed(seasonEps, key = { i, it -> "${it.id}-$i" }) { index, ep ->
                            EpisodeRow(index, ep, thumbW, plotLines, sideFocus, compact)
                        }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().hugoBackdrop()) {
        // pôster meio transparente ao fundo, desfocado e escurecido p/ leitura
        // (blur só no Android 12+; abaixo ficam o alpha + o véu escuro)
        if (poster != null) {
            SubcomposeAsyncImage(
                model = poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(16.dp)
                    .graphicsLayer { scaleX = 1.08f; scaleY = 1.08f },
                alpha = 0.38f,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(Color(0xBF070818), Color(0x8C0A0A1E), Color(0x991B0F33)))
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0x99070818)))
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(Violet.copy(alpha = 0.16f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(1700f, 950f), radius = 1150f,
                )
            )
        )

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screenW = maxWidth
            val screenH = maxHeight
            val landscape = maxWidth > maxHeight
            // escala pela altura disponível: 360dp -> 0,67 · 430dp -> 0,80 · TV 540dp -> 1
            val s = (maxHeight.value / 540f).coerceIn(0.62f, 1.1f)
            val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
            val threeCol = landscape && screenW >= 600.dp
            val twoCol = !threeCol && maxWidth >= 600.dp
            val plotLines = if (maxHeight < 560.dp) 1 else 2
            SideEffect { isWide = maxWidth >= 600.dp }
            val pad = if (maxWidth >= 1100.dp) 36.dp else 24.dp

            Column(Modifier.fillMaxSize()) {
                // breadcrumb: voltar + logo + SÉRIES › Título
                Row(
                    Modifier.fillMaxWidth().padding(start = pad, end = pad, top = (16f * s).coerceIn(9f, 16f).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackChip(onBack, size = (42f * s).coerceIn(34f, 42f).dp)
                    Spacer(Modifier.width((16f * s).coerceAtLeast(10f).dp))
                    HugoLogo(markSize = (34f * s).coerceIn(28f, 34f).dp, textSize = (19f * fs).sp)
                    Spacer(Modifier.width((22f * s).coerceAtLeast(12f).dp))
                    Text("SÉRIES", color = Dim, fontSize = (14f * fs).sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, maxLines = 1)
                    Text("  ›  ", color = Dim, fontSize = (15f * fs).sp, maxLines = 1)
                    Text(
                        shownName, color = Color.White, fontSize = (16f * fs).sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height((14f * s).coerceAtLeast(7f).dp))

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        threeCol -> {
                            // 3 colunas do mockup sem rolagem da tela: info |
                            // temporadas+episódios (rola por dentro) | sinopse
                            // com botões sempre visíveis — 360dp até a TV
                            val leftW = (screenW.value * 0.185f).coerceIn(124f, 248f).dp
                            val rightW = (screenW.value * 0.27f).coerceIn(210f, 330f).dp
                            val thumbW = when {
                                screenH < 470.dp -> 84.dp
                                screenH < 560.dp -> 96.dp
                                screenW >= 1150.dp -> 148.dp
                                else -> 112.dp
                            }
                            Row(Modifier.fillMaxSize().padding(horizontal = pad)) {
                                LeftColumn(
                                    Modifier.width(leftW).fillMaxHeight(),
                                    s = s, fillHeight = true, posterMaxH = (screenH.value * 0.40f).dp,
                                )
                                Spacer(Modifier.width((20f * s).coerceIn(12f, 20f).dp))
                                CenterColumn(
                                    Modifier.weight(1f).fillMaxHeight(), thumbW, plotLines,
                                    sideFocus = true, s = s, compact = screenH < 560.dp,
                                )
                                Spacer(Modifier.width((20f * s).coerceIn(12f, 20f).dp))
                                SynopsisPanel(
                                    Modifier.width(rightW).fillMaxHeight(),
                                    s = s, fillHeight = true,
                                )
                            }
                        }
                        twoCol -> {
                            // largura média em pé: info+sinopse à esquerda, episódios à direita
                            val leftW = (screenW.value * 0.38f).coerceIn(250f, 340f).dp
                            Row(Modifier.fillMaxSize().padding(horizontal = pad)) {
                                Column(
                                    Modifier.width(leftW).fillMaxHeight()
                                        .verticalScroll(rememberScrollState()).padding(bottom = 16.dp)
                                ) {
                                    LeftColumn(Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(16.dp))
                                    SynopsisPanel(Modifier.fillMaxWidth(), continueLeftToEpisodes = false)
                                }
                                Spacer(Modifier.width(20.dp))
                                CenterColumn(Modifier.weight(1f).fillMaxHeight(), 104.dp, plotLines, sideFocus = false)
                            }
                        }
                        else -> {
                            // celular em pé: uma coluna só, o topo rola junto
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().lazyFocusRestore(listState, firstEpisodeFocus) { lastEp + 2 },
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                item(key = "__info") {
                                    Column {
                                        Row {
                                            Poster(Modifier.width(112.dp))
                                            Spacer(Modifier.width(14.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(shownName, color = Color.White, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                Spacer(Modifier.height(6.dp))
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    info?.year?.let {
                                                        Text(it, color = Muted, fontSize = 13.sp)
                                                        Text("  •  ", color = Dim, fontSize = 13.sp)
                                                    }
                                                    info?.rating?.let {
                                                        Icon(Icons.Default.Star, null, tint = Gold, modifier = Modifier.size(15.dp))
                                                        Spacer(Modifier.width(3.dp))
                                                        Text(it, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                                        Text("  •  ", color = Dim, fontSize = 13.sp)
                                                    }
                                                    Text(
                                                        if (episodes == null) "Carregando…" else {
                                                            val seasons = if (bySeason.size == 1) "1 temporada" else "${bySeason.size} temporadas"
                                                            val eps = if (episodes!!.size == 1) "1 episódio" else "${episodes!!.size} episódios"
                                                            "$seasons · $eps"
                                                        },
                                                        color = Muted, fontSize = 13.sp, lineHeight = 16.sp,
                                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                }
                                                info?.genres?.let {
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(it.replace(", ", " • "), color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(14.dp))
                                        ContinueButton(
                                            label = continueLabel,
                                            subtitle = continueSubtitle,
                                            enabled = continueTarget != null,
                                            onClick = { continueTarget?.let { play(it) } },
                                            modifier = Modifier.fillMaxWidth().focusRequester(playFocus),
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        GlassButton(
                                            label = if (isFav) "Favorito" else "Favoritar",
                                            icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            iconTint = Pink,
                                            active = isFav,
                                            height = 50.dp,
                                            onClick = { toggleFav() },
                                            modifier = Modifier.fillMaxWidth().focusRequester(favFocus),
                                        )
                                        errorMsg?.let {
                                            Spacer(Modifier.height(10.dp))
                                            Text(it, color = Color(0xFFFCA5A5), fontSize = 13.sp)
                                        }
                                        Spacer(Modifier.height(14.dp))
                                        SynopsisPanel(Modifier.fillMaxWidth(), showActions = false)
                                    }
                                }
                                item(key = "__seasons") {
                                    when {
                                        episodes == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(color = Violet)
                                        }
                                        episodes!!.isEmpty() -> Text("Nenhum episódio encontrado.", color = Muted, fontSize = 15.sp)
                                        else -> Column {
                                            if (twin != null) {
                                                Versions()
                                                Spacer(Modifier.height(10.dp))
                                            }
                                            Seasons()
                                        }
                                    }
                                }
                                itemsIndexed(seasonEps, key = { i, it -> "${it.id}-$i" }) { index, ep ->
                                    EpisodeRow(index, ep, thumbW = 104.dp, plotLines = 2, sideFocus = false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun epLabel(ep: ChannelEntity): String {
    val s = ep.season ?: 1
    val e = ep.episode
    val code = if (e != null) "T%d · E%02d".format(s, e) else "Temporada $s"
    val t = episodeTitle(ep)
    return if (t.isNotBlank()) "$code · $t" else code
}

/** Última versão (dublada/legendada) escolhida em cada série; sem escolha = a versão aberta (card junto = dublada). */
object SeriesVersionPrefs {
    private fun prefs(c: android.content.Context) = c.applicationContext.getSharedPreferences("hugo_series_ver", android.content.Context.MODE_PRIVATE)
    private fun key(playlistId: String, t: com.hugo.player.data.db.SeriesTwinEntity) = "$playlistId|${t.dubName}"
    fun choice(c: android.content.Context, playlistId: String, t: com.hugo.player.data.db.SeriesTwinEntity): String? =
        when (prefs(c).getString(key(playlistId, t), null)) { "leg" -> t.legName; "dub" -> t.dubName; else -> null }
    fun save(c: android.content.Context, playlistId: String, t: com.hugo.player.data.db.SeriesTwinEntity, name: String) {
        prefs(c).edit().putString(key(playlistId, t), if (name == t.legName) "leg" else "dub").apply()
    }
}
