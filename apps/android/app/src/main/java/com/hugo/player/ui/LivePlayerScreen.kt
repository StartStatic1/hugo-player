package com.hugo.player.ui

import com.hugo.player.data.AppSettings
import com.hugo.player.data.LiveQuality
import com.hugo.player.ui.components.lazyFocusRestore
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.Color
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
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.LiveRecents
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.data.epg.EpgNowNext
import com.hugo.player.data.epg.EpgProgram
import com.hugo.player.data.epg.LiveEpg
import com.hugo.player.player.HugoPlayerFactory
import com.hugo.player.ui.components.ChannelLogo
import com.hugo.player.ui.components.HugoColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WINDOW = 5000
private const val MAX_LIVE_RETRIES = 6
private const val BANNER_MS = 3_000L
private const val STALL_BUFFERING_MS = 15_000L
private const val STALL_FROZEN_MS = 12_000L



/**
 * Player só da TV ao vivo: CH+/- zapeia sempre; ▲▼ mostram a barra (se escondida) e depois zapeiam; número pelo controle, lista lateral (←),
 * OK foca a fileira de controles (Pausar/Canais/Qualidade/Tela-Fonte/Guia/Próx. canal), ← lista lateral, → painel de fontes e tela, GUIDE guia/EPG, reconexão automática e parada ao sair do app.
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

    var channels by remember { mutableStateOf(request.fixedList ?: listOf(request.channel)) }
    var offset by remember { mutableIntStateOf(if (request.fixedList != null) 0 else request.number - 1) }
    var index by remember { mutableIntStateOf(if (request.fixedList != null) (request.number - 1).coerceIn(0, (channels.size - 1).coerceAtLeast(0)) else 0) }
    val current = channels.getOrNull(index) ?: request.channel
    var previous by remember { mutableStateOf<Pair<Int, ChannelEntity>?>(null) }
    // qualidades do mesmo canal (SD/HD/FHD/4K): a linha da lista é 1 só; aqui escolhe qual tocar
    var variants by remember { mutableStateOf(listOf(request.channel)) }
    var variantIdx by remember { mutableIntStateOf(0) }
    var resolvedFor by remember { mutableStateOf<Long?>(null) }
    val variantGroup = if (src.query.isNotBlank()) null else LiveFilters.group(src.filter)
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
    var vpnNotice by remember { mutableStateOf<String?>(null) }
    var reconnectTick by remember { mutableIntStateOf(0) }
    var foreground by remember { mutableStateOf(true) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var bitrate by remember { mutableIntStateOf(0) }

    var sleep by remember { mutableStateOf(SleepOption.OFF) }
    var sleepEndAt by remember { mutableStateOf<Long?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showBanner by remember { mutableStateOf(true) }
    var bannerTick by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var guidePrograms by remember { mutableStateOf<List<EpgProgram>>(emptyList()) }
    var guideLoading by remember { mutableStateOf(false) }
    /** seção do painel de opções que recebe o foco ao abrir (Qualidade x Tela/Fonte) */
    var sourcesSection by remember { mutableStateOf(SourcesSection.QUALITY) }
    var digits by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf<EpgNowNext?>(null) }
    val listEpg = remember { mutableStateMapOf<String, EpgNowNext>() }

    var controlsFocused by remember { mutableStateOf(false) }
    var focusControlsTick by remember { mutableIntStateOf(0) }
    val controlsFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    val guideFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()

    val exoPlayer = remember { HugoPlayerFactory.create(context, playerUserAgent(context), decoderFallback = true) }
    // timer de desligar: pausa e sai
    LaunchedEffect(sleepEndAt) {
        val end = sleepEndAt ?: return@LaunchedEffect
        while (System.currentTimeMillis() < end) { nowMs = System.currentTimeMillis(); delay(1_000) }
        exoPlayer.pause()
        onBack()
    }

    // lista para zapear (mesma ordem/numeração da tela)
    suspend fun loadWindowAround(number: Int): Boolean {
        if (request.fixedList != null) return false
        val group = if (src.query.isNotBlank()) null else LiveFilters.group(src.filter)
        val start = (number - 1 - WINDOW / 2).coerceAtLeast(0)
        val list = repo.liveWindow(src.playlistId, group, src.query, start, WINDOW)
        val i = number - 1 - start
        if (i !in list.indices) return false
        channels = list; offset = start; index = i
        return true
    }
    LaunchedEffect(Unit) {
        if (request.fixedList == null) {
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
        showList = false; showSources = false; showGuide = true
    }

    fun zapTo(i: Int) {
        if (i !in channels.indices || i == index) return
        previous = index to current
        index = i
        bannerNow()
    }

    fun zap(delta: Int) {
        if (channels.isEmpty()) return
        val target = index + delta
        when {
            target in channels.indices -> zapTo(target)
            request.fixedList == null -> scope.launch {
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

    // troca de canal -> qual qualidade tocar (fora da tela principal; a lista já vem agrupada do banco)
    LaunchedEffect(current.id) {
        val list = if (AppSettings.groupLiveQualities) runCatching { repo.variantsOf(current, variantGroup) }.getOrNull() else null
        val vs = list?.takeIf { l -> l.any { it.id == current.id } } ?: listOf(current)
        variants = vs
        variantIdx = if (vs.size > 1) LiveQuality.pick(
            vs.map { it.name },
            AppSettings.rememberedLiveQuality(src.playlistId, LiveQuality.parse(current.name).key),
            AppSettings.preferredLiveQuality,
        ) else 0
        resolvedFor = current.id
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
                // qualquer erro: tenta a outra variante (.ts <-> .m3u8) antes de desistir
                if (attempt + 1 < attempts.size) { attempt++; return }
                // 403/451 em todas as variantes = bloqueio por país/IP: liga a VPN (automática) e tenta 1x de novo
                val geo = com.hugo.player.vpn.VpnPlayback.geoBlockStatus(error)
                val key = playCh.url
                if (geo != null && vpnTriedUrl != key && com.hugo.player.vpn.VpnPlayback.canTry()) {
                    vpnTriedUrl = key
                    errorMsg = null
                    vpnNotice = tr("Ligando VPN…")
                    scope.launch {
                        val ok = com.hugo.player.vpn.VpnPlayback.connectFor(src.playlistId, geo)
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
            bitrate = (exoPlayer.videoFormat?.bitrate ?: 0).coerceAtLeast(0)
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
    // com foco nos controles o overlay não some sozinho; ao sair do foco, volta a contar
    LaunchedEffect(bannerTick, showBanner, controlsFocused) {
        if (showBanner && !controlsFocused) { delay(BANNER_MS); showBanner = false }
    }
    LaunchedEffect(focusControlsTick) {
        if (focusControlsTick == 0) return@LaunchedEffect
        delay(70)
        runCatching { controlsFocus.requestFocus() }
    }
    LaunchedEffect(showList, showSources, showGuide, showBanner) {
        if (showList || showSources || showGuide || !showBanner) controlsFocused = false
        if (!showBanner && errorMsg == null && !showList && !showSources && !showGuide) runCatching { rootFocus.requestFocus() }
    }
    // guia/EPG do canal atual (reaproveita LiveEpg.guide; sem guia, cai para agora/próximo)
    LaunchedEffect(showGuide, current.url) {
        if (!showGuide) return@LaunchedEffect
        guideLoading = true
        val list = runCatching { LiveEpg.guide(context, src.playlistId, current, limit = 16) }.getOrDefault(emptyList())
        guidePrograms = epgDisplayList(list, listOfNotNull(epg?.now, epg?.next), System.currentTimeMillis())
        guideLoading = false
    }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_800)
        digits.toIntOrNull()?.let { jumpToNumber(it) }
        digits = ""
    }
    LaunchedEffect(showList, showSources, showGuide, errorMsg) {
        delay(60)
        runCatching {
            when {
                showList -> { listState.scrollToItem((index - 4).coerceAtLeast(0)); delay(30); listFocus.requestFocus() }
                showSources -> sourcesFocus.requestFocus()
                showGuide -> guideFocus.requestFocus()
                errorMsg == null -> rootFocus.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            controlsFocused -> { controlsFocused = false; runCatching { rootFocus.requestFocus() }; bannerNow() }
            showList -> { showList = false; bannerNow() }
            showSources -> { showSources = false; bannerNow() }
            showGuide -> { showGuide = false; bannerNow() }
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
                }
                if (showList || showSources || showGuide || errorMsg != null) return@onPreviewKeyEvent false
                // foco na fileira de controles: setas/OK navegam nela (zap continua no CH±/números)
                if (controlsFocused) return@onPreviewKeyEvent false
                when (code) {
                    // ▲▼: com a barra escondida, o 1º toque só mostra a barra; com ela na tela, troca o canal
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { if (liveArrowZaps(showBanner)) zap(-1) else bannerNow(); true }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { if (liveArrowZaps(showBanner)) zap(+1) else bannerNow(); true }
                    // OK/Enter: mostra o overlay já com foco na fileira de controles (← canais, → opções continuam diretos)
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ->
                        { bannerNow(focusControls = true); true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { showList = true; true }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT, AndroidKeyEvent.KEYCODE_MENU -> { sourcesSection = SourcesSection.SCREEN; showSources = true; true }
                    else -> false
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // toque no vídeo: fecha painel aberto, senão mostra/esconde a barra do canal (some em 3s).
                // A lista de canais abre pelo botão "Canais" da barra (ou ← no controle; OK foca os controles).
                if (showList || showSources || showGuide) { showList = false; showSources = false; showGuide = false; bannerNow() }
                else if (showBanner) showBanner = false else bannerNow()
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
                }
            },
            update = { it.player = exoPlayer; it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL },
            modifier = Modifier.requiredSize(rect.first.dp, rect.second.dp),
        )
        }

        if ((loading || vpnNotice != null) && errorMsg == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = LpPink)
                vpnNotice?.let {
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
            LiveError(msg, onRetry = { retryCount = 0; attempts = liveAttempts(playCh.url, format); if (attempt == 0) reconnect() else attempt = 0 }, onNext = { zap(+1) }, modifier = Modifier.align(Alignment.Center))
        }

        if (showBanner && !showSources && !showGuide) {
            InfoBanner(
                number = offset + index + 1,
                c = playCh,
                epg = epg,
                videoHeight = videoHeight,
                playing = playing,
                listTitle = src.title,
                modifier = Modifier.align(Alignment.BottomCenter),
                endPadding = if (showList) 360.dp else 0.dp,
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
                onControlsFocusChanged = { controlsFocused = it },
                onTogglePlay = { if (exoPlayer.isPlaying) exoPlayer.pause() else reconnect(); bannerNow() },
                onChannels = { showList = true },
                onSources = { section -> sourcesSection = section; showSources = true },
                onGuide = { openGuide() },
                onNextChannel = { zap(+1) },
                onZap = { delta -> controlsFocused = false; runCatching { rootFocus.requestFocus() }; zap(delta) },
            )
        }

        // topo do overlay: logo pequena à esquerda; AO VIVO + relógio (+ selos) à direita
        if ((showBanner || showList || showSources || showGuide) && errorMsg == null) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent)))
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LpLogo()
                Spacer(Modifier.weight(1f))
                if (bitrate > 0) { TopBadge("%.1f Mbps".format(bitrate / 1_000_000f), Color(0xFF4ADE80)); Spacer(Modifier.width(6.dp)) }
                playing?.let { TopBadge("FLUXO $it", Color.White); Spacer(Modifier.width(6.dp)) }
                if (videoHeight > 0) { TopBadge("${videoHeight}p", Color.White); Spacer(Modifier.width(6.dp)) }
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
            // lista de canais à direita, painel de vidro (mockup player)
            Column(
                Modifier.align(Alignment.TopEnd).fillMaxHeight(0.72f).padding(top = 64.dp, end = 16.dp).width(344.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DPAD_RIGHT) { showList = false; bannerNow(); true } else false
                    }
                    .padding(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(LpGradient),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, tint = Color.White, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Lista de Canais", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(src.title, color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        "${channels.size} canais", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0x14FFFFFF)).border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(999.dp)).padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().lazyFocusRestore(listState, listFocus) { index }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                        val isCurrent = i == index
                        val fav = remember(c.url) { WatchHistory.isFavorite(context, WatchHistory.contentKey(src.playlistId, c.url)) }
                        val nowProg = (listEpg[c.url] ?: LiveEpg.cached(src.playlistId, c))?.now
                        LpGlassFocus(
                            onClick = { zapTo(i); showList = false; bannerNow() },
                            selected = isCurrent,
                            shape = RoundedCornerShape(14.dp),
                            modifier = (if (isCurrent) Modifier.focusRequester(listFocus) else Modifier).fillMaxWidth().height(62.dp),
                        ) { focused ->
                            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                ChannelLogo(c.logo, c.name, size = 42.dp)
                                Spacer(Modifier.width(11.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${offset + i + 1}", color = if (isCurrent || focused) Color.White else HugoColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Light, maxLines = 1)
                                        Spacer(Modifier.width(7.dp))
                                        Text(liveRowName(c, variantGroup), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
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
            LaunchedEffect(listState, channels) {
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }.collect { idx ->
                    delay(400)
                    LiveEpg.nowNext(context, src.playlistId, idx.mapNotNull { channels.getOrNull(it) }).forEach { (k, v) -> listEpg[k] = v }
                }
            }
        }

        if (showSources) {
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 14.dp, horizontal = 14.dp).width(322.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) { showSources = false; bannerNow(); true } else false
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Opções do canal", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Light)
                Text(if (hasQualities) LiveQuality.displayName(current.name) else current.name, color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                if (hasQualities) {
                    LpSectionTitle("QUALIDADE")
                    qualityLabels.forEachIndexed { i, l ->
                        PanelOption(l, selected = variantIdx == i, modifier = if (i == 0 && sourcesSection == SourcesSection.QUALITY) Modifier.focusRequester(sourcesFocus) else Modifier) { chooseQuality(i) }
                    }
                    Text("A qualidade escolhida fica lembrada para este canal.", color = HugoColors.TextDim, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                }
                LpSectionTitle("FONTE")
                LiveFormat.entries.forEachIndexed { i, f ->
                    PanelOption(f.label, selected = format == f, modifier = if (i == 0 && !hasQualities && sourcesSection == SourcesSection.QUALITY) Modifier.focusRequester(sourcesFocus) else Modifier) { format = f }
                }
                Text(
                    "Tocando: " + (playing ?: "conectando…") +
                        (if (videoHeight > 0) " · ${videoHeight}p" else ""),
                    color = HugoColors.TextMuted, fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                LpSectionTitle("TELA")
                LiveScreenMode.entries.forEachIndexed { i, m ->
                    PanelOption(m.label, selected = screenMode == m, modifier = if (i == 0 && sourcesSection == SourcesSection.SCREEN) Modifier.focusRequester(sourcesFocus) else Modifier) { screenMode = m; AppSettings.liveScreenMode = m.key }
                }
                Spacer(Modifier.height(8.dp))
                LpSectionTitle("DESLIGAR EM")
                SleepOption.entries.filter { it != SleepOption.END_OF_EPISODE }.forEach { o ->
                    PanelOption(
                        if (o == sleep && sleepEndAt != null) "${o.label} (faltam ${sleepRemainingLabel(sleepEndAt!! - nowMs)})" else o.label,
                        selected = sleep == o,
                    ) {
                        sleep = o
                        sleepEndAt = if (o.minutes > 0) System.currentTimeMillis() + o.minutes * 60_000L else null
                        nowMs = System.currentTimeMillis()
                    }
                }
                Spacer(Modifier.height(8.dp))
                PanelOption("Recarregar canal", selected = false) { retryCount = 0; if (attempt == 0) reconnect() else attempt = 0; showSources = false }
                Spacer(Modifier.height(10.dp))
            }
        }

        if (showGuide) {
            // guia/EPG do canal atual: programas de agora em diante, focáveis p/ rolar no D-pad
            Column(
                Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = 64.dp, bottom = 14.dp, end = 16.dp).width(360.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) { showGuide = false; bannerNow(); true } else false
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
                        onClick = { showGuide = false; bannerNow() },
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

/** Seção do painel de opções do canal que deve receber o foco ao abrir. */
private enum class SourcesSection { QUALITY, SCREEN }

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
            .border(if (focused) 1.5.dp else 1.dp, if (focused) Color(0xE6FFFFFF) else Color(0x2EFFFFFF), shape)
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

@Composable
private fun PanelOption(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    LpGlassFocus(
        onClick = onClick, selected = selected, shape = RoundedCornerShape(11.dp),
        modifier = modifier.fillMaxWidth().height(44.dp),
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (selected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(17.dp))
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
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    LpGlassFocus(
        onClick = onClick, primary = primary, shape = RoundedCornerShape(14.dp),
        modifier = modifier.height(if (compact) 52.dp else 62.dp),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (value != null) {
                Text(label, color = Color(0xFFC4B5FD), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = LpCyan, modifier = Modifier.size(if (compact) 17.dp else 19.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(value, color = Color.White, fontSize = if (compact) 14.sp else 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(if (compact) 20.dp else 23.dp))
                Spacer(Modifier.height(2.dp))
                Text(label, color = Color.White, fontSize = if (compact) 11.sp else 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Overlay inferior do player ao vivo: nome do canal, programa atual/próximo (EPG) e a
 * fileira completa de controles reais — Pausar/Retomar, Canais, Qualidade (lembrada),
 * Tela/Fonte, Guia e Próximo canal. Toque clica; no D-pad, OK foca a fileira e ←→ navega.
 * Em altura de celular paisagem (compact) tudo encolhe para caber sem cortar embaixo.
 */
@Composable
private fun InfoBanner(
    number: Int, c: ChannelEntity, epg: EpgNowNext?, videoHeight: Int, playing: String?, listTitle: String, modifier: Modifier,
    endPadding: androidx.compose.ui.unit.Dp,
    compact: Boolean,
    title: String, isPlaying: Boolean, qualityLabel: String, screenLabel: String,
    showControls: Boolean, controlsFocus: FocusRequester, onControlsFocusChanged: (Boolean) -> Unit,
    onTogglePlay: () -> Unit, onChannels: () -> Unit, onSources: (SourcesSection) -> Unit,
    onGuide: () -> Unit, onNextChannel: () -> Unit, onZap: (Int) -> Unit,
) {
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9060618), Color(0xF2060618))))
            .padding(
                start = if (compact) 16.dp else 28.dp, end = if (compact) 16.dp else 28.dp,
                top = if (compact) 12.dp else 26.dp, bottom = if (compact) 8.dp else 12.dp,
            )
    ) {
        Row(Modifier.padding(end = endPadding), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(if (compact) 48.dp else 68.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xE60B0B22)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                ChannelLogo(c.logo, c.name, size = if (compact) 40.dp else 56.dp)
            }
            Spacer(Modifier.width(if (compact) 10.dp else 16.dp))
            Box(Modifier.width(1.dp).height(if (compact) 46.dp else 64.dp).background(Color(0x33FFFFFF)))
            Spacer(Modifier.width(if (compact) 10.dp else 16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$number", color = Color(0xFFA78BFA), fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.Light, maxLines = 1)
                    Spacer(Modifier.width(10.dp))
                    Text(title, color = Color.White, fontSize = if (compact) 22.sp else 31.sp, fontWeight = FontWeight.Light, letterSpacing = 0.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    qualityChips(c, videoHeight, playing).take(3).forEach {
                        Spacer(Modifier.width(7.dp))
                        Text(
                            it, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x26FFFFFF)).border(1.dp, Color(0x668B5CF6), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                val now = epg?.now
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        now?.title ?: listTitle, color = Color(0xFFE2E8F0), fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.Light,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                    Spacer(Modifier.width(5.dp))
                    Text("AO VIVO", color = Color(0xFFFDA4AF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
                }
                if (now != null) {
                    Spacer(Modifier.height(if (compact) 2.dp else 5.dp))
                    LpGradientProgress(now.progress(), Modifier.fillMaxWidth(), thumb = !compact)
                    if (!compact) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatHm(now.start), color = HugoColors.TextMuted, fontSize = 11.sp)
                            Spacer(Modifier.weight(1f))
                            Text(formatHm(System.currentTimeMillis()), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text(formatHm(now.stop), color = HugoColors.TextMuted, fontSize = 11.sp)
                        }
                    }
                }
                epg?.next?.let {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Schedule, null, tint = Color(0xFFA78BFA), modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Próximo: ", color = HugoColors.TextMuted, fontSize = if (compact) 12.sp else 13.sp, maxLines = 1)
                        Text(it.title, color = Color.White, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        Text(formatHm(it.start), color = LpCyan, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        if (showControls) {
            Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
            // largura dividida entre os 6 controles (teto p/ TV); em tela estreita a fileira rola
            // na horizontal em vez de cortar botão — toque arrasta, D-pad rola ao focar.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 8.dp
                val btn = ((maxWidth - gap * 5) / 6).coerceIn(96.dp, 168.dp)
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (btn * 6 + gap * 5 > maxWidth) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                        .onFocusChanged { onControlsFocusChanged(it.hasFocus) }
                        .onPreviewKeyEvent { ev ->
                            // ▲▼ com foco na fileira: sai dos controles e zapeia (igual ao player sem foco)
                            if (ev.type != KeyEventType.KeyDown) false else when (ev.key.nativeKeyCode) {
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
                        modifier = Modifier.width(btn), onClick = onChannels,
                    )
                    // qualidade escolhida DENTRO do player e lembrada (painel); abrir canal não pergunta de novo
                    LpControl(
                        Icons.Default.HighQuality, "Qualidade", value = qualityLabel, compact = compact,
                        modifier = Modifier.width(btn), onClick = { onSources(SourcesSection.QUALITY) },
                    )
                    LpControl(
                        Icons.Default.AspectRatio, "Tela/Fonte", value = screenLabel, compact = compact,
                        modifier = Modifier.width(btn), onClick = { onSources(SourcesSection.SCREEN) },
                    )
                    LpControl(
                        Icons.Default.CalendarToday, "Guia", compact = compact,
                        modifier = Modifier.width(btn), onClick = onGuide,
                    )
                    LpControl(
                        Icons.Default.SkipNext, "Próx. canal", compact = compact,
                        modifier = Modifier.width(btn), onClick = onNextChannel,
                    )
                }
            }
            if (!compact) {
                Spacer(Modifier.height(6.dp))
                // dica em texto puro (não finge botão), só teclas que funcionam de verdade
                Text(
                    "OK controles · ← canais · → opções · ▲▼ trocar canal · GUIDE guia",
                    color = HugoColors.TextDim, fontSize = 10.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.End),
                )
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
