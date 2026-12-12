package com.hugo.player.ui

import com.hugo.player.ui.components.*
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.focus.focusRequester

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import android.widget.Toast
import com.hugo.player.data.CatalogRepository
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.hugo.player.data.TmdbClient
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.player.PlaybackRequest
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoIconButton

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
    val title = remember(movie.name) { cleanTitle(movie.name) }

    LaunchedEffect(movie.name) {
        loading = true
        info = TmdbClient.searchMovie(movie.name)
        similar = TmdbClient.similarMovies(movie.name)
        loading = false
    }

    val poster = info?.poster ?: movie.logo
    val progressKey = key
    val resumeMs = remember(movie.url) { WatchHistory.getProgress(context, progressKey) }
    val playFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(150); runCatching { playFocus.requestFocus() } }
    val lower = movie.name.lowercase()
    val tags = buildList {
        if (Regex("\\b(dub|dublado)\\b").containsMatchIn(lower)) add("DUB")
        if (Regex("\\b(leg|legendado)\\b").containsMatchIn(lower)) add("LEG")
        if (movie.group.lowercase().contains("leg")) add("LEG")
        if (movie.group.lowercase().contains("dub")) add("DUB")
    }.distinct()
    val quality = when {
        Regex("\\b(4k|uhd|2160p)\\b").containsMatchIn(lower) -> "4K"
        Regex("\\b(fhd|1080p)\\b").containsMatchIn(lower) -> "FHD"
        Regex("\\b(hd|720p)\\b").containsMatchIn(lower) -> "HD"
        else -> null
    }
    fun play() = onPlay(PlaybackRequest(url = movie.url, title = movie.name, subtitle = "Filme", isLive = false, playlistId = movie.playlistId, logo = movie.logo))

    NovoBackground(Modifier.fillMaxSize(), purple = true) {
        (info?.backdrop ?: poster)?.let { p ->
            SubcomposeAsyncImage(model = p, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.16f)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF0140B2E), Color(0xB0140B2E), Color(0x60140B2E)))))

        BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        val short = maxHeight < 480.dp
        // pôster cabe na altura da tela (16:9 celular deitado, TV 720p/1080p)
        val posterW = if (wide) ((maxHeight - 110.dp) * 0.62f).coerceIn(130.dp, 220.dp) else 120.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 36.dp else 16.dp, vertical = if (short) 10.dp else 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NovoButton(null, Icons.AutoMirrored.Filled.ArrowBack, onBack, height = 34.dp)
                Spacer(Modifier.width(14.dp))
                Text("Filmes", color = Novo.Muted, fontSize = 13.sp, fontWeight = Novo.Light)
                Text("  ›  ", color = Novo.Dim, fontSize = 13.sp)
                Text(title, color = Color.White, fontSize = 13.sp, fontWeight = Novo.Regular, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                NovoClock(size = 18)
            }
            Spacer(Modifier.height(if (short) 8.dp else 14.dp))
            Row(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.width(posterW).aspectRatio(2f / 3f)
                        .shadow(24.dp, RoundedCornerShape(18.dp), ambientColor = Novo.Pink, spotColor = Novo.Violet)
                        .clip(RoundedCornerShape(18.dp)).background(Novo.Glass)
                        .border(2.dp, Brush.linearGradient(listOf(Novo.Violet, Novo.Pink, Novo.Sky)), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (poster != null) SubcomposeAsyncImage(model = poster, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text(title, color = Novo.Dim, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                }
                Spacer(Modifier.width(if (wide) 28.dp else 14.dp))
                Column(Modifier.weight(1f)) {
                    NovoTag("FILME", Novo.Pink)
                    Spacer(Modifier.height(6.dp))
                    Text(title, color = Color.White, fontSize = if (wide && !short) 28.sp else 21.sp, fontWeight = Novo.Title, lineHeight = if (wide && !short) 32.sp else 25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (info?.year ?: year)?.let { NovoChip(it) }
                        info?.rating?.let { NovoChip(it, color = Novo.Gold, icon = Icons.Default.Star) }
                        info?.runtime?.let { NovoChip("${it / 60}h ${it % 60}min".removePrefix("0h ")) }
                        (info?.genres ?: movie.group.takeIf { it.isNotBlank() && it != "Outros" })?.split(", ")?.take(3)?.forEach { NovoChip(it, color = Novo.Text) }
                        tags.forEach { NovoTag(it, if (it == "DUB") Novo.Sky else Novo.Pink) }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Novo.Pink, strokeWidth = 2.dp)
                    else Text(info?.overview ?: "Sinopse não encontrada.", color = Novo.Text.copy(alpha = 0.85f), fontSize = 13.sp, fontWeight = Novo.Light, lineHeight = 19.sp, maxLines = if (short) 2 else 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NovoPrimaryButton(if (resumeMs > 15_000) "Continuar (${resumeMs / 60_000} min)" else "Assistir", Icons.Default.PlayArrow, { play() }, Modifier.focusRequester(playFocus).widthIn(min = 170.dp), height = 42.dp)
                        NovoButton("Trailer", Icons.Outlined.Movie, {
                            val q = java.net.URLEncoder.encode("$title ${info?.year ?: year ?: ""} trailer", "UTF-8")
                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/results?search_query=$q")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                .onFailure { Toast.makeText(context, "Nenhum app para abrir o trailer", Toast.LENGTH_SHORT).show() }
                        }, height = 42.dp)
                        NovoButton(if (isFav) "Favorito" else "Favoritar", if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, {
                            isFav = WatchHistory.toggleFavorite(context, key)
                            if (isFav) WatchHistory.saveFavoriteMeta(context, key, movie.name, movie.url, movie.logo, movie.playlistId)
                        }, height = 42.dp, active = isFav, glow = Novo.Pink)
                        if (resumeMs > 15_000) NovoButton("Do início", Icons.Outlined.Replay, {
                            WatchHistory.removeProgress(context, progressKey); play()
                        }, height = 42.dp)
                    }
                    Spacer(Modifier.height(10.dp))
                    // qualidade / áudio / legendas (focável: o controle desce até aqui e a tela rola)
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.glass(RoundedCornerShape(14.dp)).focusable().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column { Text("Qualidade", color = Novo.Dim, fontSize = 10.sp, fontWeight = Novo.Light); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { listOf("4K", "FHD", "HD").forEach { q -> NovoTag(q, if (q == quality) Novo.Violet else Novo.Dim, filled = q == quality) } } }
                        Column { Text("Áudio", color = Novo.Dim, fontSize = 10.sp, fontWeight = Novo.Light); Text(if ("DUB" in tags) "Português" else if ("LEG" in tags) "Original" else "Do arquivo", color = Novo.Text, fontSize = 12.sp, fontWeight = Novo.Regular) }
                        Column { Text("Legendas", color = Novo.Dim, fontSize = 10.sp, fontWeight = Novo.Light); Text(if ("LEG" in tags) "Português" else "Opcional", color = Novo.Text, fontSize = 12.sp, fontWeight = Novo.Regular) }
                    }
                    Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        info?.releaseDate?.let { InfoPair("Lançamento", it) }
                        info?.country?.let { InfoPair("País", it) }
                        info?.director?.let { InfoPair("Direção", it) }
                        info?.cast?.let { InfoPair("Elenco", it) }
                    }
                    }
                }
            }

            if (similar.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                Text("Semelhantes", color = Color.White, fontSize = 16.sp, fontWeight = Novo.Title)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                    itemsIndexed(similar, key = { i, s -> "$i:${s.id}" }) { _, s ->
                        GlassCard(
                            onClick = {
                                scope.launch {
                                    val found = runCatching {
                                        CatalogRepository.get(context).page(movie.playlistId, "movie", null, s.title, 0, 1).firstOrNull()
                                    }.getOrNull()
                                    if (found != null) onOpenSimilar(found)
                                    else Toast.makeText(context, "\"${s.title}\" não está na sua lista", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.width(116.dp), glow = Novo.Pink, glowBrush = Novo.Accent, focusScale = 1.06f, shape = RoundedCornerShape(14.dp),
                        ) { focused ->
                            Column(Modifier.fillMaxWidth().padding(4.dp)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Novo.Glass)) {
                                    s.poster?.let { SubcomposeAsyncImage(model = it, contentDescription = s.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(s.title, color = if (focused) Color.White else Novo.Muted, fontSize = 11.sp, fontWeight = Novo.Light, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        }
    }
}

@Composable
private fun InfoPair(label: String, value: String) {
    Column {
        Text(label, color = Novo.Dim, fontSize = 10.sp, fontWeight = Novo.Light)
        Text(value, color = Novo.Text, fontSize = 12.sp, fontWeight = Novo.Regular, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
    }
}
