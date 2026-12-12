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
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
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
import com.hugo.player.ui.components.GlassPanel
import com.hugo.player.ui.components.HugoChip
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoFocusGradient
import com.hugo.player.ui.components.HugoFooterHint
import com.hugo.player.ui.components.HugoMark
import com.hugo.player.ui.components.HugoPillButton
import com.hugo.player.ui.components.HugoWordmark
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

/**
 * Home fiel ao mockup aprovado (cor original violeta/rosa/ciano):
 * esquerda = marca H + HUGO/PLAYER, 3 tiles grandes de vidro (foco acende o
 * gradiente cheio) e a fileira FAVORITOS/BUSCAR/AJUSTES; direita = painel
 * Minha Playlist (clicar troca de lista) e cartão Plano VIP (licença do PLAYER).
 * Lado a lado em qualquer landscape a partir de 640dp — o aparelho de teste tem
 * ~800–960dp de largura; o breakpoint antigo de 900dp empilhava tudo.
 * Contagens recarregam a cada etapa da sincronização (a Home abre no 1º lote,
 * quando só canais chegaram — filmes/séries entram sozinhos, sem Atualizar).
 */
@Composable
fun HomeScreen(playlistId: String, playlistName: String, onNavigate: (String) -> Unit, onPlay: (PlaybackRequest) -> Unit) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val sideBySide = config.screenWidthDp >= 640
    val tight = config.screenHeightDp < 540
    val veryTight = config.screenHeightDp < 470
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
        n == 0 -> fallback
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
    fun PanelRow(label: String, value: String, valueColor: Color = Color.White, big: Boolean = false, dot: Color? = null, last: Boolean = false) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = if (veryTight) 2.dp else if (tight) 3.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = HugoColors.TextMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (dot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                value, color = valueColor,
                fontSize = if (big) (if (veryTight) 18.sp else if (tight) 20.sp else 23.sp) else 15.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    }

    @Composable
    fun PlaylistPanel(modifier: Modifier) {
        GlassPanel(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = if (veryTight) 10.dp else if (tight) 12.dp else 14.dp)) {
            // cabeçalho clicável = trocar de lista (sem fileira extra de atalhos)
            FocusSurface(
                onClick = { onNavigate("playlists") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent,
                focusedColor = Color.White.copy(alpha = 0.06f),
                borderColor = Color.Transparent,
                focusScale = 1.01f,
            ) { _ ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp))
                            .background(HugoColors.Accent.copy(alpha = 0.16f))
                            .border(1.dp, HugoColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Minha Playlist", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(playlistName, color = HugoColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = HugoColors.TextMuted, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.height(if (tight) 4.dp else 7.dp))
            PanelRow(
                "Status:",
                when { isSyncing -> "Atualizando…"; allEmpty -> "Vazia"; else -> "Conectada" },
                if (isSyncing || allEmpty) Color(0xFFF59E0B) else Color(0xFF34D399),
                dot = if (isSyncing || allEmpty) Color(0xFFF59E0B) else Color(0xFF34D399),
            )
            PanelRow("Canais:", if (counts.first < 0) "…" else nf.format(counts.first), big = true)
            PanelRow("Filmes:", if (counts.second < 0 || (isSyncing && counts.second == 0)) "…" else nf.format(counts.second), big = true)
            PanelRow("Séries:", if (counts.third < 0 || (isSyncing && counts.third == 0)) "…" else nf.format(counts.third), big = true)
            PanelRow("Vencimento da lista:", expiry?.label?.removePrefix("Lista ")?.removePrefix("vence em ")?.let { it.replaceFirstChar { c -> c.uppercase() } } ?: "—")
            PanelRow(
                "Atualizada:",
                syncedAt?.let { DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase(Locale("pt", "BR")) } ?: "—",
                last = true,
            )
            Spacer(Modifier.height(if (tight) 8.dp else 11.dp))
            HugoPillButton(
                label = if (isSyncing) "Atualizando lista…" else "Atualizar lista",
                icon = Icons.Rounded.Refresh,
                primary = true,
                onClick = { onNavigate("refresh") },
                modifier = Modifier.fillMaxWidth().height(if (veryTight) 42.dp else if (tight) 45.dp else 49.dp),
                loading = isSyncing,
            )
        }
    }

    @Composable
    fun LicenseCard(modifier: Modifier) {
        val lic = license
        GlassPanel(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = if (veryTight) 9.dp else if (tight) 11.dp else 13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                        .background(HugoColors.Gold.copy(alpha = 0.12f))
                        .border(1.dp, HugoColors.Gold.copy(alpha = 0.4f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.WorkspacePremium, null, tint = HugoColors.Gold, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text("Plano VIP", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        when {
                            lic == null -> "Licença do Hugo Player"
                            lic.plan == "lifetime" && lic.type == "premium" -> "Vitalício · sem vencimento"
                            lic.expiresAt != null -> "Licença vence em " + lic.validityLabel().removePrefix("Válido até ")
                            else -> lic.label()
                        },
                        color = HugoColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                HugoChip(
                    if (lic?.active == true) "VIP" else "TESTE",
                    filled = lic?.active == true,
                    color = HugoColors.Gold,
                )
            }
            Spacer(Modifier.height(if (tight) 7.dp else 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                HugoPillButton(
                    label = "Renovar",
                    onClick = { onNavigate("settings") },
                    modifier = Modifier.width(164.dp).height(if (veryTight) 38.dp else if (tight) 42.dp else 45.dp),
                    trailingChevron = true,
                )
            }
        }
    }

    @Composable
    fun MainArea(modifier: Modifier) {
        val tileTitleSp = when {
            config.screenWidthDp >= 1000 -> 28.sp
            config.screenWidthDp >= 760 -> 24.sp
            config.screenWidthDp >= 640 -> 21.sp
            else -> 18.sp
        }
        Column(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HugoMark(size = if (veryTight) 50.dp else if (tight) 58.dp else 84.dp)
                Spacer(Modifier.width(18.dp))
                HugoWordmark(
                    fontSize = if (veryTight) 26.sp else if (tight) 30.sp else 44.sp,
                    tagline = "Seu leitor de listas",
                )
                if (config.screenWidthDp >= 720) {
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(now)),
                            color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            SimpleDateFormat("EEE, d 'de' MMM", Locale("pt", "BR")).format(Date(now)),
                            color = HugoColors.TextMuted, fontSize = 12.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(if (tight) 13.dp else 22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                MainTile(
                    "TV AO\nVIVO", countLabel(counts.first, "canais", "Canais ao vivo 24h"),
                    Icons.Rounded.LiveTv, Color(0xFFA78BFA), tileTitleSp,
                    Modifier.weight(1f).focusRequester(liveFocus),
                ) { tileClick("live") }
                MainTile(
                    "FILMES", countLabel(counts.second, "filmes", "Filmes e lançamentos"),
                    Icons.Rounded.Movie, Color(0xFFF472B6), tileTitleSp,
                    Modifier.weight(1f),
                ) { tileClick("movies") }
                MainTile(
                    "SÉRIES", countLabel(counts.third, "séries", "Séries completas"),
                    Icons.Rounded.Subscriptions, Color(0xFF22D3EE), tileTitleSp,
                    Modifier.weight(1f),
                ) { tileClick("series") }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                ShortcutPill(
                    "FAVORITOS", favCount.takeIf { it > 0 }?.toString(),
                    Icons.Rounded.Star, Color(0xFFF472B6), Modifier.weight(1f),
                ) { onNavigate("favorites") }
                ShortcutPill(
                    "BUSCAR", null,
                    Icons.Rounded.Search, Color(0xFF22D3EE), Modifier.weight(1f),
                ) { tileClick("movies") }
                ShortcutPill(
                    "AJUSTES", null,
                    Icons.Rounded.Settings, Color(0xFFA78BFA), Modifier.weight(1f),
                ) { onNavigate("settings") }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().hugoBackdrop().verticalScroll(rememberScrollState())
            .padding(horizontal = if (sideBySide) 30.dp else 20.dp, vertical = if (veryTight) 11.dp else if (tight) 13.dp else 17.dp)
    ) {
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp), modifier = Modifier.fillMaxWidth()) {
                MainArea(Modifier.weight(1.42f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PlaylistPanel(Modifier.fillMaxWidth())
                    LicenseCard(Modifier.fillMaxWidth())
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                MainArea(Modifier.fillMaxWidth())
                PlaylistPanel(Modifier.fillMaxWidth())
                LicenseCard(Modifier.fillMaxWidth())
            }
        }

        if (continueItems.isNotEmpty()) {
            Spacer(Modifier.height(if (tight) 16.dp else 24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, null, tint = HugoColors.Pink, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Continuar assistindo", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
        Spacer(Modifier.height(if (tight) 9.dp else 13.dp))
        HugoFooterHint(left = playlistName)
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
        modifier = Modifier.width(256.dp).height(82.dp)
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
        shape = RoundedCornerShape(15.dp),
        focusedGradient = HugoFocusGradient,
        focusScale = 1.03f,
    ) { focused ->
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(56.dp).fillMaxHeight().background(Color(0xFF0F1220)), contentAlignment = Alignment.Center) {
                if (!item.logo.isNullOrBlank()) coil.compose.SubcomposeAsyncImage(model = item.logo, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (loading) {
                    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = when {
                        loading -> "Abrindo…"
                        episode -> listOfNotNull(episodeCode(item.subtitle), leftMin?.let { "faltam $it min" }).joinToString(" · ")
                        else -> leftMin?.let { "faltam $it min" }
                    }
                    if (!line.isNullOrBlank()) Text(
                        line,
                        color = if (focused) Color.White.copy(alpha = 0.85f) else if (episode && !loading) Color(0xFFC4B5FD) else HugoColors.TextMuted,
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.18f))) {
                    Box(
                        Modifier.fillMaxWidth(item.fraction.coerceIn(0f, 1f)).fillMaxHeight()
                            .then(if (focused) Modifier.background(Color.White) else Modifier.background(HugoFocusGradient))
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueMenu(title: String, subtitle: String?, onContinue: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(330.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(HugoColors.Panel)
                .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(20.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            subtitle?.let { Text(episodeCode(it) ?: it, color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1) }
            Spacer(Modifier.height(16.dp))
            HugoPillButton(
                label = "Continuar", icon = Icons.Rounded.PlayArrow, primary = true,
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().height(50.dp).focusRequester(first),
            )
            Spacer(Modifier.height(8.dp))
            HugoPillButton(
                label = "Remover de Continuar assistindo",
                onClick = onRemove,
                modifier = Modifier.fillMaxWidth().height(50.dp),
            )
            Spacer(Modifier.height(8.dp))
            HugoPillButton(
                label = "Cancelar",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(50.dp),
            )
        }
    }
    LaunchedEffect(Unit) { delay(50); runCatching { first.requestFocus() } }
}

/**
 * Tile principal do mockup: vidro escuro, ícone de linha colorido no topo,
 * título grande embaixo, contagem e chevron. Focado = gradiente cheio.
 */
@Composable
private fun MainTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    titleSp: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val config = LocalConfiguration.current
    val height = when {
        config.screenHeightDp < 470 -> 104.dp
        config.screenHeightDp < 540 -> 116.dp
        else -> 164.dp
    }
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(height),
        shape = RoundedCornerShape(18.dp),
        focusedGradient = HugoFocusGradient,
        focusScale = 1.03f,
    ) { focused ->
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(17.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(icon, null, tint = if (focused) Color.White else tint, modifier = Modifier.size(36.dp))
                Column {
                    Text(
                        title, color = Color.White, fontSize = titleSp,
                        lineHeight = titleSp * 1.08f, fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp, maxLines = 2,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        subtitle,
                        color = if (focused) Color.White.copy(alpha = 0.88f) else HugoColors.TextMuted,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 22.dp),
                    )
                }
            }
            Icon(
                Icons.Rounded.ChevronRight, null,
                tint = if (focused) Color.White else HugoColors.TextDim,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(22.dp),
            )
        }
    }
}

/** Atalho da fileira de baixo: pílula de vidro com ícone colorido e rótulo. */
@Composable
private fun ShortcutPill(
    title: String,
    caption: String?,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(54.dp),
        shape = RoundedCornerShape(15.dp),
        focusedGradient = HugoFocusGradient,
        focusScale = 1.03f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = if (focused) Color.White else tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(11.dp))
            Text(
                title, color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (caption != null) {
                Text(
                    caption,
                    color = if (focused) Color.White.copy(alpha = 0.9f) else HugoColors.TextMuted,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
