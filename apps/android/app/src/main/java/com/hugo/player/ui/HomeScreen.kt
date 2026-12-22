package com.hugo.player.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.unit.Dp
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
    val repo = remember { CatalogRepository.get(context) }
    val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf(Triple(-1, -1, -1)) }
    fun loadContinue() = WatchHistory.groupContinue(WatchHistory.listContinue(context, playlistId))
    var continueItems by remember { mutableStateOf(loadContinue()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val syncing by repo.syncing.collectAsState()
    val syncErrors by repo.lastSyncError.collectAsState()
    val catalogVersion by repo.catalogVersion.collectAsState()
    val isSyncing = playlistId in syncing
    val syncError = syncErrors[playlistId]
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
    val tileFocus = remember { listOf(FocusRequester(), FocusRequester(), FocusRequester()) }
    val pillFocus = remember { listOf(FocusRequester(), FocusRequester(), FocusRequester()) }
    val continueFocus = remember { FocusRequester() }
    val liveFocus = tileFocus[0]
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
    fun countLabel(n: Int, singular: String, plural: String, fallback: String) = when {
        n < 0 || (isSyncing && n == 0) -> "Carregando…"
        allEmpty -> "Vazio · toque para atualizar"
        n == 0 -> fallback
        n == 1 -> "1 $singular"
        else -> "${nf.format(n)} $plural"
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

    /**
     * Linha do painel Minha Playlist. Em paisagem [fill] divide a altura que
     * sobra no painel entre as 6 linhas (fonte derivada da altura da linha);
     * em retrato mantém a altura natural. Assim o painel inteiro cabe sem
     * rolagem de 360dp (celular deitado) até a TV (540dp).
     */
    @Composable
    fun PanelRow(
        label: String, value: String, valueColor: Color = Color.White, big: Boolean = false,
        dot: Color? = null, last: Boolean = false, modifier: Modifier = Modifier, fill: Boolean = false,
        labelSp: Float = 14f, valueSp: Float = 15f, bigSp: Float = 23f,
    ) {
        Column(modifier) {
            Row(
                Modifier.fillMaxWidth().then(if (fill) Modifier.weight(1f) else Modifier.padding(vertical = 4.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label, color = HugoColors.TextMuted, fontSize = labelSp.sp, lineHeight = (labelSp * 1.1f).sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (dot != null) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    value, color = valueColor,
                    fontSize = (if (big) bigSp else valueSp).sp,
                    lineHeight = ((if (big) bigSp else valueSp) * 1.1f).sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
        }
    }

    @Composable
    fun PlaylistPanel(modifier: Modifier, s: Float, fillHeight: Boolean) {
        // s = escala pela altura disponível (360dp -> 0,67; TV 540dp -> 1)
        val fs = 0.82f + 0.18f * s
        val buttonH = (49f * s).coerceIn(38f, 49f).dp
        GlassPanel(
            modifier,
            contentPadding = PaddingValues(
                horizontal = (20f * s).coerceAtLeast(14f).dp,
                vertical = (12f * s).coerceAtLeast(7f).dp,
            ),
        ) {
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
                Row(Modifier.fillMaxWidth().padding(vertical = (2f * s).dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size((38f * s).coerceIn(30f, 38f).dp).clip(RoundedCornerShape(11.dp))
                            .background(HugoColors.Accent.copy(alpha = 0.16f))
                            .border(1.dp, HugoColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size((22f * s).coerceIn(18f, 22f).dp))
                    }
                    Spacer(Modifier.width((13f * s).coerceAtLeast(9f).dp))
                    Column(Modifier.weight(1f)) {
                        Text("Minha Playlist", color = Color.White, fontSize = (20f * fs).sp, lineHeight = (22f * fs).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(playlistName, color = HugoColors.TextMuted, fontSize = (13f * fs).sp, lineHeight = (15f * fs).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = HugoColors.TextMuted, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.height((7f * s).coerceAtLeast(3f).dp))
            @Composable
            fun Rows(fill: Boolean, labelSp: Float, valueSp: Float, bigSp: Float) {
                val rowMod = if (fill) Modifier.weight(1f) else Modifier
                val hasError = !isSyncing && allEmpty && syncError != null
                val statusColor = when {
                    hasError -> Color(0xFFF87171)
                    isSyncing || allEmpty -> Color(0xFFF59E0B)
                    else -> Color(0xFF34D399)
                }
                PanelRow(
                    "Status:",
                    when { isSyncing -> "Atualizando…"; hasError -> "Erro ao carregar"; allEmpty -> "Vazia"; else -> "Conectada" },
                    statusColor,
                    dot = statusColor,
                    modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp,
                )
                PanelRow("Canais:", if (counts.first < 0) "…" else nf.format(counts.first), big = true, modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp)
                PanelRow("Filmes:", if (counts.second < 0 || (isSyncing && counts.second == 0)) "…" else nf.format(counts.second), big = true, modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp)
                PanelRow("Séries:", if (counts.third < 0 || (isSyncing && counts.third == 0)) "…" else nf.format(counts.third), big = true, modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp)
                PanelRow(
                    "Vencimento da lista:",
                    expiry?.label?.removePrefix("Lista ")?.removePrefix("vence em ")?.let { it.replaceFirstChar { c -> c.uppercase() } } ?: "—",
                    modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp,
                )
                PanelRow(
                    "Atualizada:",
                    // menos de 1 min o DateUtils devolve "há 0 minuto" — vira "agora mesmo"
                    syncedAt?.let { if (now - it < 60_000) "agora mesmo" else DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase(Locale("pt", "BR")) } ?: "—",
                    last = true, modifier = rowMod, fill = fill, labelSp = labelSp, valueSp = valueSp, bigSp = bigSp,
                )
            }
            if (fillHeight) {
                // fonte das linhas sai da altura real que sobrou para elas
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val rowH = maxHeight.value / 6f
                    Column(Modifier.fillMaxSize()) {
                        Rows(
                            fill = true,
                            labelSp = (rowH * 0.55f).coerceIn(11.5f, 14f),
                            valueSp = (rowH * 0.58f).coerceIn(12f, 15f),
                            bigSp = (rowH * 0.74f).coerceIn(15f, 23f),
                        )
                    }
                }
            } else {
                Rows(fill = false, labelSp = 14f, valueSp = 15f, bigSp = 23f)
            }
            if (!isSyncing && allEmpty && syncError != null) {
                Spacer(Modifier.height((6f * s).coerceAtLeast(4f).dp))
                Text(
                    syncError,
                    color = Color(0xFFFCA5A5),
                    fontSize = (12f * fs).sp,
                    lineHeight = (15f * fs).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x26EF4444))
                        .border(1.dp, Color(0x55F87171), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
            Spacer(Modifier.height((9f * s).coerceAtLeast(5f).dp))
            HugoPillButton(
                label = if (isSyncing) "Atualizando lista…" else "Atualizar lista",
                icon = Icons.Rounded.Refresh,
                primary = true,
                onClick = { onNavigate("refresh") },
                modifier = Modifier.fillMaxWidth().height(buttonH),
                loading = isSyncing,
                minHeight = buttonH,
                fontSize = (15f * fs).sp,
            )
        }
    }

    @Composable
    fun LicenseCard(modifier: Modifier, s: Float) {
        val lic = license
        val fs = 0.82f + 0.18f * s
        val buttonH = (45f * s).coerceIn(36f, 45f).dp
        GlassPanel(
            modifier,
            contentPadding = PaddingValues(
                horizontal = (20f * s).coerceAtLeast(14f).dp,
                vertical = (11f * s).coerceAtLeast(6f).dp,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size((42f * s).coerceIn(32f, 42f).dp).clip(RoundedCornerShape(12.dp))
                        .background(HugoColors.Gold.copy(alpha = 0.12f))
                        .border(1.dp, HugoColors.Gold.copy(alpha = 0.4f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.WorkspacePremium, null, tint = HugoColors.Gold, modifier = Modifier.size((28f * s).coerceIn(22f, 28f).dp))
                }
                Spacer(Modifier.width((13f * s).coerceAtLeast(9f).dp))
                Column(Modifier.weight(1f)) {
                    Text("Plano VIP", color = Color.White, fontSize = (20f * fs).sp, lineHeight = (22f * fs).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        when {
                            lic == null -> "Licença do Hugo Player"
                            lic.plan == "lifetime" && lic.type == "premium" -> "Vitalício · sem vencimento"
                            lic.expiresAt != null -> "Licença vence em " + lic.validityLabel().removePrefix("Válido até ")
                            else -> lic.label()
                        },
                        color = HugoColors.TextMuted, fontSize = (13f * fs).sp, lineHeight = (15f * fs).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                HugoChip(
                    if (lic?.active == true) "VIP" else "TESTE",
                    filled = lic?.active == true,
                    color = HugoColors.Gold,
                )
            }
            Spacer(Modifier.height((8f * s).coerceAtLeast(4f).dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                HugoPillButton(
                    label = "Renovar",
                    onClick = { onNavigate("settings") },
                    modifier = Modifier.width((164f * s).coerceIn(124f, 164f).dp).height(buttonH),
                    trailingChevron = true,
                    minHeight = buttonH,
                    fontSize = (15f * fs).sp,
                )
            }
        }
    }

    /**
     * Coluna principal: marca, 3 tiles e atalhos. Em paisagem [fillHeight]
     * ocupa exatamente a altura recebida — logo, tiles e pílulas escalam por
     * ela (BoxWithConstraints), com respiros flexíveis; sem rolagem.
     */
    @Composable
    fun MainArea(modifier: Modifier, s: Float, fillHeight: Boolean) {
        BoxWithConstraints(modifier) {
            val areaW = maxWidth
            val tileGap = (14f * s).coerceIn(10f, 14f).dp
            val tileW = (maxWidth - tileGap * 2) / 3
            // escala local: altura real da área vs. altura "de mockup" (377dp),
            // limitada pela escala da tela para não inflar quando não há Continuar
            val ms = if (fillHeight) {
                minOf(maxHeight.value / 377f, (s / 0.80f).coerceAtMost(1f)).coerceIn(0.6f, 1f)
            } else s
            val headerFont = (44f * ms).coerceIn(20f, 44f)
            val showTagline = ms >= 0.82f
            val markSize = (84f * ms).coerceIn(42f, 84f)
            val wordmarkH = headerFont * 2f + headerFont * 0.14f + 3f +
                if (showTagline) headerFont * 0.16f + maxOf(12f, headerFont * 0.36f) * 1.25f else 0f
            val headerH = maxOf(markSize, wordmarkH)
            val pillH = (54f * ms).coerceIn(40f, 54f)
            val gap1 = (22f * ms).coerceIn(8f, 22f)
            val gap2 = (14f * ms).coerceIn(8f, 14f)
            val tileH = if (fillHeight) {
                minOf(maxHeight.value - headerH - gap1 - gap2 - pillH, tileW.value * 1.18f)
                    .coerceAtLeast(84f).dp
            } else {
                (tileW.value * 1.08f).coerceIn(96f, 164f).dp
            }
            Column(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HugoMark(size = markSize.dp)
                    Spacer(Modifier.width((18f * ms).coerceAtLeast(10f).dp))
                    HugoWordmark(
                        fontSize = headerFont.sp,
                        tagline = if (showTagline) "Seu leitor de listas" else null,
                    )
                    if (areaW >= 380.dp) {
                        Spacer(Modifier.weight(1f))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(now)),
                                color = Color.White, fontSize = (23f * (0.85f + 0.15f * ms)).sp,
                                lineHeight = (25f * (0.85f + 0.15f * ms)).sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                            Text(
                                SimpleDateFormat("EEE, d 'de' MMM", Locale("pt", "BR")).format(Date(now)),
                                color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1,
                            )
                        }
                    }
                }
                if (fillHeight) {
                    Spacer(Modifier.height((gap1 * 0.6f).dp))
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.height(gap1.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(tileGap), modifier = Modifier.fillMaxWidth()) {
                    MainTile(
                        "TV AO\nVIVO", countLabel(counts.first, "canal", "canais", "Canais ao vivo 24h"),
                        Icons.Rounded.LiveTv, Color(0xFFA78BFA),
                        Modifier.weight(1f).height(tileH).focusRequester(tileFocus[0])
                            .focusProperties { down = pillFocus[0]; right = tileFocus[1] },
                    ) { tileClick("live") }
                    MainTile(
                        "FILMES", countLabel(counts.second, "filme", "filmes", "Filmes e lançamentos"),
                        Icons.Rounded.Movie, Color(0xFFF472B6),
                        Modifier.weight(1f).height(tileH).focusRequester(tileFocus[1])
                            .focusProperties { down = pillFocus[1]; left = tileFocus[0]; right = tileFocus[2] },
                    ) { tileClick("movies") }
                    MainTile(
                        "SÉRIES", countLabel(counts.third, "série", "séries", "Séries completas"),
                        Icons.Rounded.Subscriptions, Color(0xFF22D3EE),
                        Modifier.weight(1f).height(tileH).focusRequester(tileFocus[2])
                            .focusProperties { down = pillFocus[2]; left = tileFocus[1] },
                    ) { tileClick("series") }
                }
                if (fillHeight) {
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.height((gap2 * 0.6f).dp))
                } else {
                    Spacer(Modifier.height(gap2.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(tileGap), modifier = Modifier.fillMaxWidth()) {
                    ShortcutPill(
                        "FAVORITOS", favCount.takeIf { it > 0 }?.toString(),
                        Icons.Rounded.Star, Color(0xFFF472B6),
                        Modifier.weight(1f).height(pillH.dp).focusRequester(pillFocus[0])
                            .focusProperties {
                                up = tileFocus[0]; right = pillFocus[1]
                                down = if (continueItems.isNotEmpty()) continueFocus else FocusRequester.Default
                            },
                    ) { onNavigate("favorites") }
                    ShortcutPill(
                        "BUSCAR", null,
                        Icons.Rounded.Search, Color(0xFF22D3EE),
                        Modifier.weight(1f).height(pillH.dp).focusRequester(pillFocus[1])
                            .focusProperties {
                                up = tileFocus[1]; left = pillFocus[0]; right = pillFocus[2]
                                down = if (continueItems.isNotEmpty()) continueFocus else FocusRequester.Default
                            },
                    ) { tileClick("movies") }
                    ShortcutPill(
                        "AJUSTES", null,
                        Icons.Rounded.Settings, Color(0xFFA78BFA),
                        Modifier.weight(1f).height(pillH.dp).focusRequester(pillFocus[2])
                            .focusProperties {
                                up = tileFocus[2]; left = pillFocus[1]
                                down = if (continueItems.isNotEmpty()) continueFocus else FocusRequester.Default
                            },
                    ) { onNavigate("settings") }
                }
            }
        }
    }

    @Composable
    fun ContinueBlock(compact: Boolean) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PlayArrow, null, tint = HugoColors.Pink, modifier = Modifier.size(if (compact) 17.dp else 20.dp))
            Spacer(Modifier.width(6.dp))
            Text("Continuar assistindo", color = Color.White, fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.width(12.dp))
            // dica conforme o aparelho: OK é do controle; no celular quem remove é o toque longo
            Text(
                if (DeviceIdentity.isTv(context)) "segure OK para remover" else "segure o toque para remover",
                color = HugoColors.TextDim, fontSize = if (compact) 11.sp else 12.sp, maxLines = 1,
            )
        }
        Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
        // fileira rolável pros lados (arrastar no celular, ←/→ no controle):
        // sem limite de itens; a setinha + fade na direita avisam que tem mais
        val continueState = rememberLazyListState()
        Box {
            LazyRow(
                state = continueState,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 2.dp, horizontal = 2.dp),
            ) {
                itemsIndexed(continueItems, key = { _, it -> it.key }) { ci, item ->
                    ContinueCard(
                        item, loading = opening == item.key,
                        modifier = (if (ci == 0) Modifier.focusRequester(continueFocus) else Modifier)
                            .focusProperties { up = pillFocus[ci.coerceAtMost(2)] },
                        cardWidth = if (compact) 216.dp else 256.dp,
                        cardHeight = if (compact) 56.dp else 82.dp,
                        onClick = { openContinue(item) }, onMenu = { menuFor = item },
                    )
                }
            }
            if (continueState.canScrollForward) {
                Box(
                    Modifier.align(Alignment.CenterEnd).width(44.dp)
                        .height(if (compact) 56.dp else 82.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xCC07080F)))),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Rounded.ChevronRight, "Tem mais — role para o lado", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
        }
    }

    // Paisagem (celular deitado/TV): Home inteira numa tela, sem rolagem —
    // tudo escala pela altura disponível. Continuar assistindo fica sob a
    // coluna esquerda para a direita (Playlist completa + Plano VIP) ter a
    // altura toda. Retrato empilha e pode rolar.
    BoxWithConstraints(Modifier.fillMaxSize().hugoBackdrop()) {
        val screenH = maxHeight
        val s = (maxHeight.value / 540f).coerceIn(0.62f, 1f)
        val sideBySide = maxWidth >= 640.dp && maxWidth > maxHeight
        if (sideBySide) {
            Column(
                Modifier.fillMaxSize().padding(
                    horizontal = (30f * s).coerceIn(18f, 30f).dp,
                    vertical = (17f * s * s).coerceIn(7f, 17f).dp,
                )
            ) {
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((26f * s).coerceIn(14f, 26f).dp),
                ) {
                    Column(Modifier.weight(1.42f).fillMaxHeight()) {
                        MainArea(Modifier.weight(1f).fillMaxWidth(), s, fillHeight = true)
                        if (continueItems.isNotEmpty()) {
                            Spacer(Modifier.height((10f * s).coerceIn(6f, 10f).dp))
                            ContinueBlock(compact = screenH < 500.dp)
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy((14f * s).coerceIn(9f, 14f).dp),
                    ) {
                        PlaylistPanel(Modifier.weight(1f).fillMaxWidth(), s, fillHeight = true)
                        LicenseCard(Modifier.fillMaxWidth(), s)
                    }
                }
                // dicas de tecla só onde há altura (TV); no celular deitado
                // essa altura vai para Playlist/VIP continuarem legíveis
                if (screenH >= 470.dp) {
                    Spacer(Modifier.height(10.dp))
                    HugoFooterHint(left = playlistName)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 17.dp)
            ) {
                MainArea(Modifier.fillMaxWidth(), s, fillHeight = false)
                Spacer(Modifier.height(16.dp))
                PlaylistPanel(Modifier.fillMaxWidth(), s, fillHeight = false)
                Spacer(Modifier.height(16.dp))
                LicenseCard(Modifier.fillMaxWidth(), s)
                if (continueItems.isNotEmpty()) {
                    Spacer(Modifier.height(24.dp))
                    ContinueBlock(compact = false)
                }
                Spacer(Modifier.height(13.dp))
                HugoFooterHint(left = playlistName)
            }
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
private fun ContinueCard(item: WatchHistory.ProgressItem, loading: Boolean, cardWidth: Dp = 256.dp, cardHeight: Dp = 82.dp, modifier: Modifier = Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    var longPressed by remember { mutableStateOf(false) }
    val episode = WatchHistory.isEpisode(item)
    val leftMin = if (item.durationMs > 0) ((item.durationMs - item.positionMs) / 60_000).coerceAtLeast(1) else null
    FocusSurface(
        onClick = onClick,
        onLongClick = onMenu,
        modifier = modifier.width(cardWidth).height(cardHeight)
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
            Box(Modifier.width(cardHeight * 0.68f).fillMaxHeight().background(Color(0xFF0F1220)), contentAlignment = Alignment.Center) {
                if (!item.logo.isNullOrBlank()) coil.compose.SubcomposeAsyncImage(model = item.logo, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (loading) {
                    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp, vertical = if (cardHeight < 70.dp) 6.dp else 9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    // ano fora do título: com reticências ele cortava pela metade ("Filme (20…");
                    // o ano desce para a linha de baixo, inteiro
                    val yearMatch = Regex("""\s*\((\d{4})\)\s*$""").find(item.title)
                    val shownTitle = yearMatch?.let { item.title.removeRange(it.range).trim() } ?: item.title
                    val year = yearMatch?.groupValues?.get(1)
                    Text(shownTitle, color = Color.White, fontSize = if (cardHeight < 70.dp) 13.sp else 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = when {
                        loading -> "Abrindo…"
                        episode -> listOfNotNull(episodeCode(item.subtitle), year, leftMin?.let { "faltam $it min" }).joinToString(" · ")
                        else -> listOfNotNull(year, leftMin?.let { "faltam $it min" }).joinToString(" · ").ifBlank { null }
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
 * Ícone/fonte/padding derivam do tamanho real do tile (BoxWithConstraints):
 * o título de 2 linhas ("TV AO VIVO") nunca corta embaixo, em nenhuma altura.
 */
@Composable
private fun MainTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val pad = (maxHeight.value * 0.10f).coerceIn(9f, 17f)
        val iconSize = (maxHeight.value * 0.22f).coerceIn(20f, 36f)
        val subSp = (maxHeight.value * 0.085f).coerceIn(10.5f, 13f)
        val longestWord = title.split('\n', ' ').maxOf { it.length }
        val byHeight = (maxHeight.value - 2f * pad - iconSize - 6f - subSp * 1.25f - 3f) / 2.16f
        val byWidth = (maxWidth.value - 2f * pad) / (longestWord * 0.68f + 0.4f)
        val titleSp = minOf(byHeight, byWidth).coerceIn(15f, 28f)
        FocusSurface(
            onClick = onClick,
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(18.dp),
            focusedGradient = HugoFocusGradient,
            focusScale = 1.03f,
        ) { focused ->
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(pad.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Icon(icon, null, tint = if (focused) Color.White else tint, modifier = Modifier.size(iconSize.dp))
                    Column {
                        Text(
                            title, color = Color.White, fontSize = titleSp.sp,
                            lineHeight = (titleSp * 1.08f).sp, fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp, maxLines = 2,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            subtitle,
                            color = if (focused) Color.White.copy(alpha = 0.88f) else HugoColors.TextMuted,
                            fontSize = subSp.sp, lineHeight = (subSp * 1.25f).sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 18.dp),
                        )
                    }
                }
                Icon(
                    Icons.Rounded.ChevronRight, null,
                    tint = if (focused) Color.White else HugoColors.TextDim,
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding((pad * 0.7f).dp).size((iconSize * 0.62f).coerceIn(16f, 22f).dp),
                )
            }
        }
    }
}

/**
 * Atalho da fileira de baixo: pílula de vidro com ícone colorido e rótulo.
 * A fonte do rótulo sai da largura real da pílula — "FAVORITOS" cabe inteiro
 * (sem virar "FAVORIT…") mesmo na coluna estreita do celular deitado; a
 * contagem vira selo no canto quando a pílula é estreita.
 */
@Composable
private fun ShortcutPill(
    title: String,
    caption: String?,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val narrow = maxWidth < 170.dp
        val hPad = (maxWidth.value * 0.09f).coerceIn(9f, 16f)
        val iconSize = if (maxWidth < 120.dp) 16f else (maxHeight.value * 0.42f).coerceIn(17f, 22f)
        val captionW = if (caption != null && !narrow) caption.length * 8f + 10f else 0f
        val avail = maxWidth.value - 2f * hPad - iconSize - 9f - captionW
        val fontSp = (avail / (title.length * 0.68f)).coerceIn(10f, 15f)
        FocusSurface(
            onClick = onClick,
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(15.dp),
            focusedGradient = HugoFocusGradient,
            focusScale = 1.03f,
        ) { focused ->
            Row(
                Modifier.fillMaxSize().padding(horizontal = hPad.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = if (focused) Color.White else tint, modifier = Modifier.size(iconSize.dp))
                Spacer(Modifier.width(9.dp))
                Text(
                    title, color = Color.White, fontSize = fontSp.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = (fontSp * 0.04f).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (caption != null && !narrow) {
                    Text(
                        caption,
                        color = if (focused) Color.White.copy(alpha = 0.9f) else HugoColors.TextMuted,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (caption != null && narrow) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (focused) Color.White.copy(alpha = 0.28f) else Color(0xFFF472B6).copy(alpha = 0.22f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(caption, color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}
