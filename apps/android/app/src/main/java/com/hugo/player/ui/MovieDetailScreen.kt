package com.hugo.player.ui

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.hugo.player.data.MovieDedup
import com.hugo.player.data.TmdbClient
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.player.PlaybackRequest
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoGradient
import com.hugo.player.ui.components.HugoLogo
import com.hugo.player.ui.components.hugoBackdrop
import kotlinx.coroutines.launch

// ── Direção B (mockup hugo-b-detalhe-filme): navy quase preto, vidro escuro,
//    violeta → rosa no foco/ação principal, ciano nos detalhes. ──────────────
private val Violet = Color(0xFF8B5CF6)
private val Pink = Color(0xFFEC4899)
private val Cyan = Color(0xFF22D3EE)
private val Glass = Color(0xB312142E)
private val GlassBorder = Color(0xFF8B5CF6).copy(alpha = 0.38f)
private val Muted = Color(0xFFA7B0C4)
private val Dim = Color(0xFF7C869E)
private val Gold = Color(0xFFFBBF24)

private val yearRegex = Regex("\\((\\d{4})\\)|\\b(19|20)\\d{2}\\b")

private fun extractYear(title: String): String? {
    val m = yearRegex.find(title) ?: return null
    return m.groupValues.firstOrNull { it.length == 4 } ?: m.value.filter { it.isDigit() }.takeIf { it.length == 4 }
}

private fun cleanTitle(title: String): String =
    title.replace(yearRegex, "").replace(Regex("\\s+"), " ").trim().trimEnd('-', '|', ':')

object MovieSession {
    @Volatile var current: ChannelEntity? = null
}

/** Chip pequeno (não focável): DUB preenchido violeta, LEG contorno ciano, vidro neutro. */
@Composable
private fun TagChip(text: String, filled: Boolean = false, outline: Color? = null, fontSize: Int = 12) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier
            .clip(shape)
            .then(if (filled) Modifier.background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFA855F7)))) else Modifier.background(Glass))
            .border(1.dp, outline ?: (if (filled) Color.Transparent else GlassBorder), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            color = if (outline != null && !filled) outline else Color.White,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** Botão de vidro focável (D-pad): foco = gradiente violeta→rosa + borda clara. */
@Composable
private fun GlassButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.White,
    active: Boolean = false,
    height: Dp = 52.dp,
    fontSize: Int = 16,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, label = "glassBtnScale")
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(
                when {
                    focused -> Modifier.background(HugoGradient)
                    active -> Modifier.background(Pink.copy(alpha = 0.28f))
                    else -> Modifier.background(Glass)
                }
            )
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else if (active) Pink.copy(alpha = 0.7f) else GlassBorder, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (focused) Color.White else iconTint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Ação principal do mockup: pílula grande em gradiente, play dentro de círculo. */
@Composable
private fun PlayButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    height: Dp = 60.dp, fontSize: Float = 21f,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, label = "playBtnScale")
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFC026D3), Pink)))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.35f), shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(height * 0.57f).border(2.dp, Color.White.copy(alpha = 0.9f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(height * 0.34f))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontSize = fontSize.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
private fun FooterHints() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFA855F7))))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) { Text("OK", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        Text("selecionar", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.width(18.dp))
        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).background(Glass).border(1.dp, GlassBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) { Text("VOLTAR", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        Text("voltar", color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun MovieDetailScreen(
    movie: ChannelEntity,
    onPlay: (PlaybackRequest) -> Unit,
    onOpenSimilar: (ChannelEntity) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = remember(movie) { WatchHistory.contentKey(movie.playlistId, movie.url) }
    var isFav by remember { mutableStateOf(WatchHistory.isFavorite(context, key)) }
    var info by remember { mutableStateOf<TmdbClient.Info?>(null) }
    var similar by remember { mutableStateOf<List<TmdbClient.Similar>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val year = remember(movie.name) { extractYear(movie.name) }
    // título limpo: sem ano nem marcas ([L], 4K, HDR…) — mesmo parser do agrupamento
    val parsed = remember(movie.name, movie.group) { MovieDedup.parse(movie.name, movie.group) }
    val title = remember(movie.name) { parsed.clean.ifBlank { cleanTitle(movie.name) } }
    // versões reais do grupo (selos do agrupamento: "Dublado · Legendado 4K"); sem selo = só esta cópia
    val tags = remember(movie) { (movie.variantTagsAll ?: movie.variantTags).orEmpty() }
    val hasDub = !parsed.legendado || tags.contains("Dublado")
    val hasLeg = parsed.legendado || tags.contains("Legendado")
    val has4k = parsed.uhd || tags.contains("4K")
    val hasHdr = parsed.hdr || tags.contains("HDR")
    // progresso salvo (Continuar) — relido ao montar a tela
    val progress = remember(movie) { WatchHistory.progressFractions(context)[key]?.takeIf { it in 0.02f..0.97f } }

    LaunchedEffect(movie.name) {
        loading = true
        info = TmdbClient.searchMovie(movie.name)
        similar = TmdbClient.similarMovies(movie.name)
        loading = false
    }

    val poster = info?.poster ?: movie.logo
    val shownYear = info?.year ?: year
    val genres = (info?.genres ?: movie.group.takeIf { it.isNotBlank() && it != "Outros" })

    fun play() = onPlay(
        PlaybackRequest(url = movie.url, title = movie.name, subtitle = "Filme", isLive = false, playlistId = movie.playlistId, logo = movie.logo)
    )

    @Composable
    fun Poster(width: Dp, fillHeight: Boolean = false) {
        val shape = RoundedCornerShape(18.dp)
        Box(
            Modifier.width(width)
                .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier.aspectRatio(2f / 3f))
                .clip(shape)
                .border(1.dp, Violet.copy(alpha = 0.65f), shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF1E1B3A), Color(0xFF0D0F24)))),
            contentAlignment = Alignment.Center,
        ) {
            if (poster != null) {
                SubcomposeAsyncImage(model = poster, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Movie, null, tint = Violet.copy(alpha = 0.7f), modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(title, color = Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 4)
                }
            }
        }
    }

    /**
     * Detalhes do filme. Em paisagem [fillHeight] ocupa exatamente a altura
     * recebida: título (máx. 2 linhas), meta, sinopse com nº de linhas
     * calculado pelo espaço que sobra, botões e painel compacto — tudo
     * visível sem rolagem, do celular deitado (360dp) à TV (540dp).
     * Em retrato mantém o painel completo + faixa de informações e rola.
     */
    @Composable
    fun Details(titleSize: Float, s: Float, fillHeight: Boolean, showFacts: Boolean) {
        val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
        val buttonH = (60f * s).coerceIn(44f, 60f).dp
        val synSp = 16.5f * fs
        val synLine = synSp * 1.4f

        @Composable
        fun Content(synopsisLines: Int) {
            Column(if (fillHeight) Modifier.fillMaxHeight() else Modifier) {
                // eyebrow FILME + linha
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("FILME", color = Cyan, fontSize = (14f * fs).sp, lineHeight = (17f * fs).sp, fontWeight = FontWeight.Bold, letterSpacing = (3f * fs).sp)
                    Spacer(Modifier.width(14.dp))
                    Box(Modifier.width(56.dp).height(1.dp).background(Violet.copy(alpha = 0.55f)))
                }
                Spacer(Modifier.height((8f * s).dp))
                Text(
                    title, color = Color.White, fontSize = titleSize.sp, lineHeight = (titleSize * 1.12f).sp,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height((14f * s).dp))
                // metadados: ano em chip ciano, nota, gêneros … DUB/LEG à direita
                Row(verticalAlignment = Alignment.CenterVertically) {
                    shownYear?.let {
                        TagChip(it, outline = Cyan, fontSize = (14f * fs).toInt().coerceAtLeast(11))
                        Spacer(Modifier.width(14.dp))
                    }
                    info?.rating?.let {
                        Icon(Icons.Default.Star, null, tint = Gold, modifier = Modifier.size((19f * s).coerceAtLeast(15f).dp))
                        Spacer(Modifier.width(5.dp))
                        Text(it, color = Color.White, fontSize = (16f * fs).sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(" /10", color = Dim, fontSize = (14f * fs).sp, maxLines = 1)
                        Spacer(Modifier.width(16.dp))
                    }
                    genres?.let {
                        Text(
                            it.replace(", ", " • "), color = Muted, fontSize = (15f * fs).sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (hasDub) { TagChip("DUB", filled = true, fontSize = (12f * fs).toInt().coerceAtLeast(10)); Spacer(Modifier.width(8.dp)) }
                    if (hasLeg) TagChip("LEG", outline = Cyan, fontSize = (12f * fs).toInt().coerceAtLeast(10))
                }
                Spacer(Modifier.height((16f * s).dp))
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Violet, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Buscando sinopse…", color = Dim, fontSize = 14.sp)
                    }
                } else {
                    Text(
                        info?.overview ?: "Sinopse não encontrada.",
                        color = Color(0xFFD5DAE8), fontSize = synSp.sp, lineHeight = synLine.sp,
                        maxLines = synopsisLines, overflow = TextOverflow.Ellipsis,
                    )
                }
                // em paisagem os botões/painel ancoram embaixo; o respiro
                // flexível absorve a sobra (nunca empurra nada para fora)
                if (fillHeight) Spacer(Modifier.weight(1f)) else Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayButton(
                        label = if (progress != null) "Continuar" else "Assistir",
                        onClick = { play() }, height = buttonH, fontSize = 21f * fs,
                    )
                    GlassButton(
                        label = if (isFav) "Favorito" else "Favoritar",
                        icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        iconTint = Pink,
                        active = isFav,
                        height = buttonH,
                        fontSize = (17f * fs).toInt().coerceAtLeast(13),
                        onClick = {
                            isFav = WatchHistory.toggleFavorite(context, key)
                            if (isFav) WatchHistory.saveFavoriteMeta(context, key, movie.name, movie.url, movie.logo, movie.playlistId)
                        },
                    )
                }
                progress?.let { frac ->
                    Spacer(Modifier.height((12f * s).dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(220.dp).height(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f))) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Brush.horizontalGradient(listOf(Violet, Pink))))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("${(frac * 100).toInt()}% assistido", color = Dim, fontSize = 12.sp, maxLines = 1)
                    }
                }
                Spacer(Modifier.height((16f * s).dp))
                val shape = RoundedCornerShape(16.dp)
                if (fillHeight) {
                    // painel compacto de uma linha: qualidade + áudio + legendas
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
                            .padding(horizontal = (16f * s).coerceAtLeast(12f).dp, vertical = (10f * s).coerceAtLeast(7f).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (has4k) TagChip("4K", filled = true, fontSize = (13f * fs).toInt().coerceAtLeast(11))
                            if (hasHdr) TagChip("HDR", outline = Cyan, fontSize = (13f * fs).toInt().coerceAtLeast(11))
                            if (!has4k && !hasHdr) TagChip(if (parsed.legendado) "Legendado" else "Dublado", filled = true, fontSize = (13f * fs).toInt().coerceAtLeast(11))
                        }
                        Spacer(Modifier.width((16f * s).dp))
                        Box(Modifier.width(1.dp).height((28f * s).dp).background(Color.White.copy(alpha = 0.10f)))
                        Spacer(Modifier.width((16f * s).dp))
                        Icon(Icons.Default.VolumeUp, null, tint = Cyan, modifier = Modifier.size((16f * s).coerceAtLeast(13f).dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Áudio:", color = Dim, fontSize = (13f * fs).sp, maxLines = 1)
                        Spacer(Modifier.width(5.dp))
                        Text(if (hasDub) "Dublado" else "Original", color = Color.White, fontSize = (14f * fs).sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Spacer(Modifier.width((18f * s).dp))
                        Icon(Icons.Default.Subtitles, null, tint = Cyan, modifier = Modifier.size((16f * s).coerceAtLeast(13f).dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Legendas:", color = Dim, fontSize = (13f * fs).sp, maxLines = 1)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (hasLeg) "Português" else "—", color = Color.White, fontSize = (14f * fs).sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                } else {
                    // painel de vidro: qualidade/versões reais da lista (sem inventar dado)
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("QUALIDADE", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (has4k) TagChip("4K", filled = true, fontSize = 14)
                                if (hasHdr) TagChip("HDR", outline = Cyan, fontSize = 14)
                                if (!has4k && !hasHdr) TagChip(if (parsed.legendado) "Legendado" else "Dublado", filled = true, fontSize = 14)
                            }
                        }
                        Spacer(Modifier.width(28.dp))
                        Box(Modifier.width(1.dp).height(52.dp).background(Color.White.copy(alpha = 0.10f)))
                        Spacer(Modifier.width(28.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.VolumeUp, null, tint = Cyan, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(7.dp))
                                Text("Áudio:", color = Dim, fontSize = 13.sp)
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(if (hasDub) "Dublado" else "Original", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Subtitles, null, tint = Cyan, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(7.dp))
                                Text("Legendas:", color = Dim, fontSize = 13.sp)
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(if (hasLeg) "Português" else "—", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                    if (showFacts) {
                        // faixa de informações (só dados reais: lançamento/gênero/nota/categoria)
                        val facts = listOfNotNull(
                            shownYear?.let { Triple(Icons.Default.CalendarToday, "Lançamento", it) },
                            info?.genres?.let { Triple(Icons.Default.Movie, "Gênero", it) },
                            info?.rating?.let { Triple(Icons.Default.Star, "Nota", "$it /10") },
                            movie.group.takeIf { it.isNotBlank() && it != "Outros" }?.let { Triple(Icons.Default.Folder, "Categoria", it) },
                        )
                        if (facts.size >= 2) {
                            Spacer(Modifier.height(14.dp))
                            Row(
                                Modifier.fillMaxWidth().clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                facts.forEachIndexed { i, (icon, label, value) ->
                                    if (i > 0) {
                                        Box(Modifier.width(1.dp).height(40.dp).background(Color.White.copy(alpha = 0.10f)))
                                        Spacer(Modifier.width(18.dp))
                                    }
                                    Icon(icon, null, tint = Cyan, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(label, color = Dim, fontSize = 12.sp, maxLines = 1)
                                        Text(value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (i < facts.lastIndex) Spacer(Modifier.width(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (fillHeight) {
            BoxWithConstraints(Modifier.fillMaxHeight()) {
                // altura fixa de tudo menos a sinopse; o resto vira linhas dela
                val fixed = 17f * fs + 8f * s + titleSize * 1.12f * 2f + 14f * s +
                    maxOf(26f * s, 22f) + 16f * s + 8f + buttonH.value +
                    (if (progress != null) 29f * s else 0f) + 16f * s +
                    maxOf(42f * s, 36f) + 6f
                val lines = ((maxHeight.value - fixed) / synLine).toInt().coerceIn(1, 6)
                Content(lines)
            }
        } else {
            Content(synopsisLines = 8)
        }
    }

    @Composable
    fun SimilarRow(cardW: Dp, titleLines: Int, showYear: Boolean) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
        ) {
            itemsIndexed(similar, key = { i, s -> "$i:${s.id}" }) { _, s ->
                // cartão focável: no controle remoto a seleção aparece e a tela desce até a fileira
                FocusSurface(
                    onClick = {
                        scope.launch {
                            val found = runCatching {
                                CatalogRepository.get(context).page(movie.playlistId, "movie", null, s.title, 0, 1).firstOrNull()
                            }.getOrNull()
                            if (found != null) onOpenSimilar(found)
                            else Toast.makeText(context, "\"${s.title}\" não está na sua lista", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.width(cardW),
                    color = Glass,
                    focusedColor = Violet.copy(alpha = 0.40f),
                    focusScale = 1.06f,
                    focusBorderWidth = 2.dp,
                    shape = RoundedCornerShape(14.dp),
                ) { focused ->
                    Column(Modifier.fillMaxWidth().padding(4.dp)) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(HugoColors.Card),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (s.poster != null) {
                                SubcomposeAsyncImage(model = s.poster, contentDescription = s.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.Movie, null, tint = Violet.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            s.title, color = if (focused) Color.White else Muted,
                            fontSize = if (cardW < 90.dp) 11.sp else 12.sp,
                            fontWeight = FontWeight.Medium, maxLines = titleLines, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        if (showYear) {
                            s.year?.let {
                                Text(it, color = Dim, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().hugoBackdrop()) {
        // brilho diagonal sutil + pôster bem apagado ao fundo
        poster?.let { p ->
            SubcomposeAsyncImage(model = p, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.13f)
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(
                    listOf(Color(0xE6070818), Color(0xCC0A0A1E), Color(0xB31B0F33)),
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(Violet.copy(alpha = 0.16f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(1600f, 900f), radius = 1100f,
                )
            )
        )

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screenW = maxWidth
            val screenH = maxHeight
            val landscape = maxWidth > maxHeight && maxWidth >= 600.dp
            // escala pela altura disponível: 360dp -> 0,67 · 430dp -> 0,80 · TV 540dp -> 1
            val s = (maxHeight.value / 540f).coerceIn(0.62f, 1.1f)
            val fs = 0.85f + 0.15f * s.coerceAtMost(1f)
            val pad = when {
                maxWidth >= 1100.dp -> 44.dp
                landscape -> 24.dp
                else -> 28.dp
            }
            Column(Modifier.fillMaxSize()) {
                // breadcrumb: voltar + logo + Filmes › Título
                Row(
                    Modifier.fillMaxWidth().padding(start = pad, end = pad, top = (18f * s).coerceIn(10f, 18f).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackChip(onBack, size = (42f * s).coerceIn(34f, 42f).dp)
                    Spacer(Modifier.width((16f * s).coerceAtLeast(10f).dp))
                    HugoLogo(markSize = (34f * s).coerceIn(28f, 34f).dp, textSize = (19f * fs).sp)
                    Spacer(Modifier.width((22f * s).coerceAtLeast(12f).dp))
                    Text("Filmes", color = Dim, fontSize = (16f * fs).sp, maxLines = 1)
                    Text("  ›  ", color = Dim, fontSize = (16f * fs).sp, maxLines = 1)
                    Text(
                        title, color = Color.White, fontSize = (16f * fs).sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }

                if (landscape) {
                    // detalhe inteiro numa tela: pôster pela altura, detalhes
                    // distribuídos no resto; Semelhantes só quando sobra altura
                    // de verdade (>= 600dp) — em 360–540dp ele empurraria os
                    // botões para fora (continua no retrato/telas altas)
                    val showSimilar = similar.isNotEmpty() && screenH >= 600.dp
                    BoxWithConstraints(
                        Modifier.weight(1f).fillMaxWidth()
                            .padding(horizontal = pad, vertical = (14f * s).coerceIn(8f, 14f).dp)
                    ) {
                        val posterW = minOf(maxHeight.value * 2f / 3f, maxWidth.value * 0.30f).dp
                        Row(Modifier.fillMaxSize()) {
                            Poster(posterW, fillHeight = true)
                            Spacer(Modifier.width((30f * s).coerceIn(18f, 30f).dp))
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                Details(
                                    titleSize = (40f * s).coerceIn(25f, 54f),
                                    s = s, fillHeight = true, showFacts = false,
                                )
                            }
                        }
                    }
                    if (showSimilar) {
                        val stripH = (screenH.value * 0.24f).coerceIn(110f, 160f)
                        Column(Modifier.fillMaxWidth().height(stripH.dp).padding(horizontal = pad)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(4.dp).height(18.dp).clip(RoundedCornerShape(50)).background(HugoGradient))
                                Spacer(Modifier.width(10.dp))
                                Text("Semelhantes", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            Spacer(Modifier.height(8.dp))
                            SimilarRow(
                                cardW = ((stripH - 26f - 8f - 24f) / 1.5f).coerceIn(52f, 96f).dp,
                                titleLines = 1, showYear = false,
                            )
                        }
                    }
                    if (screenH >= 500.dp) FooterHints()
                } else {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState())
                            .padding(horizontal = pad, vertical = 18.dp),
                    ) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Poster(200.dp)
                        }
                        Spacer(Modifier.height(20.dp))
                        Details(
                            titleSize = (screenW.value * 0.085f).coerceIn(28f, 36f),
                            s = (screenW.value / 430f).coerceIn(0.85f, 1f),
                            fillHeight = false, showFacts = true,
                        )
                        if (similar.isNotEmpty()) {
                            Spacer(Modifier.height(28.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(4.dp).height(20.dp).clip(RoundedCornerShape(50)).background(HugoGradient))
                                Spacer(Modifier.width(10.dp))
                                Text("Semelhantes", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(12.dp))
                            SimilarRow(cardW = 132.dp, titleLines = 2, showYear = true)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    FooterHints()
                }
            }
        }
    }
}
