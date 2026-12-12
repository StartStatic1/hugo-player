package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import androidx.compose.runtime.rememberCoroutineScope

import com.hugo.player.data.MovieDedup

import com.hugo.player.ui.components.tvTextInput
import com.hugo.player.ui.components.rememberTvTextInput
import com.hugo.player.ui.components.SearchInputDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hugo.player.data.AdultLock
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.WatchHistory
import com.hugo.player.data.db.CategoryEntity
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.ui.components.ChannelLogo
import com.hugo.player.ui.components.CategoryRow
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoBreadcrumb
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoFocusGradient
import com.hugo.player.ui.components.HugoIconButton
import com.hugo.player.ui.components.HugoMark
import com.hugo.player.ui.components.HugoWordmark
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

enum class BrowseType(val dbType: String, val title: String, val unit: String, val unitSingular: String, val accent: Color, val icon: ImageVector) {
    LIVE("live", "TV ao Vivo", "canais", "canal", Color(0xFF8B5CF6), Icons.Default.LiveTv),
    MOVIES("movie", "Filmes", "filmes", "filme", Color(0xFFEC4899), Icons.Default.Movie),
    SERIES("series", "Séries", "séries", "série", Color(0xFF06B6D4), Icons.Default.VideoLibrary),
}

data class BrowseItem(
    val key: String,
    val title: String,
    val image: String?,
    val subtitle: String?,
    val url: String?,
    val seriesName: String? = null,
    val channel: ChannelEntity? = null,
    /** Filme com outras versões (Dublado / Legendado / 4K / cópia): ao abrir, pergunta qual. */
    val hasVersions: Boolean = false,
)

class BrowseViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = CatalogRepository.get(app)
    private var playlistId = ""
    private var type = BrowseType.LIVE
    private var bound = false

    var categories by mutableStateOf<List<CategoryEntity>>(emptyList()); private set
    var allCount by mutableIntStateOf(0); private set
    var selectedGroup by mutableStateOf<String?>(null); private set
    var query by mutableStateOf(""); private set
    var items by mutableStateOf<List<BrowseItem>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    var initialLoading by mutableStateOf(true); private set
    var loadingMore by mutableStateOf(false); private set
    var resetToken by mutableIntStateOf(0); private set

    private var page = 0
    private var hasMore = true
    private var generation = 0
    private var loadJob: Job? = null
    private var searchJob: Job? = null

    fun bind(playlistId: String, type: BrowseType) {
        if (bound && this.playlistId == playlistId && this.type == type) return
        bound = true
        this.playlistId = playlistId
        this.type = type
        viewModelScope.launch {
            categories = repo.getCategoriesMerged(playlistId, type.dbType)
            allCount = when (type) {
                BrowseType.SERIES -> repo.seriesCount(playlistId, null, null)
                BrowseType.MOVIES -> repo.mergedMovieCount(playlistId)
                else -> repo.mergedLiveCount(playlistId)
            }
        }
        reload()
        // Home abre no 1º lote: se filmes/séries ainda estão sincronizando, recarrega sozinho
        viewModelScope.launch {
            repo.catalogVersion.collect {
                if (bound && (items.isEmpty() || playlistId in repo.syncing.value)) {
                    categories = repo.getCategoriesMerged(playlistId, type.dbType)
                    allCount = when (type) {
                        BrowseType.SERIES -> repo.seriesCount(playlistId, null, null)
                        BrowseType.MOVIES -> repo.mergedMovieCount(playlistId)
                        else -> repo.mergedLiveCount(playlistId)
                    }
                    if (items.isEmpty()) reload()
                }
            }
        }
    }

    /** Recarrega a grade (estado vazio/sem itens: botão "Tentar de novo"). */
    fun retry() { reload() }

    fun selectGroup(group: String?) {
        if (group == selectedGroup) return
        selectedGroup = group
        reload()
    }

    fun updateQuery(q: String) {
        // a pilula de busca ja faz debounce com estado local: aqui recarrega na hora,
        // sem recompor a tela inteira a cada tecla (era o travamento/ANR ao pesquisar)
        if (q == query) return
        query = q
        searchJob?.cancel()
        reload()
    }

    private fun reload() {
        loadJob?.cancel()
        val gen = ++generation
        val groupSnap = selectedGroup
        val querySnap = query
        page = 0
        hasMore = true
        initialLoading = true
        loadingMore = false
        loadJob = viewModelScope.launch {
            // pagina e contagem em paralelo (a contagem varre a lista toda e nao
            // pode segurar os primeiros resultados nem a digitacao)
            val (first, count) = coroutineScope {
                val countDeferred = async {
                    if (type == BrowseType.SERIES) repo.seriesCount(playlistId, groupSnap, querySnap)
                    else repo.countFiltered(playlistId, type.dbType, groupSnap, querySnap)
                }
                fetch(0, groupSnap, querySnap) to countDeferred.await()
            }
            if (gen != generation) return@launch
            items = first
            hasMore = first.size >= CatalogRepository.PAGE_SIZE
            initialLoading = false
            total = count
            resetToken++
        }
    }

    fun loadMore() {
        if (!hasMore || loadingMore || initialLoading) return
        val gen = generation
        loadingMore = true
        viewModelScope.launch {
            val next = fetch(page + 1, selectedGroup, query)
            if (gen != generation) return@launch
            page++
            items = items + next
            hasMore = next.size >= CatalogRepository.PAGE_SIZE
            loadingMore = false
        }
    }

    private suspend fun fetch(p: Int, group: String?, q: String): List<BrowseItem> = when (type) {
        BrowseType.SERIES -> {
            val list = repo.seriesPage(playlistId, group, q, p)
            // dublada + legendada viram um card só (a escolha fica na tela da série)
            val twins = runCatching { repo.seriesTwinsForDubs(playlistId, list.map { it.seriesName }) }.getOrDefault(emptyMap())
            list.map {
                BrowseItem(key = "s:" + it.seriesName, title = it.seriesName, image = it.logo, subtitle = if (twins.containsKey(it.seriesName)) "Dublado · Legendado" else null, url = null, seriesName = it.seriesName)
            }
        }
        BrowseType.MOVIES -> {
            // repetidos já saem juntos do banco (1 card por filme); as versões ficam nos selos do card
            repo.page(playlistId, type.dbType, group, q, p).map {
                val tags = if (group == null) it.variantTagsAll else it.variantTags
                val info = MovieDedup.parse(it.name, it.group)
                BrowseItem(
                    key = "c:${it.id}", title = MovieDedup.displayTitle(it.name), image = it.logo,
                    subtitle = tags ?: if (info.legendado) "Legendado" else null,
                    url = it.url, channel = it, hasVersions = tags != null,
                )
            }
        }
        else -> repo.page(playlistId, type.dbType, group, q, p).map {
            BrowseItem(key = "c:${it.id}", title = liveRowName(it, group), image = it.logo, subtitle = null, url = it.url, channel = it)
        }
    }

    /** Versões do filme (mesma ordem dos rótulos). */
    suspend fun versionsOf(c: ChannelEntity): List<ChannelEntity> = repo.variantsOf(c, selectedGroup)
}

@Composable
fun BrowseScreen(
    playlistId: String,
    type: BrowseType,
    onPlay: (url: String, title: String) -> Unit,
    onOpenSeries: (seriesName: String) -> Unit,
    onOpenMovie: (ChannelEntity) -> Unit,
    onBack: () -> Unit,
) {
    val vm: BrowseViewModel = viewModel()
    LaunchedEffect(playlistId, type) { vm.bind(playlistId, type) }

    val gridState = rememberLazyGridState()
    val catState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val gridFocus = remember { FocusRequester() }
    var handledReset by rememberSaveable { mutableIntStateOf(-1) }
    val nf = remember { NumberFormat.getIntegerInstance(Locale("pt", "BR")) }
    // filme com várias versões: pergunta Dublado / Legendado / 4K… antes de abrir
    var versionChoice by remember { mutableStateOf<Pair<BrowseItem, List<ChannelEntity>>?>(null) }
    val scope = rememberCoroutineScope()
    // categoria adulta bloqueada: pede o PIN (uma vez por sessão)
    val context = androidx.compose.ui.platform.LocalContext.current
    var pinFor by remember { mutableStateOf<String?>(null) }
    var lockTick by remember { mutableIntStateOf(0) }
    pinFor?.let { group ->
        PinDialog(
            title = "Categoria bloqueada",
            subtitle = "Digite o PIN para abrir \"$group\"",
            onSubmit = { pin -> if (AdultLock.unlock(context, pin)) { pinFor = null; lockTick++; vm.selectGroup(group); null } else AdultLock.pinError(context) },
            onDismiss = { pinFor = null },
        )
    }
    versionChoice?.let { (item, versions) ->
        val labels = remember(versions) { MovieDedup.versionLabels(versions.map { it.name to it.group }) }
        VersionPickerDialog(
            title = item.title,
            question = "Como quer assistir?",
            options = labels,
            onPick = { i -> versionChoice = null; versions.getOrNull(i)?.let(onOpenMovie) },
            onDismiss = { versionChoice = null },
        )
    }

    LaunchedEffect(vm.resetToken) {
        if (handledReset != -1 && handledReset != vm.resetToken) gridState.scrollToItem(0)
        handledReset = vm.resetToken
    }
    LaunchedEffect(gridState) {
        snapshotFlow {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last to gridState.layoutInfo.totalItemsCount
        }.collect { (last, count) -> if (count > 0 && last >= count - 24) vm.loadMore() }
    }

    Column(Modifier.fillMaxSize().hugoBackdrop()) {
        // Topo no estilo do mockup: logo pequena + breadcrumb, título grande e busca em pílula de vidro
        Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            HugoIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", onClick = onBack)
            Spacer(Modifier.width(16.dp))
            HugoMark(size = 40.dp)
            Spacer(Modifier.width(11.dp))
            HugoWordmark(fontSize = 16.sp, showUnderline = false)
            Spacer(Modifier.width(20.dp))
            Box(Modifier.width(1.dp).height(36.dp).background(Color.White.copy(alpha = 0.14f)))
            Spacer(Modifier.width(20.dp))
            Column {
                HugoBreadcrumb(listOf("Início", type.title))
                Text(
                    if (vm.initialLoading) "Carregando..." else if (vm.total == 1) "1 ${type.unitSingular}" else "${nf.format(vm.total)} ${type.unit}",
                    color = HugoColors.TextMuted, fontSize = 12.sp,
                )
            }
            Spacer(Modifier.width(24.dp))
            BrowseSearchPill(vm, type, focusManager, gridFocus)
        }

        // Grade densa: colunas calculadas pela largura que sobra depois das
        // categorias (capa-alvo ~94dp) — 5–6 no celular deitado, mais na TV.
        // A coluna de categorias encolhe fora da TV para sobrar grade.
        BoxWithConstraints(Modifier.fillMaxSize().padding(start = 20.dp, end = 8.dp, bottom = 16.dp)) {
            val catW = when {
                maxWidth >= 1100.dp -> 242.dp
                maxWidth >= 680.dp -> 212.dp
                else -> 176.dp
            }
            val gridSpacing = 10.dp
            val gridAvail = (maxWidth - catW).value - 14f - 12f // padding da grade
            val columns = ((gridAvail + gridSpacing.value) / (94f + gridSpacing.value))
                .toInt().coerceIn(2, 12)
            Row(Modifier.fillMaxSize()) {
            LazyColumn(
                state = catState,
                modifier = Modifier.width(catW).fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    .background(HugoColors.Glass)
                    .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(18.dp)),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                item(key = "__all") { CategoryRow("Todos", vm.allCount.takeIf { it > 0 }, vm.selectedGroup == null, type.accent) { vm.selectGroup(null) } }
                items(vm.categories, key = { it.name }) { cat ->
                    val locked = lockTick >= 0 && AdultLock.isAdultCategory(cat.name) && AdultLock.isLocked(context)
                    CategoryRow((if (locked) "🔒 " else "") + cat.name, cat.count.takeIf { type != BrowseType.SERIES }, vm.selectedGroup == cat.name, type.accent) {
                        if (locked) pinFor = cat.name else vm.selectGroup(cat.name)
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    vm.initialLoading && vm.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = HugoColors.Pink) }
                    vm.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                when {
                                    vm.query.isNotBlank() -> "Nada encontrado para \"${vm.query.trim()}\"."
                                    vm.selectedGroup != null -> "Nenhum item nesta categoria."
                                    else -> "Nenhum item nesta lista ainda."
                                },
                                color = HugoColors.TextMuted, fontSize = 15.sp,
                            )
                            Spacer(Modifier.height(14.dp))
                            FocusSurface(
                                onClick = { when { vm.query.isNotBlank() -> vm.updateQuery(""); vm.selectedGroup != null -> vm.selectGroup(null); else -> vm.retry() } },
                                modifier = Modifier.height(44.dp),
                                color = HugoColors.Accent, focusedColor = HugoColors.Accent,
                                focusBorderWidth = 2.dp, focusBorderColor = Color.White, focusScale = 1.03f,
                                shape = RoundedCornerShape(50),
                            ) { _ ->
                                Box(Modifier.fillMaxHeight().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        when { vm.query.isNotBlank() -> "Limpar busca"; vm.selectedGroup != null -> "Ver todos"; else -> "Tentar de novo" },
                                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        contentPadding = PaddingValues(start = 14.dp, end = 12.dp, top = 4.dp, bottom = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(vm.items, key = { _, it -> it.key }) { index, item ->
                            val mod = if (index == 0) Modifier.focusRequester(gridFocus) else Modifier
                            val click = {
                                when {
                                    item.seriesName != null -> onOpenSeries(item.seriesName)
                                    type == BrowseType.MOVIES && item.channel != null && item.hasVersions -> scope.launch {
                                        val c = item.channel
                                        val vs = runCatching { vm.versionsOf(c) }.getOrDefault(listOf(c))
                                        // todas iguais (cópia repetida): abre direto
                                        val distinct = vs.map { MovieDedup.versionLabel(it.name, it.group) }.distinct()
                                        if (vs.size > 1 && distinct.size > 1) versionChoice = item to vs else onOpenMovie(c)
                                    }
                                    type == BrowseType.MOVIES && item.channel != null -> onOpenMovie(item.channel)
                                    else -> item.url?.let { onPlay(it, item.title) }
                                }
                                Unit
                            }
                            if (type == BrowseType.LIVE) LiveCard(item, playlistId, mod, click)
                            else CompactPosterCard(item = item, icon = type.icon, modifier = mod, onClick = click)
                        }
                        if (vm.loadingMore) item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), color = HugoColors.Pink, strokeWidth = 3.dp) }
                        }
                    }
                }
            }
            } // Row
        } // BoxWithConstraints
    }
}

/**
 * Pilula de busca com texto LOCAL + debounce: digitar nao recompoe a tela
 * inteira (grade de capas + categorias) a cada tecla — era isso que travava
 * a pesquisa (ANR) em lista grande. O ViewModel so recebe o texto parado.
 */
@Composable
private fun RowScope.BrowseSearchPill(vm: BrowseViewModel, type: BrowseType, focusManager: androidx.compose.ui.focus.FocusManager, gridFocus: FocusRequester) {
    var text by rememberSaveable { mutableStateOf(vm.query) }
    LaunchedEffect(text) {
        if (text == vm.query) return@LaunchedEffect
        delay(300)
        vm.updateQuery(text)
    }
    // limpeza vinda de fora (botao "Limpar busca" do estado vazio)
    LaunchedEffect(vm.query) { if (vm.query.isEmpty() && text.isNotEmpty()) text = "" }
    val searchInput = rememberTvTextInput()
    if (!searchInput.isTv) {
        // Celular: a pílula é só botão — tocar abre o popup de busca. Campo
        // editável embutido nesta tela (grade pesada) congelava ao focar/abrir
        // o teclado (ANR, app fechava sem o teclado subir).
        var searchOpen by remember { mutableStateOf(false) }
        Row(
            Modifier.weight(1f).widthIn(max = 540.dp).height(50.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.035f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { searchOpen = true }
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, null, tint = HugoColors.TextMuted)
            Text(
                text.ifEmpty { "Buscar em ${type.title}" },
                color = if (text.isEmpty()) HugoColors.TextDim else Color.White,
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp, end = 4.dp),
            )
            if (text.isNotEmpty()) IconButton(onClick = { text = ""; vm.updateQuery("") }) {
                Icon(Icons.Default.Clear, "Limpar busca", tint = HugoColors.TextMuted)
            }
        }
        if (searchOpen) SearchInputDialog(
            title = "Buscar em ${type.title}",
            hint = "Buscar em ${type.title}",
            text = text,
            onChange = { text = it },
            onSearch = {
                vm.updateQuery(text); searchOpen = false
                focusManager.clearFocus(); runCatching { gridFocus.requestFocus() }
            },
            onClear = { text = ""; vm.updateQuery("") },
            onDismiss = { vm.updateQuery(text); searchOpen = false },
        )
    } else OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        readOnly = searchInput.readOnly,
        placeholder = { Text("Buscar em ${type.title}", color = HugoColors.TextDim, fontSize = 14.sp) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = HugoColors.TextMuted) },
        trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { text = ""; vm.updateQuery("") }) { Icon(Icons.Default.Clear, "Limpar busca", tint = HugoColors.TextMuted) } },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { vm.updateQuery(text); focusManager.clearFocus(); runCatching { gridFocus.requestFocus() } }),
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedBorderColor = HugoColors.Pink, unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
            focusedContainerColor = Color.White.copy(alpha = 0.05f),
            unfocusedContainerColor = Color.White.copy(alpha = 0.035f),
            cursorColor = HugoColors.Pink,
        ),
        modifier = Modifier.weight(1f).widthIn(max = 540.dp).heightIn(min = 50.dp).tvTextInput(searchInput)
    )
}

/**
 * Card compacto da grade densa (filmes/séries): capa 2:3 menor, título em
 * até 2 linhas com reticências (altura fixa p/ a fileira não desalinhar) e
 * foco do D-pad bem visível — anel branco de 3dp desenhado POR CIMA da capa
 * (a borda do FocusSurface fica atrás da imagem) + gradiente violeta→rosa.
 */
@Composable
private fun CompactPosterCard(item: BrowseItem, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    // capa vazia/quebrada: placeholder com ícone + título UMA vez (dentro da capa);
    // o título de baixo some nesse caso para não duplicar
    var imageFailed by remember(item.key, item.image) { mutableStateOf(item.image.isNullOrBlank()) }
    FocusSurface(
        onClick = onClick, modifier = modifier,
        shape = shape, focusScale = 1.05f, focusBorderWidth = 3.dp,
        focusedGradient = HugoFocusGradient,
    ) { focused ->
        Box {
            Column {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Color(0xFF0F1220)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (imageFailed) {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(icon, null, tint = HugoColors.Accent.copy(alpha = 0.65f), modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(7.dp))
                            Text(
                                item.title, color = if (focused) Color.White else Color(0xFFC9D2E6),
                                fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 4, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    } else {
                        SubcomposeAsyncImage(
                            model = ImageRequest.Builder(context).data(item.image).crossfade(true).size(300, 450).build(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                            error = { SideEffect { imageFailed = true } },
                        )
                    }
                }
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    if (imageFailed) {
                        // mantém a altura da fileira (2 linhas) sem repetir o título
                        Spacer(Modifier.height(30.dp))
                    } else {
                        Text(
                            item.title, color = if (focused) Color.White else Color(0xFFE6EAF4),
                            fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
                            maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    item.subtitle?.let {
                        Text(
                            it, color = if (focused) Color.White.copy(alpha = 0.85f) else HugoColors.TextMuted,
                            fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (focused) {
                Box(Modifier.matchParentSize().border(3.dp, Color.White, shape))
            }
        }
    }
}

@Composable
private fun LiveCard(item: BrowseItem, playlistId: String, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val favKey = remember(item.url) { WatchHistory.contentKey(playlistId, item.url ?: "") }
    var isFav by remember { mutableStateOf(WatchHistory.isFavorite(context, favKey)) }

    val shape = RoundedCornerShape(12.dp)
    FocusSurface(
        onClick = onClick, modifier = modifier,
        shape = shape, focusScale = 1.05f, focusBorderWidth = 3.dp,
        focusedGradient = HugoFocusGradient,
    ) { focused ->
        Box {
            Column {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0xFF0F1220)).padding(8.dp), contentAlignment = Alignment.Center) {
                    ChannelLogo(item.image, item.title, size = 96.dp, modifier = Modifier.fillMaxSize())
                }
                Text(
                    item.title, color = if (focused) Color.White else Color(0xFFE6EAF4),
                    fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (focused) {
                Box(Modifier.matchParentSize().border(3.dp, Color.White, shape))
            }
            IconButton(
                onClick = {
                    isFav = WatchHistory.toggleFavorite(context, favKey)
                    if (isFav) WatchHistory.saveFavoriteMeta(context, favKey, item.title, item.url ?: "", item.image, playlistId)
                },
                modifier = Modifier.align(Alignment.TopEnd).size(32.dp),
            ) {
                Icon(if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favoritar", tint = if (isFav) Color(0xFFEC4899) else Color.White.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
            }
        }
    }
}
