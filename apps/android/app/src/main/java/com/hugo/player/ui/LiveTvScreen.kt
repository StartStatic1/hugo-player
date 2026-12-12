package com.hugo.player.ui


import androidx.compose.runtime.rememberCoroutineScope

import com.hugo.player.data.LiveQuality

import com.hugo.player.data.AppSettings

import androidx.compose.foundation.layout.heightIn
import com.hugo.player.ui.components.tvTextInput
import com.hugo.player.ui.components.rememberTvTextInput
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.Close
import com.hugo.player.ui.components.liveCategoryLazyIndex
import com.hugo.player.ui.components.lazyFocusRestore
import android.app.Application
import android.view.KeyEvent as AndroidKeyEvent
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.material.icons.filled.ChildFriendly
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.hugo.player.data.AdultLock
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.LiveRecents
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.CategoryEntity
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.data.CrashLog
import com.hugo.player.data.epg.EpgNowNext
import com.hugo.player.data.epg.EpgProgram
import com.hugo.player.data.epg.LiveEpg
import com.hugo.player.player.HugoPlayerFactory
import com.hugo.player.player.StreamTypes
import com.hugo.player.ui.components.ChannelLogo
import com.hugo.player.ui.components.HugoColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/** Estado da aba TV ao vivo em 3 colunas (TV / tela larga). */
class LiveTvViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = CatalogRepository.get(app)
    var playlistId = ""; private set
    private var bound = false

    var categories by mutableStateOf<List<CategoryEntity>>(emptyList()); private set
    var allCount by mutableIntStateOf(0); private set
    var favCount by mutableIntStateOf(0); private set
    var recCount by mutableIntStateOf(0); private set
    var filter by mutableStateOf(LiveFilters.ALL); private set
    var query by mutableStateOf(""); private set
    var items by mutableStateOf<List<ChannelEntity>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    var loading by mutableStateOf(true); private set
    var focused by mutableStateOf<ChannelEntity?>(null); private set
    var focusedIndex by mutableIntStateOf(0); private set
    var guide by mutableStateOf<List<EpgProgram>>(emptyList()); private set
    val epg: SnapshotStateMap<String, EpgNowNext> = mutableStateMapOf()
    val favorites = mutableStateMapOf<String, Boolean>()
    /** muda a cada troca de lista (a tela volta o scroll para o topo) */
    var listToken by mutableIntStateOf(0); private set

    private var page = 0
    private var hasMore = false
    private var loadingMore = false
    private var generation = 0
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var filterJob: Job? = null
    private var guideJob: Job? = null
    private var epgJob: Job? = null
    /** lista inteira de favoritos/recentes (zapping usa a mesma) */
    private var fixedList: List<ChannelEntity>? = null

    fun bind(playlistId: String) {
        if (bound && this.playlistId == playlistId) { refreshCounts(); return }
        bound = true
        this.playlistId = playlistId
        viewModelScope.launch {
            // com qualidades agrupadas: contagem já de canais (não de SD/HD/FHD)
            categories = repo.getCategoriesMerged(playlistId, "live")
            allCount = repo.mergedLiveCount(playlistId)
        }
        refreshCounts()
        reload()
    }

    private fun favoriteUrls(): List<String> {
        val ctx = getApplication<Application>()
        return WatchHistory.listFavorites(ctx).filter { it.playlistId == playlistId }.map { it.url }
    }

    /** Contagens de Favoritos/Recentes (mudam ao voltar do player). */
    fun refreshCounts() {
        val ctx = getApplication<Application>()
        favGroups = null
        viewModelScope.launch {
            favCount = repo.liveRepresentatives(repo.liveByUrls(playlistId, favoriteUrls())).size
            recCount = repo.liveRepresentatives(repo.liveByUrls(playlistId, LiveRecents.list(ctx, playlistId))).size
            if (filter == LiveFilters.REC || filter == LiveFilters.FAV) reloadKeepFocus()
        }
    }

    /** Seleção por foco na coluna de categorias (com atraso, para não recarregar a cada passo). */
    fun focusFilter(f: String) {
        filterJob?.cancel()
        filterJob = viewModelScope.launch { delay(450); selectFilter(f) }
    }

    fun selectFilter(f: String) {
        filterJob?.cancel()
        if (f == filter && query.isBlank()) return
        filter = f
        if (query.isNotBlank()) query = ""
        reload()
    }

    fun updateQuery(q: String) {
        query = q
        searchJob?.cancel()
        searchJob = viewModelScope.launch { delay(350); reload() }
    }

    private fun reloadKeepFocus() {
        val url = focused?.url
        viewModelScope.launch {
            val list = loadFixed() ?: return@launch
            items = list
            total = list.size
            val i = list.indexOfFirst { it.url == url }
            if (i >= 0) focusedIndex = i
        }
    }

    private suspend fun loadFixed(): List<ChannelEntity>? {
        val ctx = getApplication<Application>()
        val urls = when (filter) {
            LiveFilters.FAV -> favoriteUrls()
            LiveFilters.REC -> LiveRecents.list(ctx, playlistId)
            else -> return null
        }
        val q = query.trim()
        // várias qualidades do mesmo canal favoritadas/assistidas = 1 linha (o canal agrupado)
        return repo.liveRepresentatives(repo.liveByUrls(playlistId, urls)).let { l -> if (q.isEmpty()) l else l.filter { it.name.contains(q, ignoreCase = true) } }
    }

    private fun reload() {
        loadJob?.cancel()
        val gen = ++generation
        loading = true
        page = 0
        hasMore = false
        loadingMore = false
        listToken++
        loadJob = viewModelScope.launch {
            val fixed = loadFixed()
            val first: List<ChannelEntity>
            if (fixed != null) {
                fixedList = fixed
                first = fixed
                total = fixed.size
            } else {
                fixedList = null
                // busca procura em todos os canais; sem busca, na categoria escolhida
                val group = if (query.isNotBlank()) null else LiveFilters.group(filter)
                first = repo.page(playlistId, "live", group, query, 0)
                hasMore = first.size >= CatalogRepository.PAGE_SIZE
                total = repo.countFiltered(playlistId, "live", group, query)
            }
            if (gen != generation) return@launch
            items = first
            loading = false
            loadFavFlags(first)
            val restore = LiveSession.lastPlayedUrl?.let { u -> first.indexOfFirst { it.url == u } } ?: -1
            setFocus(first.getOrNull(restore.coerceAtLeast(0)), restore.coerceAtLeast(0))
        }
    }

    fun loadMore() {
        if (!hasMore || loadingMore || loading || fixedList != null) return
        val gen = generation
        loadingMore = true
        viewModelScope.launch {
            val group = if (query.isNotBlank()) null else LiveFilters.group(filter)
            val next = repo.page(playlistId, "live", group, query, page + 1)
            if (gen != generation) return@launch
            page++
            items = items + next
            hasMore = next.size >= CatalogRepository.PAGE_SIZE
            loadingMore = false
            loadFavFlags(next)
        }
    }

    /** Canal agrupado: o mesmo id para todas as qualidades (o principal em "Todos"). */
    private fun groupId(c: ChannelEntity): Long = if (AppSettings.groupLiveQualities) c.dupOfAll ?: c.id else c.id
    /** favoritos desta playlist já como canal agrupado (favoritar o FHD marca a linha do canal) */
    private var favGroups: Set<Long>? = null
    private suspend fun favoriteGroups(): Set<Long> =
        favGroups ?: repo.liveByUrls(playlistId, favoriteUrls()).map { groupId(it) }.toHashSet().also { favGroups = it }

    private fun loadFavFlags(list: List<ChannelEntity>) {
        viewModelScope.launch {
            val groups = favoriteGroups()
            list.forEach { favorites[it.url] = groups.contains(groupId(it)) }
        }
    }

    fun toggleFavorite(c: ChannelEntity) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val gid = groupId(c)
            val favs = repo.liveByUrls(playlistId, favoriteUrls())
            val inGroup = favs.filter { groupId(it) == gid }
            val now = inGroup.isEmpty()
            if (now) {
                val key = WatchHistory.contentKey(playlistId, c.url)
                if (!WatchHistory.isFavorite(ctx, key)) WatchHistory.toggleFavorite(ctx, key)
                WatchHistory.saveFavoriteMeta(ctx, key, c.name, c.url, c.logo, playlistId)
            } else {
                // tira o canal inteiro (qualquer qualidade que estava favoritada)
                inGroup.forEach { v -> val k = WatchHistory.contentKey(playlistId, v.url); if (WatchHistory.isFavorite(ctx, k)) WatchHistory.toggleFavorite(ctx, k) }
            }
            favGroups = null
            favorites[c.url] = now
            favCount = (favCount + if (now) 1 else -1).coerceAtLeast(0)
            if (filter == LiveFilters.FAV) reloadKeepFocus()
        }
    }

    /** Escopo dos repetidos na tela: categoria aberta ou "Todos"/busca/favoritos. */
    fun scopeGroup(): String? = if (query.isNotBlank()) null else LiveFilters.group(filter)

    /** Qualidades do canal (para o "segurar OK"). Lista vazia/1 = canal sem outras qualidades. */
    suspend fun variantsOf(c: ChannelEntity): List<ChannelEntity> =
        if (!AppSettings.groupLiveQualities) listOf(c) else repo.variantsOf(c, scopeGroup())

    fun rememberQuality(c: ChannelEntity, label: String) =
        AppSettings.rememberLiveQuality(playlistId, LiveQuality.parse(c.name).key, label)

    fun setFocus(c: ChannelEntity?, index: Int) {
        if (c?.url == focused?.url && index == focusedIndex) return
        focused = c
        focusedIndex = index
        guide = emptyList()
        guideJob?.cancel()
        if (c == null) return
        val ctx = getApplication<Application>()
        guideJob = viewModelScope.launch {
            delay(350)
            LiveEpg.nowNext(ctx, playlistId, listOf(c))[c.url]?.let { epg[c.url] = it }
            guide = LiveEpg.guide(ctx, playlistId, c, limit = 16)
        }
    }

    /** EPG (agora) das linhas visíveis. */
    fun requestEpg(visible: List<ChannelEntity>) {
        epgJob?.cancel()
        if (visible.isEmpty()) return
        val ctx = getApplication<Application>()
        epgJob = viewModelScope.launch {
            delay(400)
            val res = LiveEpg.nowNext(ctx, playlistId, visible)
            res.forEach { (k, v) -> epg[k] = v }
        }
    }

    fun cachedEpg(c: ChannelEntity): EpgNowNext? = epg[c.url] ?: LiveEpg.cached(playlistId, c)

    fun playRequestTitle(): String = when (filter) {
        LiveFilters.FAV -> "Favoritos"
        LiveFilters.REC -> "Recentes"
        LiveFilters.ALL -> "Todos"
        else -> filter
    }.let { if (query.isNotBlank()) "Busca: $query" else it }

    fun playRequest(c: ChannelEntity, index: Int): LivePlayRequest {
        val title = playRequestTitle()
        return LivePlayRequest(
            source = LiveListSource(playlistId, if (query.isNotBlank()) LiveFilters.ALL else filter, query, title),
            channel = c,
            number = index + 1,
            fixedList = fixedList,
        )
    }
}

// ---------- sistema visual local (mockup TV 3 colunas): navy, vidro, violeta→rosa/ciano ----------
private val LtViolet = Color(0xFF7C3AED)
private val LtPink = Color(0xFFEC4899)
private val LtCyan = Color(0xFF22D3EE)
private val LtGlass = Color(0x14FFFFFF)
private val LtGlassPanel = Color(0xB30B0B22)
private val LtBorder = Color(0x24FFFFFF)
private val LtGradient = Brush.horizontalGradient(listOf(LtViolet, Color(0xFF9333EA), LtPink))
private val LtProgressGradient = Brush.horizontalGradient(listOf(LtViolet, LtPink, LtCyan))

/** Superfície de vidro focável: foco = gradiente violeta→rosa + borda clara (mockup). */
@Composable
private fun LtGlassFocus(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    selected: Boolean = false,
    primary: Boolean = false,
    onFocused: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.015f else 1f, label = "ltFocus")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(
                when {
                    focused || selected || primary -> Modifier.background(LtGradient)
                    else -> Modifier.background(LtGlass)
                }
            )
            .border(if (focused) 1.5.dp else 1.dp, if (focused) Color(0xE6FFFFFF) else LtBorder, shape)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) { content(focused) }
}

@Composable
private fun LtLogo(compact: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(if (compact) 34.dp else 42.dp).clip(RoundedCornerShape(11.dp)).background(LtGradient)
                .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("H", color = Color.White, fontSize = if (compact) 20.sp else 25.sp, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic)
        }
        Spacer(Modifier.width(9.dp))
        Column {
            Text("HUGO", color = Color.White, fontSize = if (compact) 16.sp else 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, lineHeight = if (compact) 16.sp else 19.sp)
            Text("PLAYER", color = Color(0xFFA78BFA), fontSize = if (compact) 8.sp else 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp, lineHeight = 10.sp)
        }
    }
}

/** Barra fina em gradiente com polegar claro (AGORA / linha do canal). */
@Composable
private fun LtGradientProgress(fraction: Float, modifier: Modifier = Modifier, thumb: Boolean = false) {
    BoxWithConstraints(modifier.height(if (thumb) 14.dp else 4.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF)))
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(LtProgressGradient))
        if (thumb) {
            val x = (maxWidth - 13.dp) * f
            Box(Modifier.offset(x = x).size(13.dp).clip(CircleShape).background(Color.White).border(2.dp, LtPink, CircleShape))
        }
    }
}

@Composable
private fun LtGlassButton(icon: ImageVector, label: String, primary: Boolean = false, modifier: Modifier = Modifier, iconTint: Color = Color.White, height: androidx.compose.ui.unit.Dp = 46.dp, onClick: () -> Unit) {
    LtGlassFocus(onClick = onClick, primary = primary, shape = RoundedCornerShape(13.dp), modifier = modifier.height(height)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun ltCategoryIcon(name: String): ImageVector {
    val n = name.lowercase()
    return when {
        listOf("esport", "futebol", "sport").any { n.contains(it) } -> Icons.Default.EmojiEvents
        listOf("filme", "movie", "cinema").any { n.contains(it) } -> Icons.Default.Movie
        listOf("infantil", "kids", "criança", "desenho").any { n.contains(it) } -> Icons.Default.ChildFriendly
        listOf("notícia", "noticia", "news", "jornal").any { n.contains(it) } -> Icons.Default.Newspaper
        listOf("série", "serie", "series").any { n.contains(it) } -> Icons.Default.VideoLibrary
        listOf("música", "musica", "music").any { n.contains(it) } -> Icons.Default.MusicNote
        listOf("aberto", "abertos").any { n.contains(it) } -> Icons.Default.LiveTv
        listOf("document", "natureza").any { n.contains(it) } -> Icons.Default.Public
        else -> Icons.Default.Folder
    }
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvScreen(playlistId: String, onPlay: (LivePlayRequest) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: LiveTvViewModel = viewModel()
    LaunchedEffect(playlistId) { vm.bind(playlistId); CrashLog.step("TV ao vivo: abriu") }
    val nf = remember { NumberFormat.getIntegerInstance(Locale("pt", "BR")) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searchOpen) { if (searchOpen) { kotlinx.coroutines.delay(60); runCatching { searchFocus.requestFocus() } } }
    var pinFor by remember { mutableStateOf<String?>(null) }
    var lockTick by remember { mutableIntStateOf(0) }
    pinFor?.let { group ->
        PinDialog(
            title = "Categoria bloqueada",
            subtitle = "Digite o PIN para abrir \"$group\"",
            onSubmit = { pin -> if (AdultLock.unlock(context, pin)) { pinFor = null; lockTick++; vm.selectFilter(group); null } else AdultLock.pinError(context) },
            onDismiss = { pinFor = null },
        )
    }
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    val focusTarget = remember { FocusRequester() }
    val previewFocus = remember { FocusRequester() }
    val catFocus = remember { FocusRequester() }
    val catState = rememberLazyListState()
    val previewAllowed = remember { livePreviewAllowed(context) }
    val preview = remember { mutableStateOf<ExoPlayer?>(null) }
    var initialFocusDone by remember { mutableStateOf(false) }

    // volta do player / troca de lista: rola até o canal focado e devolve o foco
    LaunchedEffect(vm.listToken, vm.loading) {
        if (vm.loading) return@LaunchedEffect
        LiveSession.lastPlayedUrl?.let { u ->
            val j = vm.items.indexOfFirst { it.url == u }
            if (j >= 0) vm.setFocus(vm.items[j], j)
        }
        val i = vm.focusedIndex.coerceIn(0, (vm.items.size - 1).coerceAtLeast(0))
        if (vm.items.isNotEmpty()) {
            listState.scrollToItem((i - 3).coerceAtLeast(0))
            if (!initialFocusDone || LiveSession.lastPlayedUrl != null) {
                delay(60)
                safeRequestFocus(focusTarget)
                initialFocusDone = true
                LiveSession.lastPlayedUrl = null
            }
        }
    }
    // EPG das linhas visíveis + carregar mais ao chegar perto do fim
    LaunchedEffect(listState, vm.items) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .collect { idx ->
                val visible = idx.mapNotNull { vm.items.getOrNull(it) }
                vm.requestEpg(visible)
                if ((idx.lastOrNull() ?: 0) >= vm.items.size - 15) vm.loadMore()
            }
    }

    var qualityFor by remember { mutableStateOf<Triple<ChannelEntity, Int, List<ChannelEntity>>?>(null) }
    val scope = rememberCoroutineScope()

    fun play(c: ChannelEntity, index: Int) {
        preview.value?.let { it.stop(); it.clearMediaItems() }
        LiveSession.lastPlayedUrl = c.url
        onPlay(vm.playRequest(c, index))
    }

    qualityFor?.let { (c, index, vs) ->
        val labels = remember(vs) { LiveQuality.labels(vs.map { it.name }) }
        val current = remember(vs) {
            LiveQuality.pick(vs.map { it.name }, AppSettings.rememberedLiveQuality(playlistId, LiveQuality.parse(c.name).key), AppSettings.preferredLiveQuality)
        }
        VersionPickerDialog(
            title = LiveQuality.displayName(c.name),
            question = "Qual qualidade abrir?",
            options = labels,
            selected = current,
            extraLabel = if (vm.favorites[c.url] == true) "Remover dos favoritos" else "Adicionar aos favoritos",
            onExtra = { qualityFor = null; vm.toggleFavorite(c) },
            onPick = { i -> qualityFor = null; vm.rememberQuality(c, labels[i]); play(c, index) },
            onDismiss = { qualityFor = null },
        )
    }

    fun longPress(c: ChannelEntity, index: Int) {
        if (liveVariantTags(c, vm.scopeGroup()).isEmpty()) { vm.toggleFavorite(c); return }
        scope.launch {
            val vs = vm.variantsOf(c)
            if (vs.size > 1) qualityFor = Triple(c, index, vs) else vm.toggleFavorite(c)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF12082E), Color(0xFF06061A), Color(0xFF04121F))))
    ) {
        // brilhos suaves violeta/ciano atrás do vidro (mockup)
        Box(Modifier.size(420.dp).offset(x = (-140).dp, y = (-160).dp).background(Brush.radialGradient(listOf(Color(0x407C3AED), Color.Transparent)), CircleShape))
        Box(Modifier.size(380.dp).align(Alignment.BottomEnd).offset(x = 130.dp, y = 150.dp).background(Brush.radialGradient(listOf(Color(0x2E06B6D4), Color.Transparent)), CircleShape))

        val w = maxWidth
        val shortScreen = maxHeight < 480.dp
        val showPreview = w >= 600.dp
        val catWidth = when { w >= 1000.dp -> 205.dp; w >= 840.dp -> 185.dp; w >= 600.dp -> 158.dp; else -> 132.dp }
        val pad = if (shortScreen) 10.dp else 16.dp

        Column(Modifier.fillMaxSize().padding(horizontal = pad, vertical = if (shortScreen) 6.dp else 10.dp)) {
            // ---------- topo fino: logo, título, busca em pílula, relógio ----------
            Row(Modifier.fillMaxWidth().height(if (shortScreen) 46.dp else 56.dp), verticalAlignment = Alignment.CenterVertically) {
                LtGlassFocus(onClick = onBack, shape = CircleShape, modifier = Modifier.size(if (shortScreen) 38.dp else 44.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                LtLogo(compact = shortScreen)
                Spacer(Modifier.width(if (shortScreen) 12.dp else 26.dp))
                // sem navegação equivalente p/ Filmes/Séries nesta tela: título no espírito da aba ativa
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Brush.horizontalGradient(listOf(LtViolet.copy(alpha = 0.5f), LtPink.copy(alpha = 0.35f))))
                        .border(1.dp, Color(0x668B5CF6), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.LiveTv, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("TV AO VIVO", color = Color.White, fontSize = if (shortScreen) 13.sp else 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                if (searchOpen || vm.query.isNotBlank()) {
                    val searchInput = rememberTvTextInput()
                    OutlinedTextField(
                        value = vm.query,
                        onValueChange = vm::updateQuery,
                        readOnly = searchInput.readOnly,
                        placeholder = { Text(if (searchInput.isTv && !searchInput.editing) "Buscar canais... (OK para digitar)" else "Buscar canais...", color = HugoColors.TextDim, fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = HugoColors.TextMuted) },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { searchInput.editing = false; focusManager.moveFocus(FocusDirection.Down) }),
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LtPink, unfocusedBorderColor = LtBorder,
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedContainerColor = LtGlassPanel, unfocusedContainerColor = LtGlassPanel,
                        ),
                        modifier = Modifier.width(if (w >= 840.dp) 300.dp else 220.dp).heightIn(min = 44.dp).focusRequester(searchFocus).tvTextInput(searchInput),
                    )
                    Spacer(Modifier.width(8.dp))
                    LtGlassFocus(onClick = { vm.updateQuery(""); searchOpen = false }, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Close, "Fechar busca", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                } else {
                    LtGlassFocus(onClick = { searchOpen = true }, shape = RoundedCornerShape(999.dp), modifier = Modifier.width(if (w >= 840.dp) 280.dp else 200.dp).height(44.dp)) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Search, null, tint = HugoColors.TextMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(9.dp))
                            Text("Buscar canais...", color = HugoColors.TextMuted, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                Clock(compact = shortScreen)
            }

            Spacer(Modifier.height(if (shortScreen) 6.dp else 10.dp))

            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (shortScreen) 8.dp else 12.dp)) {
                // ---------- 1) categorias de vidro ----------
                Column(
                    Modifier.width(catWidth).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(LtGlassPanel)
                        .border(1.dp, LtBorder, RoundedCornerShape(16.dp)).padding(8.dp)
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LiveTv, null, tint = Color(0xFFA78BFA), modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("CATEGORIAS", color = HugoColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    }
                    LazyColumn(
                        state = catState,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .lazyFocusRestore(catState, catFocus) { liveCategoryLazyIndex(vm.filter, LiveFilters.FAV, LiveFilters.REC, LiveFilters.ALL, vm.categories.map { it.name }) },
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        fun catMod(f: String) = if (vm.filter == f) Modifier.focusRequester(catFocus) else Modifier
                        item(key = LiveFilters.FAV) { LiveCategoryRow(Icons.Default.Star, "Favoritos", vm.favCount, vm.filter == LiveFilters.FAV && vm.query.isBlank(), { vm.focusFilter(LiveFilters.FAV) }, catMod(LiveFilters.FAV), shortScreen) { vm.selectFilter(LiveFilters.FAV) } }
                        item(key = LiveFilters.REC) { LiveCategoryRow(Icons.Default.History, "Recentes", vm.recCount, vm.filter == LiveFilters.REC && vm.query.isBlank(), { vm.focusFilter(LiveFilters.REC) }, catMod(LiveFilters.REC), shortScreen) { vm.selectFilter(LiveFilters.REC) } }
                        item(key = LiveFilters.ALL) { LiveCategoryRow(Icons.Default.GridView, "Todos", vm.allCount, vm.filter == LiveFilters.ALL && vm.query.isBlank(), { vm.focusFilter(LiveFilters.ALL) }, catMod(LiveFilters.ALL), shortScreen) { vm.selectFilter(LiveFilters.ALL) } }
                        itemsIndexed(vm.categories, key = { i, c -> "g:$i:" + c.name }) { _, cat ->
                            val locked = lockTick >= 0 && AdultLock.isAdultCategory(cat.name) && AdultLock.isLocked(context)
                            if (locked) LiveCategoryRow(Icons.Default.Lock, cat.name, cat.count, false, { }, catMod(cat.name), shortScreen) { pinFor = cat.name }
                            else LiveCategoryRow(ltCategoryIcon(cat.name), cat.name, cat.count, vm.filter == cat.name && vm.query.isBlank(), { vm.focusFilter(cat.name) }, catMod(cat.name), shortScreen) { vm.selectFilter(cat.name) }
                        }
                    }
                    if (!shortScreen) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(LtGlass).border(1.dp, LtBorder, RoundedCornerShape(12.dp)).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Shield, null, tint = LtCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    LiveTvCache.playlistName?.takeIf { LiveTvCache.playlistId == playlistId } ?: "TV ao Vivo",
                                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text("${nf.format(vm.allCount)} canais", color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                            }
                            Box(Modifier.size(7.dp).clip(CircleShape).background(LtCyan))
                        }
                    }
                }

                // ---------- 2) canais ----------
                Column(
                    Modifier.weight(if (showPreview) 1f else 1.6f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(LtGlassPanel)
                        .border(1.dp, LtBorder, RoundedCornerShape(16.dp)).padding(10.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("CANAIS", color = Color.White, fontSize = if (shortScreen) 15.sp else 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, lineHeight = 20.sp)
                            Text(vm.playRequestTitle(), color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            if (vm.loading) "…" else "${nf.format(vm.total)} canais",
                            color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(LtGlass).border(1.dp, LtBorder, RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            vm.loading && vm.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = LtPink) }
                            vm.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    when {
                                        vm.query.isNotBlank() -> "Nenhum canal encontrado."
                                        vm.filter == LiveFilters.FAV -> "Sem favoritos ainda.\nSegure OK (ou MENU) num canal para favoritar."
                                        vm.filter == LiveFilters.REC -> "Os canais que você assistir aparecem aqui."
                                        else -> "Nenhum canal."
                                    },
                                    color = HugoColors.TextMuted, textAlign = TextAlign.Center,
                                )
                            }
                            else -> LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().lazyFocusRestore(listState, focusTarget) { vm.focusedIndex }.onPreviewKeyEvent { ev ->
                                    if (showPreview && vm.focused != null && liveDpadRight(ev.key.nativeKeyCode, ev.type == KeyEventType.KeyDown)) {
                                        safeRequestFocus(previewFocus)
                                    } else false
                                },
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                itemsIndexed(vm.items, key = { _, c -> c.id }) { index, c ->
                                    val mod = if (index == vm.focusedIndex) Modifier.focusRequester(focusTarget) else Modifier
                                    LiveChannelRow(
                                        number = index + 1,
                                        channel = c,
                                        now = vm.cachedEpg(c)?.now,
                                        compact = shortScreen,
                                        isFavorite = vm.favorites[c.url] == true,
                                        selected = vm.focused?.url == c.url,
                                        displayName = liveRowName(c, vm.scopeGroup()),
                                        qualityTags = liveVariantTags(c, vm.scopeGroup()),
                                        modifier = mod,
                                        onFocused = { vm.setFocus(c, index); CrashLog.step("TV ao vivo: canal ${index + 1}") },
                                        onClick = {
                                            if (!showPreview || vm.focused?.url == c.url) play(c, index) else vm.setFocus(c, index)
                                        },
                                        onToggleFavorite = { vm.toggleFavorite(c) },
                                        onLongOk = { longPress(c, index) },
                                    )
                                }
                            }
                        }
                    }
                }

                // ---------- 3) prévia + EPG ----------
                if (showPreview) PreviewPanel(
                    vm = vm,
                    previewAllowed = previewAllowed,
                    playerHolder = preview,
                    onWatch = { vm.focused?.let { play(it, vm.focusedIndex) } },
                    previewFocus = previewFocus,
                    onBackToList = { safeRequestFocus(focusTarget) },
                    compact = shortScreen || w < 840.dp,
                    modifier = Modifier.weight(1.5f).fillMaxHeight(),
                )
            }

            // ---------- rodapé de dicas ----------
            Row(
                Modifier.fillMaxWidth().height(if (shortScreen) 24.dp else 30.dp).padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                LtHint("OK", "Assistir")
                LtHint("←", "Voltar")
                LtHint("★", "Segurar OK")
                if (showPreview) LtHint("→", "Prévia")
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(6.dp).clip(CircleShape).background(LtViolet))
                Text("HUGO PLAYER", color = HugoColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LtHint(key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            key, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Brush.horizontalGradient(listOf(LtViolet.copy(alpha = 0.75f), LtPink.copy(alpha = 0.65f)))).padding(horizontal = 7.dp, vertical = 3.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun Clock(compact: Boolean) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val date = remember(now / 60_000) {
        java.text.SimpleDateFormat("EEE, dd 'de' MMM", Locale("pt", "BR")).format(java.util.Date(now)).replaceFirstChar { it.lowercase() }
    }
    Column(horizontalAlignment = Alignment.End) {
        Text(formatHm(now), color = Color.White, fontSize = if (compact) 20.sp else 26.sp, fontWeight = FontWeight.Light, lineHeight = if (compact) 20.sp else 26.sp)
        if (!compact) Text(date, color = HugoColors.TextMuted, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun LiveCategoryRow(icon: ImageVector, name: String, count: Int, selected: Boolean, onFocused: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    LtGlassFocus(
        onClick = onClick,
        onFocused = onFocused,
        selected = selected,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().height(if (compact) 40.dp else 46.dp),
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected || focused) Color.White else Color(0xFFC4B5FD), modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Text(name, color = Color.White, fontSize = if (compact) 13.sp else 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (selected || focused) Icon(Icons.Default.ChevronRight, null, tint = Color.White, modifier = Modifier.size(17.dp))
            else Text("$count", color = HugoColors.TextDim, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun LiveChannelRow(
    number: Int,
    channel: ChannelEntity,
    now: EpgProgram?,
    isFavorite: Boolean,
    selected: Boolean,
    modifier: Modifier,
    compact: Boolean = false,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    displayName: String = channel.name,
    qualityTags: List<String> = emptyList(),
    onLongOk: () -> Unit = onToggleFavorite,
) {
    var longPressed by remember { mutableStateOf(false) }
    LtGlassFocus(
        onClick = onClick,
        onFocused = onFocused,
        shape = RoundedCornerShape(13.dp),
        modifier = modifier.fillMaxWidth().height(if (compact) 52.dp else 62.dp)
            .then(if (selected) Modifier.border(1.dp, Color(0x668B5CF6), RoundedCornerShape(13.dp)) else Modifier)
            .onPreviewKeyEvent { ev ->
                val code = ev.key.nativeKeyCode
                val longOk = (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER) &&
                    ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 1
                val menu = (code == AndroidKeyEvent.KEYCODE_MENU || code == AndroidKeyEvent.KEYCODE_BOOKMARK) && ev.type == KeyEventType.KeyUp
                val ok = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER
                when {
                    longOk -> { longPressed = true; onLongOk(); true }
                    menu -> { onToggleFavorite(); true }
                    ok && ev.type == KeyEventType.KeyUp && longPressed -> { longPressed = false; true }
                    ok && ev.nativeKeyEvent.repeatCount > 0 -> true
                    else -> false
                }
            },
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$number", color = if (focused) Color.White else HugoColors.TextMuted, fontSize = 13.sp,
                fontWeight = FontWeight.Light, textAlign = TextAlign.End, modifier = Modifier.width(36.dp),
            )
            Spacer(Modifier.width(10.dp))
            ChannelLogo(channel.logo, channel.name, size = if (compact) 38.dp else 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(displayName, color = Color.White, fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    qualityTags.forEach { t ->
                        Text(
                            t, color = if (focused) Color.White else HugoColors.TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier.padding(start = 5.dp).border(1.dp, if (focused) Color(0x99FFFFFF) else Color(0x33FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                        )
                    }
                }
                if (now != null) {
                    Text(now.title, color = if (focused) Color(0xFFF5D0FE) else HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    LtGradientProgress(now.progress(), Modifier.fillMaxWidth(0.65f))
                }
            }
            Spacer(Modifier.width(8.dp))
            if (focused) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0x40FFFFFF)).border(1.dp, Color(0x99FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
                        }
                        if (isFavorite) {
                            Spacer(Modifier.width(5.dp))
                            Icon(Icons.Default.Star, "Favorito", tint = Color(0xFFFACC15), modifier = Modifier.size(17.dp))
                        }
                    }
                    Text("● AO VIVO", color = Color(0xFFFDA4AF), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
                }
            } else {
                if (isFavorite) Icon(Icons.Default.Star, "Favorito", tint = Color(0xFFFACC15), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(7.dp).clip(CircleShape).background(LtCyan))
            }
        }
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PreviewPanel(
    vm: LiveTvViewModel,
    previewAllowed: Boolean,
    playerHolder: MutableState<ExoPlayer?>,
    onWatch: () -> Unit,
    previewFocus: FocusRequester,
    onBackToList: () -> Boolean,
    modifier: Modifier,
    compact: Boolean = false,
) {
    val c = vm.focused
    var videoHeight by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    val guideFocus = remember { FocusRequester() }
    val guideScope = rememberCoroutineScope()
    var backDown by remember { mutableStateOf(false) }
    LaunchedEffect(c?.url) { showGuide = false }
    BoxWithConstraints(modifier.onPreviewKeyEvent { ev ->
        if (ev.key.nativeKeyCode != AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
        when (ev.type) {
            KeyEventType.KeyDown -> { backDown = onBackToList(); backDown }
            KeyEventType.KeyUp -> { val h = backDown; backDown = false; h }
            else -> false
        }
    }) {
        val gap = if (compact) 7.dp else 10.dp
        // reserva p/ AGORA + A SEGUIR + botões; o vídeo 16:9 encolhe (cortando) se a tela for baixa
        val reserve = if (compact) 192.dp else 220.dp
        val panelW = maxWidth
        val fullVideoH = panelW * 9f / 16f
        val videoH = minOf(fullVideoH, (maxHeight - reserve).coerceAtLeast(96.dp))
        Column(Modifier.fillMaxSize()) {
            val previewSrc = remember { MutableInteractionSource() }
            val previewFocused by previewSrc.collectIsFocusedAsState()
            LaunchedEffect(previewFocused) { if (previewFocused) CrashLog.step("TV ao vivo: foco na prévia (vídeo=${previewAllowed})") }
            Box(
                Modifier.fillMaxWidth().height(videoH)
                    .clip(RoundedCornerShape(16.dp)).background(Color.Black)
                    .border(if (previewFocused) 2.dp else 1.dp, if (previewFocused) Color.White else LtBorder, RoundedCornerShape(16.dp))
                    .focusRequester(previewFocus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) onBackToList() else false
                    }
                    .clickable(interactionSource = previewSrc, indication = null, enabled = c != null) { onWatch() },
                contentAlignment = Alignment.Center,
            ) {
                if (previewAllowed && c != null) {
                    Box(Modifier.requiredSize(panelW, fullVideoH).focusProperties { canFocus = false }) {
                        LivePreview(c.url, playerHolder, onVideoHeight = { videoHeight = it }, onPlaying = { playing = it })
                    }
                } else if (c != null) {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1E1040), Color(0xFF081426)))), contentAlignment = Alignment.Center) {
                        ChannelLogo(c.logo, c.name, size = if (compact) 72.dp else 104.dp)
                    }
                } else {
                    Icon(Icons.Default.LiveTv, null, tint = HugoColors.TextDim, modifier = Modifier.size(52.dp))
                }
                if (c != null) {
                    Row(
                        Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xB3000000)).padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                        Spacer(Modifier.width(6.dp))
                        Text("AO VIVO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                    val chips = qualityChips(c, videoHeight, playing)
                    if (chips.isNotEmpty()) {
                        Row(
                            Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(chips.joinToString(" · "), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.SignalCellularAlt, null, tint = LtCyan, modifier = Modifier.size(14.dp))
                        }
                    }
                    if (previewAllowed) {
                        Row(
                            Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.VolumeOff, null, tint = HugoColors.TextMuted, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Prévia", color = HugoColors.TextMuted, fontSize = 10.sp)
                        }
                    }
                    if (previewFocused) {
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(999.dp)).background(LtGradient).padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("OK tela cheia", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            LaunchedEffect(c?.url) { videoHeight = 0; playing = null }
            Spacer(Modifier.height(gap))
            if (c == null) {
                Text("Escolha um canal", color = HugoColors.TextMuted)
                return@Column
            }
            val nowMs = System.currentTimeMillis()
            val nn = vm.cachedEpg(c)
            val programs = remember(vm.guide, nn) { epgDisplayList(vm.guide, listOfNotNull(nn?.now, nn?.next), nowMs) }
            val nowProg = nn?.now ?: programs.firstOrNull { it.isLive(nowMs) }
            val nextProg = nn?.next ?: programs.firstOrNull { it.start > nowMs }
            val fav = vm.favorites[c.url] == true

            if (showGuide) {
                // guia completo (mesma lista de antes), no lugar do AGORA/A SEGUIR
                if (programs.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LtGlassPanel).border(1.dp, LtBorder, RoundedCornerShape(14.dp)).padding(14.dp)) {
                        Text("Sem programação (EPG) para este canal.", color = HugoColors.TextDim, fontSize = 12.sp)
                    }
                } else {
                    val epgState = rememberLazyListState()
                    LaunchedEffect(c.url) { epgState.scrollToItem(0) }
                    LazyColumn(
                        state = epgState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(programs, key = { i, p -> "$i:${p.start}" }) { i, p ->
                            EpgCard(p, live = p.isLive(nowMs), compact = compact, modifier = if (i == 0) Modifier.focusRequester(guideFocus) else Modifier)
                        }
                    }
                }
            } else {
                // ---------- AGORA ----------
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LtGlassPanel)
                        .border(1.dp, LtBorder, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(
                                "AGORA", color = Color(0xFFC4B5FD), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x407C3AED)).padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                            Text(
                                nowProg?.let { formatHm(it.start) } ?: formatHm(nowMs),
                                color = Color.White, fontSize = if (compact) 21.sp else 27.sp, fontWeight = FontWeight.Light, maxLines = 1,
                                lineHeight = if (compact) 23.sp else 29.sp,
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                nowProg?.title ?: c.name, color = Color.White,
                                fontSize = if (compact) 16.sp else 20.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                nowProg?.desc?.takeIf { it.isNotBlank() }
                                    ?: if (nowProg == null) "Sem programação (EPG) para este canal." else "${vm.focusedIndex + 1} · ${c.name}",
                                color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (fav) {
                            Icon(Icons.Default.Star, "Favorito", tint = Color(0xFFFACC15), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ChannelLogo(c.logo, c.name, size = 30.dp)
                            Text("${vm.focusedIndex + 1}", color = HugoColors.TextDim, fontSize = 9.sp, maxLines = 1)
                        }
                    }
                    if (nowProg != null) {
                        Spacer(Modifier.height(5.dp))
                        LtGradientProgress(nowProg.progress(), Modifier.fillMaxWidth(), thumb = true)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatHm(nowProg.start), color = HugoColors.TextMuted, fontSize = 10.sp)
                            Text(formatHm(nowProg.stop), color = HugoColors.TextMuted, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(gap))
                // ---------- A SEGUIR ----------
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LtGlassPanel)
                        .border(1.dp, LtBorder, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Schedule, null, tint = LtCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("A SEGUIR", color = LtCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text(nextProg?.let { formatHm(it.start) } ?: "--:--", color = Color.White, fontSize = if (compact) 15.sp else 17.sp, fontWeight = FontWeight.Light, maxLines = 1)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(nextProg?.title ?: "Sem próximo programa no guia", color = Color.White, fontSize = if (compact) 13.sp else 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        nextProg?.desc?.takeIf { it.isNotBlank() }?.let {
                            Text(it, color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = HugoColors.TextDim, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(gap))
            // ---------- ações ----------
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                LtGlassButton(Icons.Default.PlayArrow, "Assistir", primary = true, modifier = Modifier.weight(1.25f), height = if (compact) 40.dp else 46.dp, onClick = onWatch)
                LtGlassButton(
                    if (fav) Icons.Default.Star else Icons.Default.StarBorder,
                    if (fav) "Favoritado" else "Favoritar",
                    modifier = Modifier.weight(1f),
                    iconTint = if (fav) Color(0xFFFACC15) else Color.White,
                    height = if (compact) 40.dp else 46.dp,
                    onClick = { vm.toggleFavorite(c) },
                )
                LtGlassButton(
                    Icons.Default.CalendarToday, if (showGuide) "Agora" else "Guia",
                    modifier = Modifier.weight(0.85f), height = if (compact) 40.dp else 46.dp,
                    onClick = {
                        showGuide = !showGuide
                        if (showGuide) guideScope.launch { delay(90); runCatching { guideFocus.requestFocus() } }
                    },
                )
            }
        }
    }
}

@Composable
private fun EpgCard(p: EpgProgram, live: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
    LtGlassFocus(
        onClick = {},
        onFocused = { CrashLog.step("TV ao vivo: guia") },
        selected = live,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) { focused ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 7.dp else 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (live) {
                    Text(
                        "AGORA", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0x66FFFFFF)).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Text("${formatHm(p.start)} – ${formatHm(p.stop)}", color = if (live || focused) Color.White else Color(0xFFC4B5FD), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(9.dp))
                Text(p.title, color = Color.White, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (live) {
                Spacer(Modifier.height(5.dp))
                LtGradientProgress(p.progress(), Modifier.fillMaxWidth())
            }
            p.desc?.let {
                Spacer(Modifier.height(3.dp))
                Text(it, color = if (live || focused) Color(0xFFE9D5FF) else HugoColors.TextMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Chip(text: String, muted: Boolean = false) {
    Text(
        text, color = if (muted) HugoColors.TextMuted else Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 150.dp).clip(RoundedCornerShape(999.dp)).background(LtGlass)
            .border(1.dp, if (muted) LtBorder else Color(0x668B5CF6), RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}


/**
 * Prévia muda do canal focado (TextureView: sem "buraco" de SurfaceView, nada de fantasma no Fire TV).
 * Começa após uma pausa no foco, para ao sair do app (ON_STOP) e volta no ON_START.
 */
@OptIn(UnstableApi::class)
@Composable
private fun LivePreview(url: String, holder: MutableState<ExoPlayer?>, onVideoHeight: (Int) -> Unit, onPlaying: (String?) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val player = remember {
        HugoPlayerFactory.create(context, playerUserAgent(context), lowLatencyPreview = true, decoderFallback = true).apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_OFF
            // prévia leve: no HLS pega a variante menor
            trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 720).build()
        }
    }
    var foreground by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    // mesmas tentativas do player (.m3u8 <-> .ts, lembrando o formato que funcionou no servidor)
    val attempts = remember(url) { liveAttempts(url) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    val cur = attempts.getOrNull(attempt) ?: LiveAttempt(url, false)

    val playingCb by rememberUpdatedState(onPlaying)
    val heightCb by rememberUpdatedState(onVideoHeight)
    DisposableEffect(player) {
        holder.value = player
        onDispose {
            if (holder.value === player) holder.value = null
            player.release()
        }
    }
    // ouvinte refeito a cada canal: antes ficava preso às tentativas do 1º canal e o fallback não rodava nos outros
    DisposableEffect(player, attempts) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare(); return
                }
                // qualquer erro: tenta a outra variante (.ts <-> .m3u8) antes de mostrar "indisponível"
                if (attempt + 1 < attempts.size) { attempt++; return }
                failed = true; loading = false
            }
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    failed = false
                    attempts.getOrNull(attempt)?.let { a -> LiveFormatMemory.remember(a.url); playingCb(playingFormat(a.url, a.forceHls)) }
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) { heightCb(videoSize.height) }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> { foreground = false; player.stop(); player.clearMediaItems() }
                Lifecycle.Event.ON_START -> foreground = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(cur, foreground) {
        playingCb(null)
        CrashLog.step("TV ao vivo: prévia tocando")
        player.stop()
        player.clearMediaItems()
        failed = false
        if (!foreground) return@LaunchedEffect
        delay(if (attempt == 0) 700 else 200)
        loading = true
        player.setMediaItem(HugoPlayerFactory.mediaItem(cur.url, forceHls = cur.forceHls))
        player.prepare()
        player.playWhenReady = true
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            // a View do vídeo fica fora da navegação por foco (Fire TV / Android TV)
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    val tv = TextureView(ctx).apply { isFocusable = false; isFocusableInTouchMode = false }
                    addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    player.setVideoTextureView(tv)
                }
            },
            onRelease = { fl -> (fl.getChildAt(0) as? TextureView)?.let { runCatching { player.clearVideoTextureView(it) } } },
            modifier = Modifier.fillMaxSize().focusProperties { canFocus = false },
        )
        when {
            failed -> Text("Prévia indisponível", color = HugoColors.TextMuted, fontSize = 12.sp, modifier = Modifier.background(Color.Black).padding(8.dp))
            loading -> CircularProgressIndicator(color = HugoColors.Accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
    }
}

/** Pede foco sem derrubar o app se o alvo ainda não estiver na tela (FocusRequester não ligado). */
private fun safeRequestFocus(r: FocusRequester): Boolean = runCatching { r.requestFocus() }.isSuccess
