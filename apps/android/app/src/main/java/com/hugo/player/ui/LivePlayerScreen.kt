package com.hugo.player.ui

import com.hugo.player.data.AppSettings
import com.hugo.player.data.LiveQuality
import com.hugo.player.ui.components.lazyFocusRestore
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hugo.player.data.AdultLock
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.CrashLog
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.DeviceMemory
import com.hugo.player.data.LiveRecents
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.CategoryEntity
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.data.epg.EpgNowNext
import com.hugo.player.data.epg.EpgProgram
import com.hugo.player.data.epg.LiveEpg
import com.hugo.player.player.HugoPlayerFactory
import com.hugo.player.ui.components.ChannelLogo
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.cleanCategoryName
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val LIVE_WINDOW_NORMAL = 5000
internal const val LIVE_WINDOW_LOW_RAM = 300
internal fun liveWindowSize(lowRam: Boolean): Int = if (lowRam) LIVE_WINDOW_LOW_RAM else LIVE_WINDOW_NORMAL
private const val MAX_LIVE_RETRIES = 6
private const val BANNER_MS = 3_000L
private const val STALL_BUFFERING_MS = 15_000L
private const val STALL_FROZEN_MS = 12_000L



/**
 * Player só da TV ao vivo: CH+/- zapeia sempre; ▲▼ mostram a barra (se escondida) e depois zapeiam; número pelo controle, lista lateral (←),
 * OK foca a fileira de controles da barra única inferior (canal + EPG + Pausar/Canais/Qualidade·atual/Tela·modo/Guia/Próx. canal/Menu),
 * ← lista lateral, →/MENU abre o Menu (card grudado na barra, ancorado no botão, sem cobrir nome nem botões),
 * GUIDE guia/EPG, reconexão automática e parada ao sair do app.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LivePlayerScreen(request: LivePlayRequest, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repo = remember { CatalogRepository.get(context) }
    val src = request.source

    // lista ativa do zap: começa na que veio da tela, mas trocar de categoria no painel
    // troca o filtro aqui dentro, sem sair do player (layout aprovado intocado)
    var activeFilter by remember { mutableStateOf(src.filter) }
    var activeQuery by remember { mutableStateOf(src.query) }
    var activeTitle by remember { mutableStateOf(src.title) }
    var usingFixedList by remember { mutableStateOf(request.fixedList != null) }
    var channels by remember { mutableStateOf(request.fixedList ?: listOf(request.channel)) }
    var offset by remember { mutableIntStateOf(if (request.fixedList != null) 0 else request.number - 1) }
    var index by remember { mutableIntStateOf(if (request.fixedList != null) (request.number - 1).coerceIn(0, (channels.size - 1).coerceAtLeast(0)) else 0) }
    val current = channels.getOrNull(index) ?: request.channel
    var previous by remember { mutableStateOf<Pair<Int, ChannelEntity>?>(null) }
    // qualidades do mesmo canal (SD/HD/FHD/4K): a linha da lista é 1 só; aqui escolhe qual tocar
    var variants by remember { mutableStateOf(listOf(request.channel)) }
    var variantIdx by remember { mutableIntStateOf(0) }
    var resolvedFor by remember { mutableStateOf<Long?>(null) }
    val variantGroup = if (activeQuery.isNotBlank()) null else LiveFilters.group(activeFilter)
    val playCh = (if (resolvedFor == current.id) variants.getOrNull(variantIdx) else null) ?: current
    val qualityLabels = remember(variants) { LiveQuality.labels(variants.map { it.name }) }
    val hasQualities = resolvedFor == current.id && variants.size > 1

    var format by remember { mutableStateOf(LiveFormat.AUTO) }
    // tentativas do canal atual (.m3u8 <-> .ts etc.); attempt = qual está tocando
    var attempts by remember { mutableStateOf(liveAttempts(current.url, format)) }
    var attempt by remember { mutableIntStateOf(0) }
    var attemptsBase by remember { mutableStateOf(current.url) }
    val playUrl = attempts.getOrNull(attempt)?.url ?: playCh.url
    val forceHls = attempts.getOrNull(attempt)?.forceHls ?: false
    var screenMode by remember { mutableStateOf(LiveScreenMode.from(AppSettings.liveScreenMode)) }
    var videoAspect by remember { mutableFloatStateOf(0f) }
    // formato que está TOCANDO de verdade (null até a primeira imagem)
    var playing by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var bufferingSince by remember { mutableLongStateOf(0L) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var retryCount by remember { mutableIntStateOf(0) }
    /** canal/qualidade que já tentou a VPN depois de um 403/451 (só 1x: evita laço) */
    var vpnTriedUrl by remember { mutableStateOf<String?>(null) }
    /** tentativas já feitas depois de a VPN ligar para [vpnTriedUrl] (máx. 2: a 1ª + 1 extra) */
    var vpnPostTries by remember { mutableIntStateOf(0) }
    var vpnNotice by remember { mutableStateOf<String?>(null) }
    val vpnStatus by com.hugo.player.vpn.VpnManager.status.collectAsState()
    var reconnectTick by remember { mutableIntStateOf(0) }
    var foreground by remember { mutableStateOf(true) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }

    var sleep by remember { mutableStateOf(SleepOption.OFF) }
    var sleepEndAt by remember { mutableStateOf<Long?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showBanner by remember { mutableStateOf(true) }
    var bannerTick by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }
    var listFocused by remember { mutableStateOf(false) }
    /** categorias da lista (faixa de chips no topo do painel, separadas como na tela de canais) */
    var panelCategories by remember { mutableStateOf<List<CategoryEntity>>(emptyList()) }
    /** categoria aberta no painel (pode ser outra que a do canal tocando) */
    var browsingFilter by remember { mutableStateOf(livePanelInitialFilter(src.filter, src.query, request.channel.group)) }
    var panelChannels by remember { mutableStateOf<List<ChannelEntity>>(emptyList()) }
    var panelLoading by remember { mutableStateOf(false) }
    /** foco do D-pad está na faixa de categorias (senão, na lista de canais) */
    var listZoneCategories by remember { mutableStateOf(false) }
    /** canal focado no painel (↑ no primeiro sobe para a faixa de categorias) */
    var focusedPanelChannel by remember { mutableIntStateOf(0) }
    /** ↓ na faixa de categorias esperando os canais da categoria chegarem para receber o foco */
    var pendingChannelFocus by remember { mutableStateOf(false) }
    var browseJob by remember { mutableStateOf<Job?>(null) }
    /** card aberto grudado na barra (null = nenhum); nunca painel lateral nem flutuante */
    var popover by remember { mutableStateOf<LpPopover?>(null) }
    var popoverFocused by remember { mutableStateOf(false) }
    var popoverFocusTick by remember { mutableIntStateOf(0) }
    var handledPopoverFocusTick by remember { mutableIntStateOf(0) }
    /** faixas embutidas reais do stream atual (áudio/legenda só aparecem no Menu se existirem) */
    var audioTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var textTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var showGuide by remember { mutableStateOf(false) }
    var guideFocused by remember { mutableStateOf(false) }
    /** aviso curto dentro da barra (ex.: qualidade lembrada não existe mais neste canal) */
    var qualityNotice by remember { mutableStateOf<String?>(null) }
    /** botão que deve recuperar o foco do D-pad ao fechar painel/lista/guia */
    var buttonRefocus by remember { mutableStateOf<FocusRequester?>(null) }
    var guidePrograms by remember { mutableStateOf<List<EpgProgram>>(emptyList()) }
    var guideLoading by remember { mutableStateOf(false) }
    var digits by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf<EpgNowNext?>(null) }
    val listEpg = remember { mutableStateMapOf<String, EpgNowNext>() }

    var controlsFocused by remember { mutableStateOf(false) }
    var focusControlsTick by remember { mutableIntStateOf(0) }
    val controlsFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val catFocus = remember { FocusRequester() }
    val popoverFocus = remember { FocusRequester() }
    val qualityFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val channelsFocus = remember { FocusRequester() }
    val guideButtonFocus = remember { FocusRequester() }
    val guideFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val catState = rememberLazyListState()
    /** largura do painel de canais (categorias + canais); em tela estreita, o de sempre */
    val panelWidthDp = minOf(560, LocalConfiguration.current.screenWidthDp - 24).coerceAtLeast(344)

    val lowRam = remember { DeviceMemory.isLowRam(context) }
    val windowSize = remember(lowRam) { liveWindowSize(lowRam) }
    val exoPlayer = remember { HugoPlayerFactory.create(context, playerUserAgent(context), decoderFallback = true, lowMemoryLive = lowRam) }
    // timer de desligar: pausa e sai
    LaunchedEffect(sleepEndAt) {
        val end = sleepEndAt ?: return@LaunchedEffect
        while (System.currentTimeMillis() < end) { nowMs = System.currentTimeMillis(); delay(1_000) }
        exoPlayer.pause()
        onBack()
    }

    // lista para zapear (mesma ordem/numeração da tela)
    suspend fun loadWindowAround(number: Int): Boolean {
        if (usingFixedList) return false
        val group = if (activeQuery.isNotBlank()) null else LiveFilters.group(activeFilter)
        val start = (number - 1 - windowSize / 2).coerceAtLeast(0)
        val list = repo.liveWindow(src.playlistId, group, activeQuery, start, windowSize)
        val i = number - 1 - start
        if (i !in list.indices) return false
        channels = list; offset = start; index = i
        return true
    }
    LaunchedEffect(Unit) {
        // categorias do painel: as mesmas da tela de canais; adulta trancada não aparece
        // aqui (sem PIN dentro do player — desbloqueia na tela de canais, como hoje)
        panelCategories = runCatching { repo.getCategoriesMerged(src.playlistId, "live") }.getOrDefault(emptyList())
            .filter { !(AdultLock.isAdultCategory(it.name) && AdultLock.isLocked(context)) }
        if (!usingFixedList) {
            val ok = loadWindowAround(request.number)
            if (ok && channels[index].url != request.channel.url) {
                // a lista mudou desde a tela: procura o canal pela URL
                val j = channels.indexOfFirst { it.url == request.channel.url }
                if (j >= 0) index = j else { channels = listOf(request.channel); offset = request.number - 1; index = 0 }
            }
        }
    }

    /** focusControls: INFO/GUIDE mostra o overlay já com foco nos controles; zap mantém o foco no player (▲▼ zapeia). */
    fun bannerNow(focusControls: Boolean = false) {
        showBanner = true; bannerTick++
        if (focusControls) focusControlsTick++
    }

    fun openGuide() {
        guidePrograms = emptyList(); guideLoading = true
        showList = false; popover = null; popoverFocused = false; guideFocused = false; showGuide = true
    }

    fun openList() {
        popover = null; popoverFocused = false; listFocused = false
        browsingFilter = livePanelInitialFilter(activeFilter, activeQuery, current.group)
        listZoneCategories = false
        pendingChannelFocus = false
        focusedPanelChannel =
            if (livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)) index else 0
        showList = true
    }

    /** Abre uma categoria no painel (só navega; o canal tocando não muda). */
    fun browseCategory(filter: String) {
        if (filter == browsingFilter) return
        browsingFilter = filter
    }

    /** Foco passou numa categoria: abre com atraso, para não recarregar a cada passo do D-pad. */
    fun focusCategory(filter: String) {
        // foco voltou para a faixa: cancela um ↓ pendente (não puxa o foco para baixo sozinho)
        pendingChannelFocus = false
        browseJob?.cancel()
        browseJob = scope.launch { delay(350); browseCategory(filter) }
    }

    /**
     * Fecha o seletor; se o foco do D-pad estava nele, devolve ao botão que o abriu.
     * O pedido fica pendente ([buttonRefocus]) para não brigar com o foco-raiz dos efeitos.
     */
    fun closePopover(refocus: FocusRequester? = null) {
        val wasFocused = popoverFocused
        popover = null; popoverFocused = false
        bannerNow()
        if (wasFocused && refocus != null) buttonRefocus = refocus
    }

    /** Fecha a lista de canais; com foco do D-pad nela, o foco volta ao botão Canais. */
    fun closeList() {
        val wasFocused = listFocused
        pendingChannelFocus = false
        browseJob?.cancel()
        showList = false; listFocused = false
        bannerNow()
        if (wasFocused) buttonRefocus = channelsFocus
    }

    /** Fecha o guia; com foco do D-pad nele, o foco volta ao botão Guia. */
    fun closeGuide() {
        val wasFocused = guideFocused
        showGuide = false; guideFocused = false
        bannerNow()
        if (wasFocused) buttonRefocus = guideButtonFocus
    }

    /** Abre/troca o card grudado na barra. [focusInside] = veio de tecla (→/MENU), foco já entra nele. */
    fun togglePopover(kind: LpPopover, focusInside: Boolean = false) {
        if (popover == kind) closePopover(if (kind == LpPopover.QUALITY) qualityFocus else menuFocus)
        else {
            showList = false; showGuide = false; popover = kind; bannerNow()
            if (focusInside) popoverFocusTick++
        }
    }

    fun zapTo(i: Int) {
        if (i !in channels.indices || i == index) return
        previous = index to current
        index = i
        // trocou de canal: seletor fecha (faixas/qualidades são do canal anterior);
        // se o foco estava nele, volta para a raiz (▲▼/OK continuam respondendo)
        val wasPopoverFocused = popoverFocused
        if (popover != null) closePopover()
        if (wasPopoverFocused) buttonRefocus = rootFocus
        qualityNotice = null
        bannerNow()
    }

    fun zap(delta: Int) {
        if (channels.isEmpty()) return
        val target = index + delta
        when {
            target in channels.indices -> zapTo(target)
            !usingFixedList -> scope.launch {
                val number = offset + target + 1
                if (number >= 1 && loadWindowAround(number)) bannerNow()
                else if (channels.size > 1) zapTo(if (target < 0) channels.size - 1 else 0)
            }
            channels.size > 1 -> zapTo(if (target < 0) channels.size - 1 else 0)
        }
    }

    fun jumpToNumber(n: Int) {
        val i = n - offset - 1
        if (i in channels.indices) { zapTo(i); return }
        scope.launch { if (loadWindowAround(n)) bannerNow() }
    }

    /**
     * Escolheu um canal no painel: se a categoria aberta é a lista que está tocando,
     * zapeia nela; se é outra categoria, a lista ativa vira ela (zap, números e
     * qualidades passam a ser dela) e o canal escolhido toca — sem sair do player.
     */
    fun pickPanelChannel(i: Int) {
        // lista anterior ainda visível enquanto a categoria nova carrega: não escolhe dela
        if (panelLoading && !livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)) return
        if (livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)) {
            zapTo(i)
        } else {
            if (i !in panelChannels.indices) return
            previous = null
            activeFilter = browsingFilter
            activeQuery = ""
            activeTitle = liveFilterTitle(browsingFilter)
            usingFixedList = false
            channels = panelChannels
            offset = 0
            index = i
            val wasPopoverFocused = popoverFocused
            if (popover != null) closePopover()
            if (wasPopoverFocused) buttonRefocus = rootFocus
            qualityNotice = null
            bannerNow()
        }
        closeList()
    }

    // troca de canal -> qual qualidade tocar (fora da tela principal; a lista já vem agrupada do banco)
    LaunchedEffect(current.id) {
        qualityNotice = null
        val list = if (AppSettings.groupLiveQualities) runCatching { repo.variantsOf(current, variantGroup) }.getOrNull() else null
        val vs = list?.takeIf { l -> l.any { it.id == current.id } } ?: listOf(current)
        variants = vs
        if (vs.size > 1) {
            val (idx, notice) = pickLiveVariant(
                vs.map { it.name },
                AppSettings.rememberedLiveQuality(src.playlistId, LiveQuality.parse(current.name).key),
                AppSettings.preferredLiveQuality,
            )
            variantIdx = idx
            qualityNotice = notice
        } else variantIdx = 0
        resolvedFor = current.id
    }
    // aviso de qualidade some sozinho (não fica ocupando a barra)
    LaunchedEffect(qualityNotice) {
        if (qualityNotice != null) { delay(4_500); qualityNotice = null }
    }

    fun chooseQuality(i: Int) {
        if (i !in variants.indices) return
        variantIdx = i
        qualityLabels.getOrNull(i)?.let { AppSettings.rememberLiveQuality(src.playlistId, LiveQuality.parse(current.name).key, it) }
    }

    // troca de qualidade / formato -> URL a tocar
    LaunchedEffect(playCh.url, format) {
        attempts = liveAttempts(playCh.url, format)
        attemptsBase = playCh.url
        attempt = 0
        retryCount = 0
        videoHeight = 0
    }

    // troca de canal -> EPG (qualquer qualidade com tvg-id; o principal do grupo já é o que tem) e recentes
    LaunchedEffect(current.url) {
        CrashLog.step("Player ao vivo: canal ${offset + index + 1}")
        epg = LiveEpg.cached(src.playlistId, current)
        LiveRecents.add(context, src.playlistId, current.url)
        LiveSession.lastPlayedUrl = current.url
        launch { epg = LiveEpg.nowNext(context, src.playlistId, listOf(current))[current.url] ?: epg }
    }

    LaunchedEffect(playUrl, forceHls, foreground, resolvedFor, attemptsBase) {
        errorMsg = null
        playing = null
        if (!foreground) { exoPlayer.stop(); return@LaunchedEffect }
        // espera saber a qualidade (consulta rápida no banco) para não abrir o stream 2x
        if (resolvedFor != current.id || attemptsBase != playCh.url) return@LaunchedEffect
        loading = true
        bufferingSince = System.currentTimeMillis()
        audioTracks = emptyList(); textTracks = emptyList()
        com.hugo.player.vpn.VpnManager.ensureForSource(src.playlistId)
        exoPlayer.setMediaItem(HugoPlayerFactory.mediaItem(playUrl, forceHls))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun reconnect() {
        errorMsg = null
        loading = true
        bufferingSince = System.currentTimeMillis()
        exoPlayer.setMediaItem(HugoPlayerFactory.mediaItem(playUrl, forceHls))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    exoPlayer.seekToDefaultPosition(); exoPlayer.prepare(); return
                }
                // canal fora do ar: o provedor respondeu uma página em vez do vídeo -> avisa direto, sem .m3u8, sem reconectar e sem VPN
                if (com.hugo.player.player.HtmlCheckDataSource.isOfflineHtml(error)) {
                    exoPlayer.stop()
                    errorMsg = com.hugo.player.player.HtmlCheckDataSource.OFFLINE_MSG
                    loading = false
                    return
                }
                // qualquer erro: tenta a outra variante (.ts <-> .m3u8) antes de desistir
                if (attempt + 1 < attempts.size) { attempt++; return }
                // 403/451 em todas as variantes = bloqueio por país/IP: liga a VPN (automática) e tenta 1x de novo
                val geo = com.hugo.player.vpn.VpnPlayback.geoBlockStatus(error)
                val key = playCh.url
                if (geo != null && vpnTriedUrl != key && com.hugo.player.vpn.VpnPlayback.canTry()) {
                    vpnTriedUrl = key
                    errorMsg = null
                    vpnNotice = tr("Buscando melhor rota…")
                    scope.launch {
                        val ok = com.hugo.player.vpn.VpnPlayback.connectFor(src.playlistId, geo)
                        vpnNotice = null
                        if (playCh.url != key) return@launch
                        if (ok) {
                            delay(350)
                            if (playCh.url != key) return@launch
                            retryCount = 0
                            vpnPostTries = 1
                            if (attempt == 0) reconnect() else attempt = 0
                        } else { errorMsg = friendlyError(error); loading = false }
                    }
                    return
                }
                // a tentativa logo depois de ligar a VPN falhou (rede, tempo esgotado, 403/451 de novo): mais 1 chance pela VPN
                if (vpnTriedUrl == key && vpnPostTries in 1 until com.hugo.player.vpn.VpnPlayback.MAX_POST_VPN_TRIES &&
                    com.hugo.player.vpn.VpnManager.isUp &&
                    (geo != null || isRetryable(error) || isLiveFormatFailure(error.errorCode, httpStatus(error)))
                ) {
                    vpnPostTries++
                    errorMsg = null
                    loading = true
                    vpnNotice = tr("Buscando melhor rota…")
                    scope.launch {
                        val ok = com.hugo.player.vpn.VpnPlayback.prepareExtraRetry()
                        vpnNotice = null
                        if (playCh.url != key) return@launch
                        if (ok) {
                            retryCount = 0
                            if (attempt == 0) reconnect() else attempt = 0
                        } else { errorMsg = friendlyError(error); loading = false }
                    }
                    return
                }
                if ((isRetryable(error) || isLiveFormatFailure(error.errorCode, httpStatus(error))) && retryCount < MAX_LIVE_RETRIES) {
                    retryCount++
                    // recomeça pela primeira variante (TS); com uma só variante, reconecta com espera crescente
                    if (attempts.size > 1) attempt = 0 else reconnectTick++
                    return
                }
                errorMsg = friendlyError(error)
                loading = false
            }
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || (state == Player.STATE_IDLE && errorMsg == null && exoPlayer.playWhenReady)
                if (state == Player.STATE_BUFFERING) bufferingSince = System.currentTimeMillis()
                if (state == Player.STATE_READY) {
                    errorMsg = null; retryCount = 0
                    attempts.getOrNull(attempt)?.let { a -> LiveFormatMemory.remember(a.url); playing = playingFormat(a.url, a.forceHls) }
                }
                // ao vivo não "acaba": se acabar, reconecta
                if (state == Player.STATE_ENDED) reconnectTick++
            }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onTracksChanged(tracks: Tracks) {
                val (aud, txt) = collectTrackOptions(tracks)
                audioTracks = aud; textTracks = txt
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoHeight = videoSize.height
                videoAspect = if (videoSize.width > 0 && videoSize.height > 0) videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height else 0f
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener); exoPlayer.release() }
    }

    LaunchedEffect(reconnectTick) {
        if (reconnectTick == 0) return@LaunchedEffect
        delay((1_500L * retryCount.coerceAtLeast(1)).coerceAtMost(8_000L))
        if (foreground) reconnect()
    }

    // vigia: buffering eterno ou imagem congelada -> reconecta
    LaunchedEffect(exoPlayer) {
        var lastPos = -1L
        var frozenSince = 0L
        while (true) {
            delay(2_000)
            if (!foreground || errorMsg != null || !exoPlayer.playWhenReady) { frozenSince = 0L; continue }
            val t = System.currentTimeMillis()
            when (exoPlayer.playbackState) {
                Player.STATE_BUFFERING -> if (t - bufferingSince > STALL_BUFFERING_MS) { retryCount = 0; reconnect() }
                Player.STATE_READY -> {
                    val pos = exoPlayer.currentPosition
                    if (pos == lastPos) {
                        if (frozenSince == 0L) frozenSince = t
                        else if (t - frozenSince > STALL_FROZEN_MS) { frozenSince = 0L; reconnect() }
                    } else frozenSince = 0L
                    lastPos = pos
                }
                else -> frozenSince = 0L
            }
        }
    }

    // HOME / app em segundo plano: para de verdade (sem áudio fantasma, sem gastar banda)
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { foreground = false; exoPlayer.stop() }
                Lifecycle.Event.ON_START -> foreground = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) { while (true) { nowMs = System.currentTimeMillis(); delay(10_000) } }
    // com foco nos controles ou qualquer painel aberto (seletor/lista/guia/erro) o overlay
    // não some sozinho — nada de painel órfão sem barra; ao fechar, volta a contar
    LaunchedEffect(bannerTick, showBanner, controlsFocused, popover, showList, showGuide, errorMsg) {
        if (showBanner && !controlsFocused && popover == null && !showList && !showGuide && errorMsg == null) {
            delay(BANNER_MS); showBanner = false
        }
    }
    // devolve o foco do D-pad ao botão que abriu o painel (depois do efeito de foco-raiz)
    LaunchedEffect(buttonRefocus) {
        val target = buttonRefocus ?: return@LaunchedEffect
        delay(80)
        runCatching { target.requestFocus() }
        if (buttonRefocus === target) buttonRefocus = null
    }
    // seletor aberto pelo D-pad (foco na fileira) ou por tecla: foco entra no item atual/1º item
    LaunchedEffect(popover, popoverFocusTick) {
        if (popover == null) return@LaunchedEffect
        val forced = popoverFocusTick != handledPopoverFocusTick
        if (!controlsFocused && !forced) return@LaunchedEffect
        handledPopoverFocusTick = popoverFocusTick
        delay(70)
        runCatching { popoverFocus.requestFocus() }
    }
    LaunchedEffect(focusControlsTick) {
        if (focusControlsTick == 0) return@LaunchedEffect
        delay(70)
        runCatching { controlsFocus.requestFocus() }
    }
    LaunchedEffect(showList, showGuide, showBanner) {
        if (showList || showGuide || !showBanner) controlsFocused = false
        if (!showBanner && errorMsg == null && !showList && popover == null && !showGuide) runCatching { rootFocus.requestFocus() }
    }
    // guia/EPG do canal atual (reaproveita LiveEpg.guide; sem guia, cai para agora/próximo)
    LaunchedEffect(showGuide, current.url) {
        if (!showGuide) return@LaunchedEffect
        guideLoading = true
        val list = runCatching { LiveEpg.guide(context, src.playlistId, current, limit = 16) }.getOrDefault(emptyList())
        guidePrograms = epgDisplayList(list, listOfNotNull(epg?.now, epg?.next), System.currentTimeMillis())
        guideLoading = false
    }
    // canais da categoria aberta no painel (quando não é a lista que está tocando)
    LaunchedEffect(showList, browsingFilter, activeFilter, activeQuery, usingFixedList) {
        if (!showList) return@LaunchedEffect
        if (livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)) {
            panelLoading = false
            return@LaunchedEffect
        }
        panelLoading = true
        // NÃO esvazia a lista enquanto carrega: tirar o item focado da composição fazia o
        // foco do D-pad se perder na TV (painel aberto, setas mortas, só o Voltar saía).
        // A lista anterior fica visível (apagada) até a nova chegar; escolher nela é barrado.
        val filter = browsingFilter
        val list = runCatching {
            repo.liveWindow(src.playlistId, LiveFilters.group(filter), null, 0, windowSize)
        }.getOrDefault(emptyList())
        // só vale se o painel continua na mesma categoria
        if (showList && browsingFilter == filter &&
            !livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)) {
            panelChannels = list
            panelLoading = false
            runCatching { listState.scrollToItem(0) }
        }
    }
    // ↓ na faixa de categorias: foco vai para os canais dela. Se a categoria ainda está
    // carregando, o pedido fica pendente e completa quando os canais chegam (antes o
    // requestFocus caía no vazio e o D-pad morria com o painel aberto).
    LaunchedEffect(pendingChannelFocus, panelLoading, panelChannels, browsingFilter) {
        if (!pendingChannelFocus || !showList) return@LaunchedEffect
        val playing = livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)
        if (panelLoading && !playing) return@LaunchedEffect
        if (!playing && panelChannels.isEmpty()) { pendingChannelFocus = false; return@LaunchedEffect }
        delay(60)
        val target = if (playing) index else 0
        runCatching { listState.scrollToItem((target - 1).coerceAtLeast(0)) }
        delay(50)
        runCatching { listFocus.requestFocus() }
        pendingChannelFocus = false
    }
    // Resgate: painel aberto sem foco nenhum dentro dele (item focado saiu da composição
    // ou o pedido de foco chegou antes do item existir — TV lenta) = setas mortas.
    // Traz o foco de volta para a faixa ou para os canais, com novas tentativas.
    LaunchedEffect(showList, listFocused) {
        // só na TV: no celular o toque resolve e o resgate brigaria com a rolagem do dedo
        if (!showList || listFocused || !DeviceIdentity.isTv(context)) return@LaunchedEffect
        repeat(12) {
            delay(300)
            if (!showList || listFocused) return@LaunchedEffect
            val playing = livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)
            if (listZoneCategories && panelCategories.isNotEmpty()) {
                val chip = panelCategories.indexOfFirst { it.name == browsingFilter }
                if (chip >= 0) runCatching { catState.scrollToItem(chip + 1) }
                delay(50)
                runCatching { catFocus.requestFocus() }
            } else {
                val target = if (playing) index else 0
                runCatching { listState.scrollToItem((target - 1).coerceAtLeast(0)) }
                delay(50)
                if (runCatching { listFocus.requestFocus() }.isFailure && panelCategories.isNotEmpty()) {
                    runCatching { catFocus.requestFocus() }
                }
            }
        }
    }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_800)
        digits.toIntOrNull()?.let { jumpToNumber(it) }
        digits = ""
    }
    LaunchedEffect(showList, showGuide, errorMsg) {
        delay(60)
        runCatching {
            when {
                showList -> {
                    // rola para o item que vai receber o foco: canal tocando na lista dele,
                    // ou o 1º canal da categoria aberta (rolar pelo índice do canal tocando
                    // numa lista de outra categoria tirava o alvo da tela e o foco se perdia)
                    val playing = livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)
                    listState.scrollToItem(if (playing) (index - 2).coerceAtLeast(0) else 0)
                    delay(80); listFocus.requestFocus()
                }
                showGuide -> guideFocus.requestFocus()
                errorMsg == null && popover == null && buttonRefocus == null -> rootFocus.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            // áudio/legenda foi aberto de dentro do Menu: Voltar volta ao Menu, não sai do player
            popover == LpPopover.AUDIO || popover == LpPopover.SUBTITLES -> {
                popover = LpPopover.MENU; bannerNow()
                if (popoverFocused) popoverFocusTick++
            }
            popover != null -> closePopover(if (popover == LpPopover.QUALITY) qualityFocus else menuFocus)
            showList -> closeList()
            showGuide -> closeGuide()
            controlsFocused -> { controlsFocused = false; runCatching { rootFocus.requestFocus() }; bannerNow() }
            digits.isNotEmpty() -> digits = ""
            else -> onBack()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = ev.key.nativeKeyCode
                if (code == AndroidKeyEvent.KEYCODE_BACK) {
                    when {
                        popover == LpPopover.AUDIO || popover == LpPopover.SUBTITLES -> {
                            popover = LpPopover.MENU; bannerNow()
                            if (popoverFocused) popoverFocusTick++
                            return@onPreviewKeyEvent true
                        }
                        popover != null -> { closePopover(if (popover == LpPopover.QUALITY) qualityFocus else menuFocus); return@onPreviewKeyEvent true }
                        showList -> { closeList(); return@onPreviewKeyEvent true }
                        showGuide -> { closeGuide(); return@onPreviewKeyEvent true }
                        else -> return@onPreviewKeyEvent false
                    }
                }
                // números funcionam até com a lista aberta
                if (code in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9) {
                    if (digits.length < 5) digits += (code - AndroidKeyEvent.KEYCODE_0).toString()
                    return@onPreviewKeyEvent true
                }
                when (code) {
                    AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_PAGE_UP -> { zap(+1); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_CHANNEL_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN -> { zap(-1); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_LAST_CHANNEL -> { previous?.let { (i, c) -> if (channels.getOrNull(i)?.url == c.url) zapTo(i) }; return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (exoPlayer.isPlaying) exoPlayer.pause() else reconnect(); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_INFO -> { bannerNow(focusControls = true); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_GUIDE -> { openGuide(); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_MENU -> {
                        if (!showList && !showGuide && errorMsg == null) { bannerNow(); togglePopover(LpPopover.MENU, focusInside = true) }
                        return@onPreviewKeyEvent true
                    }
                }
                if (showList || popover != null || showGuide || errorMsg != null) return@onPreviewKeyEvent false
                // foco na fileira de controles: setas/OK navegam nela (zap continua no CH±/números)
                if (controlsFocused) return@onPreviewKeyEvent false
                when (code) {
                    // ▲▼: com a barra escondida, o 1º toque só mostra a barra; com ela na tela, troca o canal
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { if (liveArrowZaps(showBanner)) zap(-1) else bannerNow(); true }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { if (liveArrowZaps(showBanner)) zap(+1) else bannerNow(); true }
                    // OK/Enter: mostra o overlay já com foco na fileira de controles (← canais, → opções continuam diretos)
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ->
                        { bannerNow(focusControls = true); true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { openList(); true }
                    // →/MENU: Menu em card grudado na barra (fonte/desligar/recarregar + áudio/legenda se houver faixa)
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { bannerNow(); togglePopover(LpPopover.MENU, focusInside = true); true }
                    else -> false
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // toque fora (no vídeo): fecha lista/guia/seletor aberto SEM pausar o vídeo,
                // senão mostra/esconde a barra (some em 3s). Barra, card, lista e guia consomem
                // o próprio toque (consumeTaps/botões), então não chegam aqui.
                if (showList || popover != null || showGuide) {
                    val hadFocus = popoverFocused || listFocused || guideFocused
                    showList = false; popover = null; showGuide = false
                    popoverFocused = false; listFocused = false; guideFocused = false
                    bannerNow()
                    if (hadFocus) buttonRefocus = rootFocus
                } else if (showBanner) showBanner = false else bannerNow()
            }
    ) {
        // tamanho do vídeo calculado aqui (o PlayerView só estica no espaço dado): em TV 16:9 com vídeo 16:9
        // Ajustar/Esticar/Zoom do PlayerView ficavam iguais; agora cada modo tem efeito visível
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val rect = liveVideoRect(screenMode, maxWidth.value, maxHeight.value, videoAspect)
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    isFocusable = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    applySubtitleStyle(this)
                }
            },
            update = { it.player = exoPlayer; it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL },
            modifier = Modifier.requiredSize(rect.first.dp, rect.second.dp),
        )
        }

        if ((loading || vpnNotice != null) && errorMsg == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = LpPink)
                (vpnNotice ?: "Buscando melhor rota…".takeIf { vpnStatus == com.hugo.player.vpn.VpnManager.Status.CONNECTING })?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = Color.White, fontSize = 13.sp, modifier = Modifier.background(Color(0xE60B0B22), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
                }
                if (retryCount > 0 && vpnNotice == null) {
                    Spacer(Modifier.height(10.dp))
                    Text("Reconectando… ($retryCount)", color = Color.White, fontSize = 13.sp, modifier = Modifier.background(Color(0xE60B0B22), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }

        errorMsg?.let { msg ->
            LiveError(msg, onRetry = { retryCount = 0; attempts = liveAttempts(playCh.url, format); if (attempt == 0) reconnect() else attempt = 0; bannerNow() }, onNext = { zap(+1) }, modifier = Modifier.align(Alignment.Center))
        }

        if (showBanner && !showGuide) {
            InfoBanner(
                number = offset + index + 1,
                c = playCh,
                epg = epg,
                videoHeight = videoHeight,
                playing = playing,
                listTitle = activeTitle,
                modifier = Modifier.align(Alignment.BottomCenter),
                endPadding = if (showList) (panelWidthDp + 16).dp else 0.dp,
                // celular em paisagem (~360–430dp de altura): overlay compacto, sem cortar embaixo
                compact = LocalConfiguration.current.screenHeightDp < 480,
                title = if (hasQualities) LiveQuality.displayName(current.name) else current.name,
                isPlaying = isPlaying,
                qualityLabel = when {
                    hasQualities -> qualityLabels.getOrNull(variantIdx) ?: "Auto"
                    videoHeight > 0 -> "${videoHeight}p"
                    else -> "Auto"
                },
                screenLabel = screenMode.label,
                showControls = !showList,
                controlsFocus = controlsFocus,
                qualityFocus = qualityFocus,
                menuFocus = menuFocus,
                channelsFocus = channelsFocus,
                guideButtonFocus = guideButtonFocus,
                qualityNotice = qualityNotice,
                popoverFocus = popoverFocus,
                popover = popover,
                onPopoverFocusChanged = { popoverFocused = it },
                qualityOptions = if (hasQualities) qualityLabels else listOf(
                    when { videoHeight > 0 -> "${videoHeight}p"; else -> "Auto" }
                ),
                qualitySelected = if (hasQualities) variantIdx else 0,
                format = format,
                playingInfo = "Tocando: " + (playing ?: "conectando…") + (if (videoHeight > 0) " · ${videoHeight}p" else ""),
                sleepLabel = if (sleepEndAt != null) "${sleep.label} (faltam ${sleepRemainingLabel(sleepEndAt!! - nowMs)})" else sleep.label,
                audioTracks = audioTracks,
                textTracks = textTracks,
                onControlsFocusChanged = { controlsFocused = it },
                onTogglePlay = { if (exoPlayer.isPlaying) exoPlayer.pause() else reconnect(); bannerNow() },
                onChannels = { openList() },
                onQualityToggle = { togglePopover(LpPopover.QUALITY) },
                onQualityPick = { i -> if (hasQualities) chooseQuality(i); closePopover(qualityFocus) },
                onCycleScreen = {
                    val next = LiveScreenMode.entries[(LiveScreenMode.entries.indexOf(screenMode) + 1) % LiveScreenMode.entries.size]
                    screenMode = next; AppSettings.liveScreenMode = next.key; bannerNow()
                },
                onMenuToggle = { togglePopover(LpPopover.MENU) },
                onFormatPick = { f -> format = f; closePopover(menuFocus) },
                onCycleSleep = {
                    val next = SleepOption.cycle(sleep, allowEndOfEpisode = false)
                    sleep = next
                    sleepEndAt = if (next.minutes > 0) System.currentTimeMillis() + next.minutes * 60_000L else null
                    nowMs = System.currentTimeMillis(); bannerNow()
                },
                onReload = { retryCount = 0; if (attempt == 0) reconnect() else attempt = 0; closePopover(menuFocus) },
                onOpenAudio = { popover = LpPopover.AUDIO; bannerNow(); if (popoverFocused) popoverFocusTick++ },
                onOpenSubtitles = { popover = LpPopover.SUBTITLES; bannerNow(); if (popoverFocused) popoverFocusTick++ },
                onAudioPick = { opt -> applyAudioTrack(exoPlayer, opt.groupIndex, opt.trackIndex); closePopover(menuFocus) },
                onTextPick = { opt ->
                    if (opt == null) applyTextTrack(exoPlayer, null, null) else applyTextTrack(exoPlayer, opt.groupIndex, opt.trackIndex)
                    closePopover(menuFocus)
                },
                onGuide = { openGuide() },
                onNextChannel = { zap(+1); bannerNow() },
                onZap = { delta -> controlsFocused = false; runCatching { rootFocus.requestFocus() }; zap(delta) },
            )
        }

        // topo do overlay: logo pequena à esquerda; AO VIVO + relógio (+ selos) à direita
        if ((showBanner || showList || showGuide) && errorMsg == null) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent)))
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LpLogo()
                Spacer(Modifier.weight(1f))
                sleepEndAt?.let { TopBadge("Desliga em ${sleepRemainingLabel(it - nowMs)}", Color(0xFFFACC15)); Spacer(Modifier.width(6.dp)) }
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xCC1A0505)).border(1.dp, Color(0x66EF4444), RoundedCornerShape(999.dp))
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                    Spacer(Modifier.width(7.dp))
                    Text("AO VIVO", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
                Spacer(Modifier.width(14.dp))
                Text(formatHm(nowMs), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Light)
            }
        }

        if (digits.isNotEmpty()) {
            Text(
                digits, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopCenter).padding(28.dp).background(Color(0xE60B0B22), RoundedCornerShape(12.dp))
                    .border(2.dp, LpPink, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 6.dp),
            )
        }

        if (showList) {
            // painel de canais à direita, vidro de sempre: faixa de categorias em cima
            // (chips separados como na lista) e canais em largura total abaixo, com o
            // programa de agora quando o EPG vem. Celular e TV com a mesma cara;
            // trocar de categoria aqui dentro não sai do player nem muda o layout.
            val playingList = livePanelIsPlayingList(browsingFilter, activeFilter, activeQuery, usingFixedList)
            val panelList = if (playingList) channels else panelChannels
            val panelGroup = LiveFilters.group(browsingFilter)
            // celular deitado é baixo: painel mais alto e mais perto do topo para respirar
            val compactPanel = LocalConfiguration.current.screenHeightDp < 480
            // chip que recebe o foco ao subir dos canais (categoria fora da faixa cai no Todos)
            val catFocusFilter =
                if (browsingFilter == LiveFilters.ALL || panelCategories.any { it.name == browsingFilter }) browsingFilter
                else LiveFilters.ALL
            Column(
                Modifier.align(Alignment.TopEnd)
                    .fillMaxHeight(if (compactPanel) 0.86f else 0.72f)
                    .padding(top = if (compactPanel) 44.dp else 64.dp, end = 16.dp).width(panelWidthDp.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .consumeTaps()
                    .onFocusChanged { listFocused = it.hasFocus }
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) false
                        else when (ev.key.nativeKeyCode) {
                            // Voltar fecha o painel SEM escolher canal (não depende do BackHandler)
                            AndroidKeyEvent.KEYCODE_BACK -> { closeList(); true }
                            // ↓ na faixa de categorias desce pros canais dela
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN ->
                                if (listZoneCategories) { pendingChannelFocus = true; true } else false
                            // ↑ no primeiro canal sobe pra faixa de categorias (←/→ troca de categoria);
                            // rola a faixa até o chip antes, senão ele pode nem estar composto
                            AndroidKeyEvent.KEYCODE_DPAD_UP ->
                                if (!listZoneCategories && focusedPanelChannel == 0 && panelCategories.isNotEmpty()) {
                                    scope.launch {
                                        val chip = panelCategories.indexOfFirst { it.name == browsingFilter }
                                        if (chip >= 0) runCatching { catState.scrollToItem(chip + 1) }
                                        delay(50)
                                        runCatching { catFocus.requestFocus() }
                                    }
                                    true
                                } else false
                            // → nos canais fecha o painel (como sempre); na faixa, navega entre os chips
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT ->
                                if (!listZoneCategories) { closeList(); true } else false
                            else -> false
                        }
                    }
                    .padding(12.dp)
            ) {
                if (panelCategories.isNotEmpty()) {
                    // faixa de categorias: focar/tocar num chip abre os canais dela abaixo
                    // (sem trocar o que toca); o chip focado rola junto no D-pad
                    LazyRow(
                        state = catState,
                        modifier = Modifier.fillMaxWidth()
                            .onFocusChanged { if (it.hasFocus) listZoneCategories = true },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item(key = LiveFilters.ALL) {
                            LpCategoryChip(
                                name = "Todos",
                                count = panelCategories.sumOf { it.count },
                                selected = browsingFilter == LiveFilters.ALL,
                                modifier = if (catFocusFilter == LiveFilters.ALL) Modifier.focusRequester(catFocus) else Modifier,
                                onFocused = { focusCategory(LiveFilters.ALL) },
                                onClick = { browseJob?.cancel(); browseCategory(LiveFilters.ALL) },
                            )
                        }
                        itemsIndexed(panelCategories, key = { i, c -> "g:$i:" + c.name }) { _, cat ->
                            LpCategoryChip(
                                name = cat.name,
                                count = cat.count,
                                selected = browsingFilter == cat.name,
                                modifier = if (catFocusFilter == cat.name) Modifier.focusRequester(catFocus) else Modifier,
                                onFocused = { focusCategory(cat.name) },
                                onClick = { browseJob?.cancel(); browseCategory(cat.name) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .graphicsLayer { alpha = if (panelLoading && !playingList) 0.55f else 1f }
                        .onFocusChanged { if (it.hasFocus) listZoneCategories = false }
                ) {
                        when {
                            panelLoading && !playingList && panelList.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = LpPink, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                            panelList.isEmpty() -> Text(
                                "Nenhum canal nesta categoria.",
                                color = HugoColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(12.dp),
                            )
                            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize().lazyFocusRestore(listState, listFocus) { if (playingList) index else 0 }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(panelList, key = { _, c -> c.id }) { i, c ->
                                    val isCurrent = playingList && i == index
                                    val fav = remember(c.url) { WatchHistory.isFavorite(context, WatchHistory.contentKey(src.playlistId, c.url)) }
                                    val nowProg = (listEpg[c.url] ?: LiveEpg.cached(src.playlistId, c))?.now
                                        ?.takeIf { it.stop > it.start && !isEpgPlaceholder(it.title) }
                                    LpGlassFocus(
                                        onClick = { pickPanelChannel(i) },
                                        selected = isCurrent,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = (if (isCurrent || (!playingList && i == 0)) Modifier.focusRequester(listFocus) else Modifier).fillMaxWidth().height(62.dp)
                                            .onFocusChanged { if (it.isFocused) focusedPanelChannel = i },
                                    ) { focused ->
                                        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            ChannelLogo(c.logo, c.name, size = 42.dp)
                                            Spacer(Modifier.width(11.dp))
                                            Column(Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text("${(if (playingList) offset else 0) + i + 1}", color = if (isCurrent || focused) Color.White else HugoColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Light, maxLines = 1)
                                                    Spacer(Modifier.width(7.dp))
                                                    Text(liveRowName(c, panelGroup), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                    if (isCurrent) {
                                                        Spacer(Modifier.width(7.dp))
                                                        Text(
                                                            "● AO VIVO", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
                                                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0x40FFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp),
                                                        )
                                                    }
                                                }
                                                if (nowProg != null) {
                                                    Text(
                                                        "${nowProg.title}  ·  ${formatHm(nowProg.start)} – ${formatHm(nowProg.stop)}",
                                                        color = if (isCurrent || focused) Color(0xFFF5D0FE) else HugoColors.TextMuted,
                                                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Spacer(Modifier.height(4.dp))
                                                    LpGradientProgress(nowProg.progress(), Modifier.fillMaxWidth())
                                                }
                                            }
                                            if (fav) {
                                                Spacer(Modifier.width(6.dp))
                                                Icon(Icons.Default.Star, null, tint = Color(0xFFFACC15), modifier = Modifier.size(15.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                }
            }
            // abre com a categoria atual visível na faixa (chip 0 = Todos)
            LaunchedEffect(showList) {
                val i = panelCategories.indexOfFirst { it.name == browsingFilter }
                if (i >= 0) runCatching { catState.scrollToItem(i + 1) }
            }
            LaunchedEffect(listState, panelList) {
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }.collect { idx ->
                    delay(400)
                    LiveEpg.nowNext(context, src.playlistId, idx.mapNotNull { panelList.getOrNull(it) }).forEach { (k, v) -> listEpg[k] = v }
                }
            }
        }
        if (showGuide) {
            // guia/EPG do canal atual: programas de agora em diante, focáveis p/ rolar no D-pad
            Column(
                Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = 64.dp, bottom = 14.dp, end = 16.dp).width(360.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .consumeTaps()
                    .onFocusChanged { guideFocused = it.hasFocus }
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) { closeGuide(); true } else false
                    }
                    .padding(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(LpGradient),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.CalendarToday, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Guia", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            if (hasQualities) LiveQuality.displayName(current.name) else current.name,
                            color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LpGlassFocus(
                        onClick = { closeGuide() },
                        shape = RoundedCornerShape(11.dp),
                        modifier = (if (guidePrograms.isEmpty()) Modifier.focusRequester(guideFocus) else Modifier).size(38.dp),
                    ) {
                        Icon(Icons.Default.Close, "Fechar guia", tint = Color.White, modifier = Modifier.align(Alignment.Center).size(20.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    guideLoading -> Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = LpPink, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Carregando programação…", color = HugoColors.TextMuted, fontSize = 13.sp)
                    }
                    guidePrograms.isEmpty() -> Text(
                        "Sem programação (EPG) para este canal.",
                        color = HugoColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(12.dp),
                    )
                    else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(guidePrograms, key = { _, prog -> prog.start }) { i, prog ->
                            GuideRow(
                                prog = prog,
                                live = prog.isLive(nowMs),
                                modifier = (if (i == 0) Modifier.focusRequester(guideFocus) else Modifier).fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Card grudado na barra única, ancorado no botão que abriu (nunca painel lateral/flutuante). */
private enum class LpPopover { QUALITY, MENU, AUDIO, SUBTITLES }

/**
 * Qual variante tocar ao abrir o canal: a lembrada por canal (sem perguntar de novo);
 * se ela não existe mais neste canal, cai para a mais próxima (empate = a de baixo,
 * menos banda) e devolve o aviso para mostrar na barra. Sem lembrada, vale a
 * qualidade preferida das Configurações (fallback silencioso, é preferência global).
 */
private fun pickLiveVariant(names: List<String>, remembered: String?, preferred: String): Pair<Int, String?> {
    if (names.isEmpty()) return 0 to null
    val labels = LiveQuality.labels(names)
    remembered?.let { r ->
        labels.indexOf(r).takeIf { it >= 0 }?.let { return it to null }
        val want = LiveQuality.parse(r).rank
        if (want > 0) {
            val infos = names.map { LiveQuality.parse(it) }
            val best = infos.indices.minWith(
                compareBy<Int> {
                    val rk = infos[it].rank
                    if (rk == 0) 99 else kotlin.math.abs(rk - want) * 2 + if (rk > want) 1 else 0
                }.thenBy { it }
            )
            val notice = if (infos[best].rank != want)
                "Qualidade ${LiveQuality.RANK_LABEL[want]} indisponível neste canal · tocando ${labels[best]}"
            else null
            return best to notice
        }
    }
    return LiveQuality.pick(names, null, preferred) to null
}

/** Linha do Menu (grade 2 colunas dentro do card). */
private data class LpMenuItem(
    val icon: ImageVector, val label: String, val value: String?,
    val chevron: Boolean, val onClick: () -> Unit,
)

/** Consome o toque sem virar focável: tocar na barra/card/lista/guia não vaza para o vídeo. */
private fun Modifier.consumeTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }

// ---------- sistema visual local (mockup player ao vivo): vidro escuro, violeta→rosa/ciano ----------
private val LpViolet = Color(0xFF7C3AED)
private val LpPink = Color(0xFFEC4899)
private val LpCyan = Color(0xFF22D3EE)
private val LpGradient = Brush.horizontalGradient(listOf(LpViolet, Color(0xFF9333EA), LpPink))

@Composable
private fun LpLogo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(LpGradient).border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("H", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic)
        }
        Spacer(Modifier.width(9.dp))
        Column {
            Text("HUGO", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, lineHeight = 17.sp)
            Text("PLAYER", color = Color(0xFFA78BFA), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp, lineHeight = 10.sp)
        }
    }
}

/** Superfície de vidro focável: foco/selecionado = gradiente violeta→rosa + borda clara. */
/** Chip da faixa de categorias do painel de canais (mesmo vidro do player). */
@Composable
private fun LpCategoryChip(
    name: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    LpGlassFocus(
        onClick = onClick,
        selected = selected,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.height(38.dp)
            .onFocusChanged { if (it.isFocused) onFocused() },
    ) { focused ->
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                cleanCategoryName(name),
                color = if (selected || focused) Color.White else Color(0xFFD6DCEC),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(7.dp))
            Text(
                "$count",
                color = if (selected || focused) Color.White.copy(alpha = 0.9f) else HugoColors.TextDim,
                fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
        }
    }
}

@Composable
private fun LpGlassFocus(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(13.dp),
    selected: Boolean = false,
    primary: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.02f else 1f, label = "lpFocus")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(
                when {
                    focused || selected || primary -> Modifier.background(LpGradient)
                    else -> Modifier.background(Color(0x1AFFFFFF))
                }
            )
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x2EFFFFFF), shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
    ) { content(focused) }
}

@Composable
private fun LpGradientProgress(fraction: Float, modifier: Modifier = Modifier, thumb: Boolean = false) {
    BoxWithConstraints(modifier.height(if (thumb) 15.dp else 4.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x40FFFFFF)))
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Brush.horizontalGradient(listOf(LpViolet, LpPink))))
        if (thumb) {
            Box(Modifier.offset(x = (maxWidth - 14.dp) * f).size(14.dp).clip(CircleShape).background(Color.White).border(2.dp, LpPink, CircleShape))
        }
    }
}

@Composable
private fun LpSectionTitle(text: String) {
    Text(text, color = Color(0xFFA78BFA), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
}

/** Chip de escolha lado a lado no seletor pequeno (qualidade/fonte/áudio/legenda). */
@Composable
private fun LpChip(label: String, selected: Boolean, compact: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    LpGlassFocus(
        onClick = onClick, selected = selected, shape = RoundedCornerShape(999.dp),
        modifier = modifier.height(if (compact) 34.dp else 38.dp),
    ) { focused ->
        Row(
            Modifier.fillMaxSize().padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (selected) {
                Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label, color = Color.White, fontSize = 13.sp,
                fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Linha do Menu pequeno: ícone + nome + valor atual (clicar age na hora ou abre o seletor da faixa). */
@Composable
private fun LpMenuRow(
    icon: ImageVector, label: String, value: String?, compact: Boolean,
    modifier: Modifier = Modifier, chevron: Boolean = false, onClick: () -> Unit,
) {
    LpGlassFocus(
        onClick = onClick, shape = RoundedCornerShape(11.dp),
        modifier = modifier.fillMaxWidth().height(if (compact) 40.dp else 44.dp),
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (focused) Color.White else LpCyan, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            value?.let {
                Text(it, color = if (focused) Color.White else Color(0xFFC4B5FD), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
            }
            if (chevron) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.ChevronRight, null, tint = HugoColors.TextMuted, modifier = Modifier.size(17.dp))
            }
        }
    }
}

/** Linha do guia: só informação (não finge botão), focável p/ rolar a lista no D-pad. */
@Composable
private fun GuideRow(prog: EpgProgram, live: Boolean, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .then(if (live) Modifier.background(LpGradient) else Modifier.background(Color(0x1AFFFFFF)))
            .border(if (focused) 1.5.dp else 1.dp, if (focused) Color(0xE6FFFFFF) else Color(0x2EFFFFFF), shape)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${formatHm(prog.start)} – ${formatHm(prog.stop)}",
                color = if (live) Color.White else LpCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
            if (live) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "● AGORA", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0x40FFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Text(prog.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (live) {
            Spacer(Modifier.height(5.dp))
            LpGradientProgress(prog.progress(), Modifier.fillMaxWidth())
        }
    }
}

/**
 * Botão rotulado da fileira inferior (ícone + rótulo + valor opcional), focável e clicável.
 * A largura vem de fora (fixa): sem isso o conteúdo em fillMaxSize esticava o 1º botão
 * pela largura toda e empurrava os demais para fora da tela (só aparecia "Pausar").
 */
@Composable
private fun LpControl(
    icon: ImageVector,
    label: String,
    value: String? = null,
    primary: Boolean = false,
    selected: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    LpGlassFocus(
        onClick = onClick, primary = primary, selected = selected, shape = RoundedCornerShape(14.dp),
        modifier = modifier.height(if (compact) 52.dp else 60.dp),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(if (compact) 20.dp else 22.dp))
            Spacer(Modifier.height(2.dp))
            // "Qualidade · FHD" / "Tela · Ajustar": o valor atual vai no próprio botão
            Text(
                if (value != null) "$label · $value" else label,
                color = Color.White, fontSize = if (compact) 11.sp else 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Barra única inferior do player ao vivo (template A): uma superfície só com canal
 * (logo/número/nome/badges) + EPG dentro dela (AGORA horário, programa, progresso,
 * a seguir — sem EPG a área some e a barra encolhe) + fileira de controles na mesma
 * barra (Pausar/Canais/Qualidade·atual/Tela·modo/Guia/Próx. canal/Menu).
 * Qualidade expande DENTRO da própria barra (pílulas na mesma superfície, sem card
 * por cima do vídeo); Menu/Áudio/Legendas abrem em card grudado na barra, encostado
 * na borda de cima dela e alinhado ao botão Menu — nada flutua solto.
 * Toque clica direto; no D-pad, OK foca a fileira, ←→ navega, ▲ entra no card aberto
 * e fechar devolve o foco ao botão. Celular paisagem usa a versão compacta.
 */
@Composable
private fun InfoBanner(
    number: Int, c: ChannelEntity, epg: EpgNowNext?, videoHeight: Int, playing: String?, listTitle: String, modifier: Modifier,
    endPadding: androidx.compose.ui.unit.Dp,
    compact: Boolean,
    title: String, isPlaying: Boolean, qualityLabel: String, screenLabel: String,
    showControls: Boolean, controlsFocus: FocusRequester, qualityFocus: FocusRequester,
    menuFocus: FocusRequester, channelsFocus: FocusRequester, guideButtonFocus: FocusRequester,
    popoverFocus: FocusRequester, popover: LpPopover?,
    onPopoverFocusChanged: (Boolean) -> Unit,
    qualityOptions: List<String>, qualitySelected: Int, format: LiveFormat, playingInfo: String,
    sleepLabel: String, audioTracks: List<TrackOption>, textTracks: List<TrackOption>,
    qualityNotice: String?,
    onControlsFocusChanged: (Boolean) -> Unit,
    onTogglePlay: () -> Unit, onChannels: () -> Unit,
    onQualityToggle: () -> Unit, onQualityPick: (Int) -> Unit, onCycleScreen: () -> Unit,
    onMenuToggle: () -> Unit, onFormatPick: (LiveFormat) -> Unit, onCycleSleep: () -> Unit,
    onReload: () -> Unit, onOpenAudio: () -> Unit, onOpenSubtitles: () -> Unit,
    onAudioPick: (TrackOption) -> Unit, onTextPick: (TrackOption?) -> Unit,
    onGuide: () -> Unit, onNextChannel: () -> Unit, onZap: (Int) -> Unit,
) {
    val outerPad = if (compact) 12.dp else 24.dp
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(start = outerPad, end = outerPad + endPadding, bottom = if (compact) 8.dp else 14.dp)
    ) {
        val barW = maxWidth
        val padH = if (compact) 14.dp else 22.dp
        val gap = 8.dp
        // largura dividida entre os 7 controles (teto p/ TV); em tela estreita a fileira
        // rola na horizontal em vez de cortar botão — toque arrasta, D-pad rola ao focar.
        val btn = (((barW - padH * 2).coerceAtLeast(0.dp) - gap * 6) / 7).coerceIn(88.dp, 150.dp)
        // centro do botão Menu (7º) p/ ancorar o card grudado
        val menuCenter = padH + btn * 6 + gap * 6 + btn / 2

        Column(Modifier.fillMaxWidth()) {
            if (showControls) popover?.takeIf { it != LpPopover.QUALITY }?.let { pop ->
                val cardW = when (pop) {
                    LpPopover.QUALITY -> barW // não usado: qualidade fica dentro da barra
                    LpPopover.MENU -> minOf(if (compact) 520.dp else 470.dp, barW)
                    LpPopover.AUDIO, LpPopover.SUBTITLES -> minOf(540.dp, barW)
                }
                val center = menuCenter
                val anchorX = (center - cardW / 2).coerceIn(0.dp, (barW - cardW).coerceAtLeast(0.dp))
                val cardShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                // card encostado na barra (offset de 1dp funde as bordas), acima dela no z
                Box(Modifier.fillMaxWidth().zIndex(1f).offset(y = 1.dp)) {
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .offset(x = anchorX)
                            .width(cardW)
                            .clip(cardShape)
                            .background(Color(0xF20B0B22))
                            .border(1.dp, Color(0x40FFFFFF), cardShape)
                            .consumeTaps()
                            .onFocusChanged { onPopoverFocusChanged(it.hasFocus) }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when (pop) {
                            LpPopover.QUALITY -> Unit // qualidade expande dentro da barra
                            LpPopover.AUDIO -> {
                                LpSectionTitle("ÁUDIO")
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    audioTracks.forEachIndexed { i, opt ->
                                        val focusHere = opt.selected || (i == 0 && audioTracks.none { it.selected })
                                        LpChip(
                                            opt.label, selected = opt.selected, compact = compact,
                                            modifier = Modifier.widthIn(max = 230.dp)
                                                .then(if (focusHere) Modifier.focusRequester(popoverFocus) else Modifier),
                                        ) { onAudioPick(opt) }
                                    }
                                }
                            }
                            LpPopover.SUBTITLES -> {
                                LpSectionTitle("LEGENDAS")
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val noneSelected = textTracks.none { it.selected }
                                    LpChip(
                                        "Desligada", selected = noneSelected, compact = compact,
                                        modifier = if (noneSelected) Modifier.focusRequester(popoverFocus) else Modifier,
                                    ) { onTextPick(null) }
                                    textTracks.forEach { opt ->
                                        LpChip(
                                            opt.label, selected = opt.selected, compact = compact,
                                            modifier = Modifier.widthIn(max = 230.dp)
                                                .then(if (opt.selected) Modifier.focusRequester(popoverFocus) else Modifier),
                                        ) { onTextPick(opt) }
                                    }
                                }
                            }
                            LpPopover.MENU -> {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    LpSectionTitle("FONTE")
                                    Spacer(Modifier.weight(1f))
                                    Text(playingInfo, color = HugoColors.TextDim, fontSize = 11.sp, maxLines = 1)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LiveFormat.entries.forEach { f ->
                                        LpChip(
                                            when (f) {
                                                LiveFormat.AUTO -> "Auto"
                                                LiveFormat.TS -> "TS"
                                                LiveFormat.HLS -> "HLS"
                                            },
                                            selected = f == format, compact = compact,
                                            modifier = Modifier.weight(1f)
                                                .then(if (f == format) Modifier.focusRequester(popoverFocus) else Modifier),
                                        ) { onFormatPick(f) }
                                    }
                                }
                                // áudio/legenda só com faixa embutida de verdade no stream;
                                // grade de 2 colunas p/ o card caber no celular em paisagem
                                val menuItems = buildList {
                                    if (audioTracks.size > 1) add(
                                        LpMenuItem(
                                            Icons.Default.VolumeUp, "Áudio",
                                            audioTracks.firstOrNull { it.selected }?.label ?: "Padrão",
                                            chevron = true, onClick = onOpenAudio,
                                        )
                                    )
                                    if (textTracks.isNotEmpty()) add(
                                        LpMenuItem(
                                            Icons.Default.Subtitles, "Legendas",
                                            textTracks.firstOrNull { it.selected }?.label ?: "Desligada",
                                            chevron = true, onClick = onOpenSubtitles,
                                        )
                                    )
                                    add(LpMenuItem(Icons.Default.Bedtime, "Desligar em", sleepLabel, chevron = false, onClick = onCycleSleep))
                                    add(LpMenuItem(Icons.Default.Refresh, "Recarregar canal", null, chevron = false, onClick = onReload))
                                }
                                menuItems.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        pair.forEach { item ->
                                            LpMenuRow(
                                                item.icon, item.label, item.value, compact = compact,
                                                modifier = Modifier.weight(1f), chevron = item.chevron,
                                                onClick = item.onClick,
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    // seta do card apontando para a barra, no centro do botão que abriu
                    Canvas(
                        Modifier.align(Alignment.BottomStart)
                            .offset(x = center - 9.dp, y = 8.dp)
                            .size(width = 18.dp, height = 8.dp)
                    ) {
                        val tri = Path().apply {
                            moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height); close()
                        }
                        drawPath(tri, Color(0xF20B0B22))
                        drawLine(Color(0x40FFFFFF), Offset(0f, 0f), Offset(size.width / 2, size.height), strokeWidth = 1.dp.toPx())
                        drawLine(Color(0x40FFFFFF), Offset(size.width, 0f), Offset(size.width / 2, size.height), strokeWidth = 1.dp.toPx())
                    }
                }
            }

            // ---------- a barra única ----------
            val barShape = RoundedCornerShape(20.dp)
            Column(
                Modifier.fillMaxWidth()
                    .clip(barShape)
                    .background(Color(0xF20B0B22))
                    .border(1.dp, Color(0x33FFFFFF), barShape)
                    .consumeTaps()
                    .padding(horizontal = padH, vertical = if (compact) 10.dp else 14.dp)
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.size(if (compact) 48.dp else 64.dp).clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE60B0B22)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChannelLogo(c.logo, c.name, size = if (compact) 40.dp else 54.dp)
                    }
                    Spacer(Modifier.width(if (compact) 10.dp else 16.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "$number", color = Color.White,
                                fontSize = if (compact) 18.sp else 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                title, color = Color.White,
                                fontSize = if (compact) 20.sp else 28.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            // sem selos FHD/1080p/TS ao lado do nome: a qualidade já está no botão Qualidade
                        }
                        // EPG dentro da barra; sem programa, nada aqui (a barra encolhe)
                        val now = epg?.now
                        val next = epg?.next
                        if (now != null) {
                            Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                            if (compact) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "AGORA ${formatHm(now.start)}–${formatHm(now.stop)}",
                                        color = LpCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp, maxLines = 1,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        now.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                            } else {
                                Text(
                                    "AGORA  ${formatHm(now.start)}–${formatHm(now.stop)}",
                                    color = LpCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp, maxLines = 1,
                                )
                                Text(
                                    now.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            LpGradientProgress(now.progress(), Modifier.fillMaxWidth(if (compact) 1f else 0.72f))
                        }
                        if (next != null) {
                            Spacer(Modifier.height(if (now != null) 3.dp else 4.dp))
                            Text(
                                "A seguir ${formatHm(next.start)} · ${next.title}",
                                color = HugoColors.TextMuted, fontSize = if (compact) 12.sp else 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!compact && barW > 760.dp) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "$listTitle · Ao vivo", color = HugoColors.TextMuted, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp).widthIn(max = 220.dp),
                        )
                    }
                }
                qualityNotice?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = Color(0xFFFACC15), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showControls && popover == LpPopover.QUALITY) {
                    // qualidade DENTRO da barra: mesma superfície, pílulas lado a lado;
                    // escolheu, a fileira some e volta ao normal (escolha lembrada por canal)
                    Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x1AFFFFFF))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
                            .onFocusChanged { onPopoverFocusChanged(it.hasFocus) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Qualidade", color = HugoColors.TextMuted,
                            fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
                        )
                        Row(
                            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            qualityOptions.forEachIndexed { i, l ->
                                LpChip(
                                    l, selected = i == qualitySelected, compact = compact,
                                    modifier = Modifier.widthIn(min = 56.dp)
                                        .then(if (i == qualitySelected) Modifier.focusRequester(popoverFocus) else Modifier),
                                ) { onQualityPick(i) }
                            }
                        }
                    }
                }
                if (showControls) {
                    Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (btn * 7 + gap * 6 > barW - padH * 2) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                            .onFocusChanged { onControlsFocusChanged(it.hasFocus) }
                            .onPreviewKeyEvent { ev ->
                                // ▲▼ com foco na fileira e sem card aberto: sai dos controles e zapeia.
                                // Com card aberto, ▲ sobe para ele (navegação espacial normal).
                                if (ev.type != KeyEventType.KeyDown || popover != null) false else when (ev.key.nativeKeyCode) {
                                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { onZap(-1); true }
                                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { onZap(+1); true }
                                    else -> false
                                }
                            },
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LpControl(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (isPlaying) "Pausar" else "Retomar",
                            primary = true, compact = compact,
                            modifier = Modifier.width(btn).focusRequester(controlsFocus),
                            onClick = onTogglePlay,
                        )
                        LpControl(
                            Icons.AutoMirrored.Filled.PlaylistPlay, "Canais", compact = compact,
                            modifier = Modifier.width(btn).focusRequester(channelsFocus), onClick = onChannels,
                        )
                        // qualidade: expande dentro da barra; escolha lembrada por canal, sem perguntar ao abrir
                        LpControl(
                            Icons.Default.HighQuality, "Qualidade", value = qualityLabel, compact = compact,
                            selected = popover == LpPopover.QUALITY,
                            modifier = Modifier.width(btn).focusRequester(qualityFocus), onClick = onQualityToggle,
                        )
                        // tela: muda já no clique, ciclando os modos e mostrando o atual no botão
                        LpControl(
                            Icons.Default.AspectRatio, "Tela", value = screenLabel, compact = compact,
                            modifier = Modifier.width(btn), onClick = onCycleScreen,
                        )
                        LpControl(
                            Icons.Default.CalendarToday, "Guia", compact = compact,
                            modifier = Modifier.width(btn).focusRequester(guideButtonFocus), onClick = onGuide,
                        )
                        LpControl(
                            Icons.Default.SkipNext, "Próx. canal", compact = compact,
                            modifier = Modifier.width(btn), onClick = onNextChannel,
                        )
                        // menu: reúne o resto (fonte/desligar/recarregar + faixas embutidas, se houver)
                        LpControl(
                            Icons.Default.Menu, "Menu", compact = compact,
                            selected = popover != null && popover != LpPopover.QUALITY,
                            modifier = Modifier.width(btn).focusRequester(menuFocus), onClick = onMenuToggle,
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun TopBadge(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xB30B0B22))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun LiveError(msg: String, onRetry: () -> Unit, onNext: () -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(msg) { delay(80); runCatching { focus.requestFocus() } }
    Column(
        modifier.widthIn(max = 540.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp)).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(msg, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LpGlassFocus(onClick = onRetry, primary = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.focusRequester(focus).height(46.dp)) {
                Row(Modifier.align(Alignment.Center).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Tentar de novo", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            LpGlassFocus(onClick = onNext, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp)) {
                Row(Modifier.align(Alignment.Center).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Próximo canal", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
