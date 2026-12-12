package com.hugo.player.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.LicenseRepository
import com.hugo.player.data.LicenseStatus
import com.hugo.player.data.PlaylistRepository
import com.hugo.player.data.SeriesEpisodes
import com.hugo.player.data.WatchHistory
import com.hugo.player.player.PlaybackRequest
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.hugoBackdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val LiveBrush = Brush.linearGradient(listOf(Color(0xFF6D28D9), Color(0xFFEC4899)))
private val MoviesBrush = Brush.linearGradient(listOf(Color(0xFFEC4899), Color(0xFF8B5CF6)))
private val SeriesBrush = Brush.linearGradient(listOf(Color(0xFF0891B2), Color(0xFF6D28D9)))
private val PanelColor = Color(0xCC171736)

/**
 * Home Direção B na cor original do Hugo: logo grande + tiles à esquerda,
 * painel Minha Playlist e cartão Plano VIP (licença do PLAYER) à direita.
 * Contagens recarregam a cada etapa da sincronização (a Home abre no 1º lote,
 * quando só canais chegaram — filmes/séries entram sozinhos, sem Atualizar).
 */
@Composable
fun HomeScreen(playlistId: String, playlistName: String, onNavigate: (String) -> Unit, onPlay: (PlaybackRequest) -> Unit) {
    val context = LocalContext.current
    val repo = remember { CatalogRepository.get(context) }
    val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf(Triple(-1, -1, -1)) }
    fun loadContinue() = WatchHistory.groupContinue(WatchHistory.listContinue(context, playlistId))
    var continueItems by remember { mutableStateOf(loadContinue()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val syncing by repo.syncing.collectAsState()
    val catalogVersion by repo.catalogVersion.collectAsState()
    val isSyncing = playlistId in syncing
    val syncedAt = remember(playlistId, catalogVersion) { PlaylistRepository.syncedAt(context, playlistId) }
    val expiryVersion by com.hugo.player.data.ListExpiry.version.collectAsState()
    val expiry = remember(playlistId, expiryVersion) { com.hugo.player.data.ListExpiry.get(context, playlistId) }
    LaunchedEffect(playlistId) { com.hugo.player.data.ListExpiry.refreshIfStale(context, playlistId, LiveTvCache.playlistUrl) }
    var license by remember { mutableStateOf<LicenseStatus?>(null) }
    LaunchedEffect(Unit) {
        val id = DeviceIdentity.get(context)
        license = runCatching { LicenseRepository.status(id.deviceId, id.deviceKey) }.getOrNull()
    }
    val favCount = remember(playlistId) { runCatching { WatchHistory.listFavorites(context).count { it.playlistId == playlistId } }.getOrDefault(0) }
    val liveFocus = remember { FocusRequester() }
    var menuFor by remember { mutableStateOf<WatchHistory.ProgressItem?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(playlistId, catalogVersion) {
        counts = Triple(repo.mergedLiveCount(playlistId), repo.mergedMovieCount(playlistId), repo.seriesCount(playlistId, null, null))
        continueItems = loadContinue()
    }
    LaunchedEffect(Unit) {
        runCatching { liveFocus.requestFocus() }
        while (true) { delay(30_000); now = System.currentTimeMillis() }
    }
    val nf = remember { NumberFormat.getIntegerInstance(Locale("pt", "BR")) }
    val allEmpty = counts.first == 0 && counts.second == 0 && counts.third == 0
    fun countLabel(n: Int, unit: String, fallback: String) = when {
        n < 0 || (isSyncing && n == 0) -> "Carregando…"
        allEmpty -> "Vazio · toque para atualizar"
        n == 0 -> "Vazio"
        else -> "${nf.format(n)} $unit"
    }
    fun tileClick(route: String) = onNavigate(if (allEmpty && !isSyncing) "refresh" else route)

    fun openContinue(item: WatchHistory.ProgressItem) {
        if (opening != null) return
        val base = PlaybackRequest(url = item.url, title = item.title, subtitle = item.subtitle, isLive = false, playlistId = item.playlistId, logo = item.logo)
        if (!WatchHistory.isEpisode(item)) { onPlay(base); return }
        opening = item.key
        scope.launch {
            val job = CoroutineScope(Dispatchers.IO).async {
                runCatching {
                    val loaded = SeriesEpisodes.load(context, item.playlistId, item.title)
                    SeriesEpisodes.queueAfter(loaded.episodes, item.url, item.subtitle) { ep ->
                        PlaybackRequest(url = ep.url, title = item.title, subtitle = epLabel(ep), isLive = false, playlistId = item.playlistId, logo = item.logo)
                    }
                }.getOrNull()
            }
            val queue = withTimeoutOrNull(8_000) { job.await() }.orEmpty()
            opening = null
            onPlay(base.copy(queue = queue))
        }
    }

    @Composable
    fun PanelRow(label: String, value: String, valueColor: Color = Color.White, big: Boolean = false) {
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = HugoColors.TextMuted, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(value, color = valueColor, fontSize = if (big) 24.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        HorizontalDivider(color = Color(0x1FFFFFFF))
    }

    @Composable
    fun PlaylistPanel(modifier: Modifier) {
        Column(modifier.clip(RoundedCornerShape(18.dp)).background(PanelColor).border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(18.dp)).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(HugoColors.Accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Minha Playlist", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(playlistName, color = HugoColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = HugoColors.TextMuted)
            }
            Spacer(Modifier.height(10.dp))
            PanelRow("Status:", when { isSyncing -> "● Atualizando…"; allEmpty -> "● Vazia"; else -> "● Conectada" },
                if (isSyncing) Color(0xFFF59E0B) else if (allEmpty) Color(0xFFF59E0B) else Color(0xFF34D399))
            PanelRow("Canais:", if (counts.first < 0) "…" else nf.format(counts.first), big = true)
            PanelRow("Filmes:", if (counts.second < 0 || (isSyncing && counts.second == 0)) "…" else nf.format(counts.second), big = true)
            PanelRow("Séries:", if (counts.third < 0 || (isSyncing && counts.third == 0)) "…" else nf.format(counts.third), big = true)
            PanelRow("Vencimento da lista:", expiry?.label?.removePrefix("Lista ")?.removePrefix("vence em ")?.let { it.replaceFirstChar { c -> c.uppercase() } } ?: "—")
            PanelRow("Atualizada:", syncedAt?.let { DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase(Locale("pt", "BR")) } ?: "—")
            Spacer(Modifier.height(14.dp))
            FocusSurface(onClick = { onNavigate("refresh") }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(12.dp), color = Color.Transparent, focusScale = 1.02f) { focused ->
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(HugoColors.Accent, HugoColors.Pink))), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isSyncing) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(if (isSyncing) "Atualizando lista…" else "Atualizar lista", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    if (focused) Box(Modifier.fillMaxSize().border(3.dp, Color.White, RoundedCornerShape(12.dp)))
                }
            }
        }
    }

    @Composable
    fun LicenseCard(modifier: Modifier) {
        val lic = license
        Column(modifier.clip(RoundedCornerShape(18.dp)).background(PanelColor).border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(18.dp)).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.WorkspacePremium, null, tint = Color(0xFFFACC15), modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Plano VIP", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            lic == null -> "Licença do Hugo Player"
                            lic.plan == "lifetime" && lic.type == "premium" -> "Vitalício · sem vencimento"
                            lic.expiresAt != null -> "Licença vence em " + lic.validityLabel().removePrefix("Válido até ")
                            else -> lic.label()
                        },
                        color = HugoColors.TextMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.clip(RoundedCornerShape(50)).background(HugoColors.Accent).padding(horizontal = 14.dp, vertical = 5.dp)) {
                    Text(if (lic?.active == true) "VIP" else "TESTE", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FocusSurface(onClick = { onNavigate("settings") }, modifier = Modifier.width(170.dp).height(48.dp), shape = RoundedCornerShape(12.dp), color = Color.Transparent, focusedColor = HugoColors.Accent.copy(alpha = 0.35f), focusBorderColor = HugoColors.Pink, focusScale = 1.03f) { _ ->
                    Row(Modifier.fillMaxSize().border(1.5.dp, HugoColors.Pink, RoundedCornerShape(12.dp)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text("Renovar", color = Color(0xFFF9A8D4), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Icon(Icons.Rounded.ChevronRight, null, tint = Color(0xFFF9A8D4))
                    }
                }
            }
        }
    }

    @Composable
    fun MainArea(modifier: Modifier) {
        Column(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.hugo.player.R.drawable.hugo_logo_mark),
                    contentDescription = null,
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(18.dp)),
                )
                Spacer(Modifier.width(18.dp))
                Column {
                    Text("HUGO", color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 44.sp)
                    Text("PLAYER", color = HugoColors.Accent, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 44.sp)
                    Text("Seu leitor de listas", color = Color(0xFFCBD5E1), fontSize = 17.sp)
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(now)), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(SimpleDateFormat("EEE, d 'de' MMM", Locale("pt", "BR")).format(Date(now)), color = HugoColors.TextMuted, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(26.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                MainTile("TV AO\nVIVO", countLabel(counts.first, "canais", "Canais ao vivo 24h"), Icons.Rounded.LiveTv, LiveBrush, Modifier.weight(1f).focusRequester(liveFocus)) { tileClick("live") }
                MainTile("FILMES", countLabel(counts.second, "filmes", "Filmes e lançamentos"), Icons.Rounded.Movie, MoviesBrush, Modifier.weight(1f)) { tileClick("movies") }
                MainTile("SÉRIES", countLabel(counts.third, "séries", "Séries completas"), Icons.Rounded.Subscriptions, SeriesBrush, Modifier.weight(1f)) { tileClick("series") }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                ShortcutChip("FAVORITOS", favCount.takeIf { it > 0 }?.let { "$it salvo(s)" }, Icons.Rounded.Favorite, Color(0xFFF472B6), Modifier.weight(1f)) { onNavigate("favorites") }
                ShortcutChip("BUSCAR", "Filmes e séries", Icons.Rounded.Search, Color(0xFF22D3EE), Modifier.weight(1f)) { tileClick("movies") }
                ShortcutChip("AJUSTES", null, Icons.Rounded.Settings, Color(0xFFA78BFA), Modifier.weight(1f)) { onNavigate("settings") }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                ShortcutChip("PLAYLISTS", "Trocar ou adicionar listas", Icons.AutoMirrored.Rounded.FormatListBulleted, Color(0xFFA78BFA), Modifier.weight(1f)) { onNavigate("playlists") }
                ShortcutChip("TROCAR LISTA", playlistName, Icons.Rounded.SwapHoriz, Color(0xFF2DD4BF), Modifier.weight(1f)) { onNavigate("playlists") }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().hugoBackdrop().verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 26.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 900.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp), modifier = Modifier.fillMaxWidth()) {
                    MainArea(Modifier.weight(1.55f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        PlaylistPanel(Modifier.fillMaxWidth())
                        LicenseCard(Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    MainArea(Modifier.fillMaxWidth())
                    PlaylistPanel(Modifier.fillMaxWidth())
                    LicenseCard(Modifier.fillMaxWidth())
                }
            }
        }

        if (continueItems.isNotEmpty()) {
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, null, tint = HugoColors.Accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(6.dp))
                Text("Continuar assistindo", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text("segure OK para remover", color = HugoColors.TextDim, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 4.dp, horizontal = 2.dp)) {
                items(continueItems, key = { it.key }) { item ->
                    ContinueCard(item, loading = opening == item.key, onClick = { openContinue(item) }, onMenu = { menuFor = item })
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(playlistName, color = HugoColors.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("OK  selecionar   ·   VOLTAR  sair", color = HugoColors.TextDim, fontSize = 13.sp)
        }
    }

    menuFor?.let { item ->
        ContinueMenu(
            title = item.title,
            subtitle = item.subtitle?.takeIf { WatchHistory.isEpisode(item) },
            onContinue = { menuFor = null; openContinue(item) },
            onRemove = {
                WatchHistory.removeContinue(context, item)
                menuFor = null
                continueItems = loadContinue()
                runCatching { liveFocus.requestFocus() }
            },
            onDismiss = { menuFor = null },
        )
    }
}


/** "T2 · E05" do subtítulo (sem o nome do episódio), para caber no cartão. */
private fun episodeCode(subtitle: String?): String? =
    subtitle?.let { Regex("""^(T\d+ · E\d+|Temporada \d+)""").find(it)?.value }

@Composable
private fun ContinueCard(item: WatchHistory.ProgressItem, loading: Boolean, onClick: () -> Unit, onMenu: () -> Unit) {
    var longPressed by remember { mutableStateOf(false) }
    val episode = WatchHistory.isEpisode(item)
    val leftMin = if (item.durationMs > 0) ((item.durationMs - item.positionMs) / 60_000).coerceAtLeast(1) else null
    FocusSurface(
        onClick = onClick,
        onLongClick = onMenu,
        modifier = Modifier.width(270.dp).height(92.dp)
            // controle: segurar OK ou ≡ (MENU) abre o menu (remover)
            .onPreviewKeyEvent { ev ->
                val code = ev.key.nativeKeyCode
                val ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
                when {
                    ev.type == KeyEventType.KeyDown && code == android.view.KeyEvent.KEYCODE_MENU -> { onMenu(); true }
                    ev.type == KeyEventType.KeyDown && ok && ev.nativeKeyEvent.repeatCount > 0 -> { if (!longPressed) { longPressed = true; onMenu() }; true }
                    ev.type == KeyEventType.KeyUp && ok && longPressed -> { longPressed = false; true }
                    else -> false
                }
            },
        shape = RoundedCornerShape(14.dp),
        focusBorderWidth = 3.dp,
    ) { _ ->
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(62.dp).fillMaxHeight().background(Color(0xFF0F1220)), contentAlignment = Alignment.Center) {
                if (!item.logo.isNullOrBlank()) coil.compose.SubcomposeAsyncImage(model = item.logo, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (loading) {
                    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = when {
                        loading -> "Abrindo…"
                        episode -> listOfNotNull(episodeCode(item.subtitle), leftMin?.let { "faltam $it min" }).joinToString(" · ")
                        else -> leftMin?.let { "faltam $it min" }
                    }
                    if (!line.isNullOrBlank()) Text(line, color = if (episode && !loading) HugoColors.Accent else HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(item.fraction).fillMaxHeight().background(HugoColors.Accent))
                }
            }
        }
    }
}

@Composable
private fun ContinueMenu(title: String, subtitle: String?, onContinue: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(320.dp).background(HugoColors.Panel, RoundedCornerShape(16.dp)).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            subtitle?.let { Text(episodeCode(it) ?: it, color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1) }
            Spacer(Modifier.height(14.dp))
            listOf("Continuar" to onContinue, "Remover de Continuar assistindo" to onRemove, "Cancelar" to onDismiss).forEachIndexed { i, (label, action) ->
                FocusSurface(
                    onClick = action,
                    modifier = Modifier.fillMaxWidth().height(46.dp).padding(vertical = 3.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    color = if (i == 1) Color(0x55EC4899) else HugoColors.CardAlt,
                    focusedColor = if (i == 1) Color(0xFFEC4899) else HugoColors.Accent,
                    focusBorderWidth = 3.dp,
                    focusScale = 1.02f,
                    shape = RoundedCornerShape(10.dp),
                ) { _ -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) } }
            }
        }
    }
    LaunchedEffect(Unit) { delay(50); runCatching { first.requestFocus() } }
}

@Composable
private fun MainTile(title: String, subtitle: String, icon: ImageVector, brush: Brush, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.height(190.dp), shape = RoundedCornerShape(18.dp), focusScale = 1.05f) { focused ->
        Box(Modifier.fillMaxSize().background(brush)) {
            Icon(icon, null, tint = Color.White.copy(alpha = 0.16f), modifier = Modifier.size(112.dp).align(Alignment.BottomEnd).offset(x = 18.dp, y = 18.dp))
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Column {
                    Text(title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text(subtitle, color = Color.White.copy(alpha = 0.92f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (focused) Box(Modifier.fillMaxSize().border(3.dp, Color.White, RoundedCornerShape(18.dp)))
        }
    }
}

/** Atalho: cartão arredondado com ícone num círculo colorido, nome e uma linha de apoio. Foco = realce na cor do atalho. */
@Composable
private fun ShortcutChip(title: String, caption: String?, icon: ImageVector, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(78.dp),
        shape = shape,
        color = Color(0x0FFFFFFF),
        focusedColor = tint.copy(alpha = 0.18f),
        focusBorderWidth = 2.dp,
        focusBorderColor = tint,
        focusScale = 1.03f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize()
                .then(if (focused) Modifier else Modifier.border(1.dp, Color(0x1AFFFFFF), shape))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (focused) tint else tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = if (focused) Color(0xFF0B0D16) else tint, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (caption != null) Text(caption, color = if (focused) Color.White.copy(alpha = 0.8f) else HugoColors.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
