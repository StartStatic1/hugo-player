package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import com.hugo.player.ui.components.tvTextInput
import com.hugo.player.ui.components.rememberTvTextInput
import com.hugo.player.ui.components.NoExtractEditText
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hugo.player.data.AppSettings
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.ApiException
import com.hugo.player.data.AppUpdate
import com.hugo.player.data.ApkInstall
import com.hugo.player.data.ListExpiry
import com.hugo.player.data.UpdateStep
import com.hugo.player.data.isUpdateRequired
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.PlaylistRepository
import com.hugo.player.data.RecentPlaylists
import com.hugo.player.data.RemotePlaylist
import com.hugo.player.data.SyncDiagnostic
import com.hugo.player.ui.components.GlassPanel
import com.hugo.player.ui.components.HugoCompactDialog
import com.hugo.player.ui.components.HugoDialogTitle
import com.hugo.player.ui.components.HugoChip
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoFooterHint
import com.hugo.player.ui.components.HugoIconButton
import com.hugo.player.ui.components.HugoMark
import com.hugo.player.ui.components.HugoPillButton
import com.hugo.player.ui.components.HugoWordmark
import com.hugo.player.ui.components.InitialAvatar
import com.hugo.player.ui.components.ShimmerBox
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/** Estado do carregamento de uma playlist, mostrado dentro do próprio card. */
private data class CardLoad(val status: String, val fraction: Float?, val error: Boolean = false)

private sealed interface PendingAction {
    val playlist: RemotePlaylist
    data class Open(override val playlist: RemotePlaylist) : PendingAction
    data class Refresh(override val playlist: RemotePlaylist) : PendingAction
    /** Recarrega o conteúdo e já entra na playlist (atalho "Atualizar" da Home). */
    data class RefreshAndOpen(override val playlist: RemotePlaylist) : PendingAction
}

private val cardBrushes = listOf(
    Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFFEC4899))),
    Brush.linearGradient(listOf(Color(0xFF06B6D4), Color(0xFF3B82F6))),
    Brush.linearGradient(listOf(Color(0xFFF59E0B), Color(0xFFEF4444))),
    Brush.linearGradient(listOf(Color(0xFF10B981), Color(0xFF06B6D4))),
)

/**
 * Lista de playlists do dispositivo (estilo IBO): cards grandes com nome, resumo
 * do conteúdo, carregamento dentro do card e botões de editar/excluir sincronizados
 * com o servidor.
 */
@Composable
fun PlaylistScreen(
    onOpen: (playlistId: String, playlistName: String) -> Unit,
    onSettings: () -> Unit,
    autoOpenId: String? = null,
    autoRefresh: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val identity = remember { DeviceIdentity.get(context) }
    val repo = remember { CatalogRepository.get(context) }

    // começa com a última lista salva neste aparelho: os cards aparecem na hora enquanto reload() busca a API
    var playlists by remember { mutableStateOf<List<RemotePlaylist>?>(PlaylistRepository.cachedList(context, identity.deviceId)) }
    var listError by remember { mutableStateOf<String?>(null) }
    /** servidor recusou por versão antiga (426): as playlists existem, só não aparecem até atualizar */
    var updateBlocked by remember { mutableStateOf(false) }
    val summaries = remember { mutableStateMapOf<String, PlaylistRepository.LocalSummary>() }
    val loads = remember { mutableStateMapOf<String, CardLoad>() }
    var openingId by remember { mutableStateOf<String?>(null) }

    var renameTarget by remember { mutableStateOf<RemotePlaylist?>(null) }
    var deleteTarget by remember { mutableStateOf<RemotePlaylist?>(null) }
    var pinTarget by remember { mutableStateOf<PendingAction?>(null) }
    /** lista vencida: confirmação antes de abrir (avisa, não bloqueia); 1x por lista nesta sessão */
    var expiredConfirm by remember { mutableStateOf<Pair<PendingAction, String>?>(null) }
    val confirmedExpired = remember { mutableStateListOf<String>() }
    var showAdd by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var reloading by remember { mutableStateOf(false) }
    val firstCardFocus = remember { FocusRequester() }

    suspend fun reload() {
        listError = null
        try {
            DeviceIdentity.ensureRegistered(context)
            val list = PlaylistRepository.list(identity.deviceId, identity.deviceKey)
            playlists = list
            PlaylistRepository.saveListCache(context, identity.deviceId, list)
            updateBlocked = false
            if (DeviceIdentity.isTrialDenied(context)) DeviceIdentity.clearTrialDenied(context)
            // mostra o último resumo guardado já; recalcula cada lista separada (uma lista grande lenta
            // ou com erro não deixa mais as outras como "Ainda não carregada")
            list.forEach { pl -> if (summaries[pl.id] == null) PlaylistRepository.cachedSummary(context, pl.id)?.let { summaries[pl.id] = it } }
            kotlinx.coroutines.coroutineScope {
                list.forEach { pl ->
                    launch {
                        runCatching { PlaylistRepository.localSummary(context, pl.id) }
                            .onSuccess { summaries[pl.id] = it }
                            .onFailure { android.util.Log.w("Hugo", "resumo da lista falhou", it) }
                    }
                }
            }
        } catch (e: Exception) {
            if (isUpdateRequired(e)) {
                updateBlocked = true
                return
            }
            listError = if (DeviceIdentity.isTrialDenied(context) && (e as? ApiException)?.status == 401)
                "Este aparelho já usou o teste grátis. Para continuar, ative um plano no site hugo.streamflixvip.online com o Device ID e a Key deste aparelho (em Configurações)."
            else e.message ?: "Não foi possível carregar as playlists."
            // erro de rede nunca vira "nenhuma playlist": mantém os cards do cache (ou null, sem o estado vazio)
        }
    }

    /** botão Atualizar: mostra que está buscando e o resultado (antes não dava retorno nenhum) */
    suspend fun manualReload() {
        if (reloading) return
        reloading = true
        toast = "Atualizando playlists…"
        try { reload() } finally { reloading = false }
        toast = if (listError != null) null
            else playlists?.size?.let { n -> if (n == 0) "Nenhuma playlist neste ID ainda" else "Playlists atualizadas · $n" }
    }

    val screenAlive = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { screenAlive.set(false) } }
    var autoHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // voltou do player com a VPN automática ligada: desliga antes de consultar a API do Hugo (evita timeout)
        runCatching { com.hugo.player.vpn.VpnManager.disconnectAndResetConnections() }
        reload()
    }
    LaunchedEffect(playlists?.size) {
        if (!playlists.isNullOrEmpty()) runCatching { firstCardFocus.requestFocus() }
    }
    LaunchedEffect(toast) {
        if (toast != null) { kotlinx.coroutines.delay(3000); toast = null }
    }

    // voltou do segundo plano: a lista pode ter sido renovada com o provedor —
    // reconfere o vencimento das vencidas/quase vencendo sem esperar as 12 h
    val lifecycleOwner = LocalLifecycleOwner.current
    val playlistsState = rememberUpdatedState(playlists)
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    playlistsState.value?.forEach { pl ->
                        val level = runCatching { ListExpiry.get(context, pl.id)?.level }.getOrNull()
                        if (level == ListExpiry.Level.SOON || level == ListExpiry.Level.EXPIRED) {
                            runCatching { ListExpiry.refreshIfStale(context, pl.id, pl.url, force = true) }
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun sync(pl: RemotePlaylist, url: String, navigateAfter: Boolean) {
        if (loads[pl.id]?.let { !it.error } == true) return
        // já está salvando em segundo plano (aberta no 1º lote): não apaga e baixa de novo; só entra
        if (pl.id in ActiveSyncs) {
            if (navigateAfter) enterPlaylist(context, pl, url, onOpen) else toast = "\"${pl.name}\" ainda está terminando de carregar"
            return
        }
        ActiveSyncs.add(pl.id)
        if (navigateAfter) openingId = pl.id
        loads[pl.id] = CardLoad("Conectando...", null)
        // escopo do app (não da tela): ao abrir a lista no 1º lote, o resto continua salvando em segundo plano
        SyncScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            try {
                repo.syncPlaylist(
                    pl.id, url,
                    onProgress = { msg -> loads[pl.id] = (loads[pl.id] ?: CardLoad(msg, null)).copy(status = msg) },
                    onFraction = { f -> loads[pl.id] = (loads[pl.id] ?: CardLoad("", f)).copy(fraction = f) },
                    onFirstBatch = {
                        // 1º lote (+ categorias) já salvo: abre a lista agora, sem esperar o resto
                        if (navigateAfter) SyncScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                            if (openingId == pl.id && screenAlive.get()) {
                                openingId = null
                                enterPlaylist(context, pl, url, onOpen)
                            }
                        }
                    },
                )
                PlaylistRepository.markSynced(context, pl.id)
                // volta o card ao normal já (data nova); as contagens chegam logo depois
                summaries[pl.id]?.let { summaries[pl.id] = it.copy(syncedAt = PlaylistRepository.syncedAt(context, pl.id)) }
                loads.remove(pl.id)
                SyncScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    runCatching { PlaylistRepository.localSummary(context, pl.id) }.onSuccess { summaries[pl.id] = it }
                }
                if (navigateAfter && openingId == pl.id && screenAlive.get()) {
                    openingId = null
                    enterPlaylist(context, pl, url, onOpen)
                } else if (!navigateAfter) {
                    toast = "\"${pl.name}\" atualizada"
                }
            } catch (e: Exception) {
                val raw = e.message ?: "falha ao carregar"
                val expiry = ListExpiry.get(context, pl.id)
                val msg = when {
                    com.hugo.player.net.SecureNet.isDnsBlock(e) -> com.hugo.player.net.SecureNet.BLOCKED_MSG
                    // vencimento conhecido + recusa do provedor: diz logo que venceu,
                    // em vez de deixar o usuário adivinhar pelo código HTTP
                    expiry?.level == ListExpiry.Level.EXPIRED && raw.contains("provedor", ignoreCase = true) ->
                        "Erro: ${expiry.label.lowercase()} e o provedor recusou o acesso. Renove a lista ou edite o link."
                    else -> "Erro: $raw"
                }
                loads[pl.id] = CardLoad(msg, null, error = true)
                if (openingId == pl.id) openingId = null
            } finally {
                ActiveSyncs.remove(pl.id)
            }
        }
    }

    fun proceed(action: PendingAction, url: String) {
        val pl = action.playlist
        // lista vencida: avisa antes de abrir (não bloqueia — decisão do dono); 1x por lista nesta sessão
        if ((action is PendingAction.Open || action is PendingAction.RefreshAndOpen)
            && pl.id !in confirmedExpired
            && ListExpiry.get(context, pl.id)?.level == ListExpiry.Level.EXPIRED) {
            expiredConfirm = action to url
            return
        }
        when (action) {
            is PendingAction.Refresh -> sync(pl, url, navigateAfter = false)
            is PendingAction.RefreshAndOpen -> sync(pl, url, navigateAfter = true)
            is PendingAction.Open -> scope.launch {
                // o resumo local pode ainda não ter sido lido (ex.: abrir pela Home logo ao entrar):
                // lê do banco do aparelho antes de decidir, para não baixar de novo uma lista que já está guardada
                val s = runCatching { PlaylistRepository.localSummary(context, pl.id) }.getOrNull()?.also { summaries[pl.id] = it } ?: summaries[pl.id]
                val fresh = s != null && AppSettings.isCatalogFresh(s.total, s.syncedAt, System.currentTimeMillis(), AppSettings.catalogTtlHours)
                if (fresh) enterPlaylist(context, pl, url, onOpen) else sync(pl, url, navigateAfter = true)
            }
        }
    }

    fun request(action: PendingAction) {
        val pl = action.playlist
        val url = pl.url
        when {
            url != null -> proceed(action, url)
            pl.isProtected && PlaylistRepository.pinFor(pl.id) != null -> scope.launch {
                try {
                    val unlocked = PlaylistRepository.unlock(identity.deviceId, identity.deviceKey, pl.id, PlaylistRepository.pinFor(pl.id)!!)
                    unlocked.url?.let { proceed(action, it) }
                } catch (e: Exception) {
                    PlaylistRepository.forgetPin(pl.id); pinTarget = action
                }
            }
            pl.isProtected -> pinTarget = action
            else -> loads[pl.id] = CardLoad("Playlist sem URL", null, error = true)
        }
    }

    LaunchedEffect(playlists) {
        val target = autoOpenId?.let { id -> playlists?.firstOrNull { it.id == id } }
        if (!autoHandled && target != null) {
            autoHandled = true
            request(if (autoRefresh) PendingAction.RefreshAndOpen(target) else PendingAction.Open(target))
        }
    }

    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val compactTop = screenW < 900 // celular paisagem: topo encolhe p/ nenhum botão ficar espremido/cortado
    Column(Modifier.fillMaxSize().hugoBackdrop().padding(horizontal = if (compactTop) 18.dp else 30.dp, vertical = if (compactTop) 14.dp else 20.dp)) {
        // Topo: marca + wordmark, título da tela, ID/KEY discretos e ações
        Row(verticalAlignment = Alignment.CenterVertically) {
            HugoMark(size = if (compactTop) 40.dp else 46.dp)
            if (!compactTop) {
                Spacer(Modifier.width(12.dp))
                HugoWordmark(fontSize = 19.sp, showUnderline = false)
                Spacer(Modifier.width(22.dp))
                Box(Modifier.width(1.dp).height(38.dp).background(Color.White.copy(alpha = 0.14f)))
            }
            Spacer(Modifier.width(if (compactTop) 14.dp else 22.dp))
            Column {
                Text("Playlists", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.SemiBold, lineHeight = 29.sp)
                Text("Suas listas neste aparelho", color = HugoColors.TextMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            // ID/Key escritos só quando cabem; os botões Copiar ficam sempre (tela estreita não espreme Ajustes)
            if (screenW >= 1040) Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 10.dp)) {
                Text("ID ${identity.deviceId}", color = HugoColors.TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                Text("KEY ${identity.deviceKey}", color = HugoColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            // copiar ID e Key (focáveis no D-pad); o retorno aparece no toast da tela
            HugoIconButton(Icons.Default.ContentCopy, "Copiar ID", label = "ID", onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Device ID", identity.deviceId))
                toast = "ID copiado!"
            })
            Spacer(Modifier.width(7.dp))
            HugoIconButton(Icons.Default.ContentCopy, "Copiar Key", label = "Key", onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Device Key", identity.deviceKey))
                toast = "Key copiada!"
            })
            Spacer(Modifier.width(9.dp))
            HugoPillButton(
                label = "Adicionar", icon = Icons.Default.Add, primary = true,
                onClick = { showAdd = true }, modifier = Modifier.height(48.dp),
            )
            Spacer(Modifier.width(9.dp))
            HugoIconButton(Icons.Default.Refresh, "Atualizar lista", onClick = { scope.launch { manualReload() } }, label = if (reloading) "Atualizando…" else null)
            Spacer(Modifier.width(9.dp))
            HugoIconButton(Icons.Default.Settings, "Configurações", onClick = onSettings)
        }
        Spacer(Modifier.height(20.dp))

        if (updateBlocked) {
            UpdateRequiredPanel(onRetry = { scope.launch { reload() } })
            return@Column
        }

        listError?.let {
            Row(
                Modifier.fillMaxWidth()
                    .background(Color(0x2EEF4444), RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0x55F87171), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.ErrorOutline, null, tint = Color(0xFFF87171))
                Spacer(Modifier.width(8.dp))
                Text(it, color = Color(0xFFF87171), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                HugoPillButton(label = "Tentar de novo", icon = Icons.Default.Refresh, primary = true,
                    onClick = { scope.launch { manualReload() } }, minHeight = 40.dp, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
        }

        val list = playlists
        LazyVerticalGrid(
            columns = GridCells.Adaptive(350.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(bottom = 24.dp, top = 4.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.weight(1f)
        ) {
            when {
                list == null && listError != null -> Unit // só o aviso de erro + "Tentar de novo" acima
                list == null -> items(3) { ShimmerBox(Modifier.fillMaxWidth().height(176.dp), RoundedCornerShape(18.dp)) }
                list.isEmpty() && listError != null -> Unit
                list.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyPlaylists(identity.deviceId, identity.deviceKey) { showAdd = true }
                }
                else -> items(list, key = { it.id }) { pl ->
                    val index = list.indexOf(pl)
                    PlaylistCard(
                        playlist = pl,
                        brush = cardBrushes[index % cardBrushes.size],
                        summary = summaries[pl.id],
                        load = loads[pl.id],
                        openModifier = if (index == 0) Modifier.focusRequester(firstCardFocus) else Modifier,
                        onOpen = { request(PendingAction.Open(pl)) },
                        onRefresh = { request(PendingAction.Refresh(pl)) },
                        onRename = { renameTarget = pl },
                        onDelete = { deleteTarget = pl },
                    )
                }
            }
        }
        toast?.let {
            Text(
                it, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .background(HugoColors.GlassLight, RoundedCornerShape(50))
                    .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            )
            Spacer(Modifier.height(10.dp))
        }
        HugoFooterHint(left = playlists?.let { if (it.size == 1) "1 playlist" else "${it.size} playlists" })
    }

    // ---------- Diálogos ----------
    expiredConfirm?.let { (action, url) ->
        val pl = action.playlist
        val expiredLabel = ListExpiry.get(context, pl.id)?.label ?: "Esta lista venceu"
        HugoCompactDialog(onDismissRequest = { expiredConfirm = null }, maxWidth = 380.dp) {
            HugoDialogTitle("Lista vencida")
            Spacer(Modifier.height(6.dp))
            Text("$expiredLabel. O provedor pode já ter cortado o acesso. Abrir mesmo assim?",
                color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HugoPillButton(label = "Voltar", onClick = { expiredConfirm = null },
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
                HugoPillButton(label = "Abrir mesmo assim", primary = true,
                    onClick = { confirmedExpired.add(pl.id); expiredConfirm = null; proceed(action, url) },
                    modifier = Modifier.weight(1.4f), minHeight = 40.dp, fontSize = 14.sp)
            }
        }
    }

    pinTarget?.let { action ->
        PinDialog(
            title = "Playlist protegida",
            message = "Digite o PIN de \"${action.playlist.name}\".",
            onDismiss = { pinTarget = null },
            onConfirm = { pin, setError ->
                scope.launch {
                    try {
                        val unlocked = PlaylistRepository.unlock(identity.deviceId, identity.deviceKey, action.playlist.id, pin)
                        pinTarget = null
                        unlocked.url?.let { proceed(action, it) }
                    } catch (e: Exception) { setError(e.message ?: "PIN incorreto.") }
                }
            }
        )
    }

    renameTarget?.let { pl ->
        val needsPin = pl.isProtected && PlaylistRepository.pinFor(pl.id) == null
        var name by remember(pl.id) { mutableStateOf(pl.name) }
        var listUrl by remember(pl.id) { mutableStateOf(pl.url.orEmpty()) }
        var epg by remember(pl.id) { mutableStateOf(pl.epgUrl.orEmpty()) }
        var pin by remember(pl.id) { mutableStateOf("") }
        var err by remember(pl.id) { mutableStateOf<String?>(null) }
        var busy by remember(pl.id) { mutableStateOf(false) }
        HugoCompactDialog(onDismissRequest = { if (!busy) renameTarget = null }, maxWidth = 400.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HugoDialogTitle("Editar playlist", Modifier.weight(1f))
                HugoIconButton(Icons.Default.Close, "Fechar", onClick = { if (!busy) renameTarget = null })
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.weight(1f, fill = false).imePadding().verticalScroll(rememberScrollState())) {
                HugoTextField(name, { name = it }, "Nome")
                Spacer(Modifier.height(8.dp))
                // link da lista editável: servidor trocado/vencido se corrige aqui,
                // sem precisar excluir e adicionar de novo
                HugoTextField(
                    listUrl, { listUrl = it.trim() }, "Link da lista (M3U/Xtream)",
                    keyboardType = KeyboardType.Uri,
                    placeholder = if (needsPin) "Vazio mantém o link atual" else "http://servidor/get.php?...",
                )
                Spacer(Modifier.height(8.dp))
                EpgLinkField(epg, { epg = it.trim() }, keepHint = needsPin)
                if (needsPin) { Spacer(Modifier.height(8.dp)); HugoTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, "PIN", isPin = true) }
                err?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Color(0xFFF87171), fontSize = 12.sp) }
            }
            Spacer(Modifier.height(12.dp))
            // excluir acessível aqui dentro, sem precisar fechar tudo e caçar no card
            HugoPillButton(label = "Excluir playlist", icon = Icons.Default.Delete, danger = true, enabled = !busy,
                onClick = { renameTarget = null; deleteTarget = pl },
                modifier = Modifier.fillMaxWidth(), minHeight = 38.dp, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HugoPillButton(label = "Cancelar", onClick = { renameTarget = null }, enabled = !busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
                HugoPillButton(
                    label = "Salvar", primary = true, enabled = !busy, loading = busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp,
                    onClick = {
                        val n = name.trim()
                        val newUrl = listUrl.trim()
                        if (n.isEmpty()) { err = "Digite um nome."; return@HugoPillButton }
                        // protegida e bloqueada: link atual não aparece; vazio = manter.
                        // Fora isso, apagar o link não salva lista quebrada sem querer.
                        if (newUrl.isEmpty() && !needsPin) { err = "Cole o link da lista ou exclua a playlist."; return@HugoPillButton }
                        if (newUrl.isNotEmpty() && (newUrl.length < 8 || newUrl.any { it.isWhitespace() })) {
                            err = "Link da lista inválido."; return@HugoPillButton
                        }
                        if (!PlaylistRepository.isValidEpgUrl(epg)) { err = EPG_URL_ERROR; return@HugoPillButton }
                        busy = true
                        scope.launch {
                            try {
                                val keepEpg = needsPin && epg.isBlank()
                                val urlChanged = newUrl.isNotEmpty() && newUrl != pl.url
                                PlaylistRepository.update(
                                    identity.deviceId, identity.deviceKey, pl.id, n,
                                    epgUrl = if (keepEpg) null else epg,
                                    pin = pin.takeIf { needsPin },
                                    url = if (urlChanged) newUrl else null,
                                )
                                playlists = playlists?.map {
                                    if (it.id != pl.id) it else it.copy(
                                        name = n,
                                        url = if (urlChanged) newUrl else it.url,
                                        epgUrl = if (keepEpg) it.epgUrl else epg.ifBlank { null },
                                    )
                                }
                                RecentPlaylists.rename(context, pl.id, n)
                                if (urlChanged) {
                                    // conteúdo/vencimento/erro eram do link antigo:
                                    // limpa para o próximo Abrir carregar a lista nova
                                    repo.deletePlaylist(pl.id)
                                    PlaylistRepository.clearSync(context, pl.id)
                                    ListExpiry.forget(context, pl.id)
                                    SyncDiagnostic.clear(context, pl.id)
                                    summaries.remove(pl.id)
                                    loads.remove(pl.id)
                                    if (LiveTvCache.playlistId == pl.id) { LiveTvCache.clear(); LiveTvCache.save(context) }
                                    if (AppSettings.lastPlaylistId == pl.id) {
                                        AppSettings.lastPlaylistName = n
                                        AppSettings.lastPlaylistUrl = newUrl
                                    }
                                } else if (LiveTvCache.playlistId == pl.id) {
                                    LiveTvCache.playlistName = n; LiveTvCache.save(context)
                                }
                                renameTarget = null
                                toast = if (urlChanged) "Link atualizado — toque em Abrir para carregar" else "Playlist atualizada"
                            } catch (e: Exception) { err = e.message; busy = false }
                        }
                    },
                )
            }
        }
    }

    deleteTarget?.let { pl ->
        val needsPin = pl.isProtected && PlaylistRepository.pinFor(pl.id) == null
        var pin by remember(pl.id) { mutableStateOf("") }
        var err by remember(pl.id) { mutableStateOf<String?>(null) }
        var busy by remember(pl.id) { mutableStateOf(false) }
        HugoCompactDialog(onDismissRequest = { if (!busy) deleteTarget = null }, maxWidth = 380.dp) {
            HugoDialogTitle("Excluir playlist?")
            Spacer(Modifier.height(6.dp))
            Column(Modifier.weight(1f, fill = false).imePadding().verticalScroll(rememberScrollState())) {
                Text("\"${pl.name}\" será removida deste dispositivo e do site. Essa ação não pode ser desfeita.",
                    color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
                if (needsPin) { Spacer(Modifier.height(10.dp)); HugoTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, "PIN", isPin = true) }
                err?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Color(0xFFF87171), fontSize = 12.sp) }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HugoPillButton(label = "Cancelar", onClick = { deleteTarget = null }, enabled = !busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
                HugoPillButton(
                    label = "Excluir", danger = true, enabled = !busy, loading = busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp,
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                PlaylistRepository.delete(identity.deviceId, identity.deviceKey, pl.id, pin.takeIf { needsPin })
                                repo.deletePlaylist(pl.id)
                                PlaylistRepository.clearSync(context, pl.id)
                                SyncDiagnostic.clear(context, pl.id)
                                RecentPlaylists.remove(context, pl.id)
                                if (AppSettings.lastPlaylistId == pl.id) AppSettings.lastPlaylistId = null
                                if (LiveTvCache.playlistId == pl.id) { LiveTvCache.clear(); LiveTvCache.save(context) }
                                playlists = playlists?.filterNot { it.id == pl.id }
                                summaries.remove(pl.id); loads.remove(pl.id)
                                deleteTarget = null
                                toast = "Playlist excluída"
                            } catch (e: Exception) { err = e.message; busy = false }
                        }
                    },
                )
            }
        }
    }

    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var isXtream by remember { mutableStateOf(false) }
        var url by remember { mutableStateOf("") }
        var host by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        var epg by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        HugoCompactDialog(onDismissRequest = { if (!busy) showAdd = false }, maxWidth = 420.dp) {
            // título e tipo na mesma linha: economiza uma faixa inteira na paisagem
            Row(verticalAlignment = Alignment.CenterVertically) {
                HugoDialogTitle("Adicionar playlist", Modifier.weight(1f))
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = HugoColors.Accent, selectedLabelColor = Color.White,
                    containerColor = Color.White.copy(alpha = 0.05f), labelColor = HugoColors.TextMuted,
                )
                FilterChip(selected = !isXtream, onClick = { isXtream = false }, label = { Text("M3U", fontSize = 13.sp) }, colors = chipColors)
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = isXtream, onClick = { isXtream = true }, label = { Text("Xtream", fontSize = 13.sp) }, colors = chipColors)
                Spacer(Modifier.width(6.dp))
                HugoIconButton(Icons.Default.Close, "Fechar", onClick = { if (!busy) showAdd = false })
            }
            Spacer(Modifier.height(10.dp))
            // só os campos rolam (se precisar); título e botões ficam sempre visíveis
            Column(Modifier.weight(1f, fill = false).imePadding().verticalScroll(rememberScrollState())) {
                HugoTextField(name, { name = it }, "Nome")
                Spacer(Modifier.height(8.dp))
                if (isXtream) {
                    HugoTextField(host, { host = it.trim() }, "Host", keyboardType = KeyboardType.Uri, placeholder = "http://servidor.com:8080")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HugoTextField(user, { user = it.trim() }, "Usuário", modifier = Modifier.weight(1f))
                        HugoTextField(pass, { pass = it }, "Senha", modifier = Modifier.weight(1f))
                    }
                } else {
                    HugoTextField(url, { url = it.trim() }, "URL M3U", keyboardType = KeyboardType.Uri)
                }
                Spacer(Modifier.height(8.dp))
                EpgLinkField(epg, { epg = it.trim() })
                err?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Color(0xFFF87171), fontSize = 12.sp) }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HugoPillButton(label = "Cancelar", onClick = { showAdd = false }, enabled = !busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
                HugoPillButton(
                    label = "Adicionar", primary = true, enabled = !busy, loading = busy,
                    modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp,
                    onClick = {
                        val finalUrl = if (isXtream) {
                            val h = host.trimEnd('/')
                            if (h.isBlank() || user.isBlank() || pass.isBlank()) { err = "Preencha host, usuário e senha."; return@HugoPillButton }
                            "$h/get.php?username=$user&password=$pass&type=m3u_plus&output=ts"
                        } else url
                        if (name.isBlank() || finalUrl.length < 8) { err = "Preencha os campos."; return@HugoPillButton }
                        if (!PlaylistRepository.isValidEpgUrl(epg)) { err = EPG_URL_ERROR; return@HugoPillButton }
                        busy = true
                        scope.launch {
                            try {
                                PlaylistRepository.add(identity.deviceId, identity.deviceKey, name.trim(), finalUrl, epg)
                                showAdd = false
                                toast = "Playlist adicionada"
                                reload()
                            } catch (e: Exception) { err = e.message; busy = false }
                        }
                    },
                )
            }
        }
    }
}

private const val EPG_URL_ERROR = "O link do EPG deve começar com http:// ou https://"

/** Link opcional do guia (XMLTV .xml ou .xml.gz); vazio = automático. */
@Composable
private fun EpgLinkField(value: String, onChange: (String) -> Unit, keepHint: Boolean = false) {
    HugoTextField(
        value, onChange, "Link do EPG (XMLTV) — opcional", keyboardType = KeyboardType.Uri,
        placeholder = if (keepHint) "Vazio mantém o link atual (.xml/.xml.gz)" else "Vazio usa o EPG do servidor (.xml/.xml.gz)",
    )
}

/** Marca a playlist como atual e abre a Home. */
private fun enterPlaylist(context: android.content.Context, pl: RemotePlaylist, url: String, onOpen: (String, String) -> Unit) {
    // VPN ligada por causa de outra lista e esta não precisa dela: desliga em segundo plano (não atrapalha listas normais)
    if (com.hugo.player.vpn.VpnManager.isUp && com.hugo.player.vpn.VpnManager.requiredCountry(pl.id) == null) {
        SyncScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.hugo.player.vpn.VpnManager.disconnectAndResetConnections() }
        }
    }
    LiveTvCache.playlistId = pl.id
    LiveTvCache.playlistName = pl.name
    LiveTvCache.playlistUrl = url
    LiveTvCache.save(context)
    AppSettings.lastPlaylistId = pl.id
    AppSettings.lastPlaylistName = pl.name
    AppSettings.lastPlaylistUrl = url
    RecentPlaylists.touch(context, pl.id, pl.name)
    onOpen(pl.id, pl.name)
}

@Composable
private fun PlaylistCard(
    playlist: RemotePlaylist,
    brush: Brush,
    summary: PlaylistRepository.LocalSummary?,
    load: CardLoad?,
    openModifier: Modifier,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    val busy = load != null && !load.error
    // vencimento da conta do provedor (só Xtream; relido quando a lista é atualizada)
    val ctx = LocalContext.current
    val expiryVersion by ListExpiry.version.collectAsState()
    val expiry = remember(summary, playlist.id, expiryVersion) { ListExpiry.get(ctx, playlist.id) }
    LaunchedEffect(playlist.id) { ListExpiry.refreshIfStale(ctx, playlist.id, playlist.url) }
    Column(
        Modifier
            .fillMaxWidth()
            .height(196.dp)
            .onFocusChanged { hasFocus = it.hasFocus }
            .clip(shape)
            .background(if (hasFocus) HugoColors.GlassLight else HugoColors.Glass)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.05f), Color.Transparent, Color.Black.copy(alpha = 0.10f))
                )
            )
            .border(
                if (hasFocus) 1.5.dp else 1.dp,
                if (hasFocus) HugoColors.Pink.copy(alpha = 0.8f) else HugoColors.GlassBorder,
                shape,
            )
            .pointerInput(playlist.id, busy) { detectTapGestures { if (!busy) onOpen() } }
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            InitialAvatar(
                playlist.name, 60.dp, brush = brush,
                icon = if (playlist.isProtected) Icons.Default.Lock else null,
                shape = RoundedCornerShape(17.dp),
            )
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                Text(playlist.name, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(summaryLine(summary, playlist), color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (expiry != null) {
                    Spacer(Modifier.height(7.dp))
                    HugoChip(expiry.label, color = expiryColor(expiry.level))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (load != null) {
            // Carregamento dentro do card
            if (!load.error) {
                if (load.fraction != null) {
                    LinearProgressIndicator(
                        progress = { load.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = HugoColors.Pink, trackColor = Color.White.copy(alpha = 0.10f),
                    )
                } else {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = HugoColors.Pink, trackColor = Color.White.copy(alpha = 0.10f),
                    )
                }
                Spacer(Modifier.height(9.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!load.error) Icon(Icons.Default.Sync, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(15.dp))
                else Icon(Icons.Default.ErrorOutline, null, tint = Color(0xFFF87171), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    load.status, color = if (load.error) Color(0xFFF87171) else HugoColors.TextMuted, fontSize = 13.sp,
                    // erro em até 2 linhas: o código/motivo não pode ficar cortado atrás do botão
                    maxLines = if (load.error) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                if (load.error) {
                    // erro NÃO esconde Editar/Excluir: antes só sobrava o Tentar e o
                    // usuário precisava sair e voltar ao app para conseguir apagar a lista
                    Spacer(Modifier.width(8.dp))
                    HugoPillButton(label = "Tentar", icon = Icons.Default.Refresh, primary = true, onClick = onOpen,
                        minHeight = 42.dp, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    HugoIconButton(Icons.Default.Edit, "Editar playlist", onClick = onRename)
                    Spacer(Modifier.width(8.dp))
                    HugoIconButton(Icons.Default.Delete, "Excluir", onClick = onDelete, tint = Color(0xFFF87171))
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                HugoPillButton(
                    label = "Abrir", icon = Icons.Default.PlayArrow, primary = true,
                    onClick = onOpen, modifier = openModifier.weight(1f).height(50.dp),
                )
                HugoIconButton(Icons.Default.Sync, "Recarregar conteúdo", onClick = onRefresh)
                HugoIconButton(Icons.Default.Edit, "Editar playlist", onClick = onRename)
                HugoIconButton(Icons.Default.Delete, "Excluir", onClick = onDelete, tint = Color(0xFFF87171))
            }
        }
    }
}

private fun summaryLine(s: PlaylistRepository.LocalSummary?, pl: RemotePlaylist): String {
    val lock = if (pl.isProtected) "Protegida por PIN · " else ""
    if (s == null || s.total == 0) return lock + "Ainda não carregada neste aparelho · toque em Abrir para carregar"
    val nf = NumberFormat.getIntegerInstance(Locale("pt", "BR"))
    val parts = buildList {
        if (s.live > 0) add(if (s.live == 1) "1 canal" else "${nf.format(s.live)} canais")
        if (s.movies > 0) add(if (s.movies == 1) "1 filme" else "${nf.format(s.movies)} filmes")
        if (s.series > 0) add(if (s.series == 1) "1 série" else "${nf.format(s.series)} séries")
    }
    val ago = s.syncedAt?.let {
        val nowMs = System.currentTimeMillis()
        // menos de 1 min o DateUtils devolve "há 0 minuto" — vira "agora mesmo"
        " · atualizada " + if (nowMs - it < 60_000) "agora mesmo"
        else DateUtils.getRelativeTimeSpanString(it, nowMs, DateUtils.MINUTE_IN_MILLIS).toString()
    } ?: ""
    return lock + parts.joinToString(" · ") + ago
}

@Composable
private fun EmptyPlaylists(deviceId: String, deviceKey: String, onAdd: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
        GlassPanel(
            Modifier.widthIn(max = 580.dp).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 36.dp, vertical = 34.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                HugoMark(size = 64.dp)
                Spacer(Modifier.height(18.dp))
                Text("Nenhuma playlist ainda", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(9.dp))
                Text(
                    "Entre no site do Hugo Player com ID $deviceId e Key $deviceKey para adicionar, ou adicione aqui.",
                    color = HugoColors.TextMuted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                HugoPillButton(
                    label = "Adicionar playlist", icon = Icons.Default.Add, primary = true,
                    onClick = onAdd, modifier = Modifier.height(52.dp),
                )
            }
        }
    }
}

@Composable
fun HugoTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    isPin: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
) {
    val tv = rememberTvTextInput()
    if (!tv.isTv) {
        // Celular: campo nativo sem o modo tela-cheia do teclado — digita
        // dentro do popup, o teclado abre embaixo (ver NoExtractEditText).
        // Visual igual ao de antes: mesma caixa, rótulo pequeno em cima.
        var focused by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(10.dp)
        Box(
            modifier.fillMaxWidth().height(52.dp)
                .clip(shape)
                .background(Color.White.copy(alpha = if (focused) 0.04f else 0.03f))
                .border(1.dp, if (focused) HugoColors.Pink else Color.White.copy(alpha = 0.18f), shape)
                .onFocusChanged { focused = it.hasFocus },
        ) {
            Text(
                label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (focused) Color(0xFFC4B5FD) else HugoColors.TextMuted,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 5.dp, end = 14.dp),
            )
            NoExtractEditText(
                value = value,
                onChange = onChange,
                hint = placeholder,
                keyboardType = if (isPin) KeyboardType.NumberPassword else keyboardType,
                isPassword = isPin,
                hintColor = HugoColors.TextDim,
                topPaddingDp = 16,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        readOnly = tv.readOnly,
        label = { Text(label, fontSize = 12.sp) },
        placeholder = placeholder?.let { { Text(it, fontSize = 13.sp, color = HugoColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        textStyle = TextStyle(fontSize = 14.sp),
        singleLine = true,
        visualTransformation = if (isPin) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (isPin) KeyboardType.NumberPassword else keyboardType),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedBorderColor = HugoColors.Pink, unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
            focusedLabelColor = Color(0xFFC4B5FD), unfocusedLabelColor = HugoColors.TextMuted, cursorColor = HugoColors.Pink,
            focusedContainerColor = Color.White.copy(alpha = 0.04f), unfocusedContainerColor = Color.White.copy(alpha = 0.03f),
        ),
        modifier = modifier.fillMaxWidth().height(52.dp).tvTextInput(tv)
    )
}

@Composable
fun PinDialog(title: String, message: String, onDismiss: () -> Unit, onConfirm: (pin: String, setError: (String) -> Unit) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    HugoCompactDialog(onDismissRequest = onDismiss, maxWidth = 360.dp) {
        HugoDialogTitle(title)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.weight(1f, fill = false).imePadding().verticalScroll(rememberScrollState())) {
            Text(message, color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(10.dp))
            HugoTextField(pin, { pin = it.filter(Char::isDigit).take(8); err = null }, "PIN", isPin = true, modifier = Modifier.focusRequester(focus))
            err?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Color(0xFFF87171), fontSize = 12.sp) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HugoPillButton(label = "Cancelar", onClick = onDismiss,
                modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
            HugoPillButton(label = "Desbloquear", primary = true,
                onClick = { if (pin.length < 4) err = "O PIN tem de 4 a 8 dígitos." else onConfirm(pin) { err = it } },
                modifier = Modifier.weight(1f), minHeight = 40.dp, fontSize = 14.sp)
        }
    }
}

/**
 * App abaixo da versão mínima (o servidor respondeu 426): NÃO é "sem playlists".
 * As playlists continuam salvas; só aparecem depois de atualizar. Mesmo instalador da tela de atualização.
 */
@Composable
private fun UpdateRequiredPanel(onRetry: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<UpdateStep>(UpdateStep.Idle) }
    val installError by ApkInstall.lastError.collectAsState()
    LaunchedEffect(installError) { installError?.let { step = UpdateStep.Failed(it) } }
    val updateFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); runCatching { updateFocus.requestFocus() } }

    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        GlassPanel(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = 8.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.SystemUpdate, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(8.dp))
                Text("Atualize para ver suas playlists", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Suas playlists estão salvas e nada foi apagado. Esta versão do app ficou antiga: " +
                        "é só atualizar o Hugo Player para voltar a vê-las.",
                    color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                HugoPillButton(
                    label = updateButtonText(step, "Atualizar agora"),
                    primary = true,
                    loading = step.busy,
                    onClick = {
                        if (step.busy) return@HugoPillButton
                        scope.launch { runAppUpdate(context, null, resolveUrl = true) { step = it } }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(updateFocus), minHeight = 44.dp, fontSize = 15.sp,
                )
                if (step != UpdateStep.Idle) {
                    Spacer(Modifier.height(12.dp))
                    UpdateProgress(step)
                }
                Spacer(Modifier.height(12.dp))
                HugoPillButton(
                    label = "Já atualizei — carregar playlists",
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(), minHeight = 40.dp, fontSize = 14.sp,
                )
            }
        }
    }
}

/** Sincronizações de playlist sobrevivem à saída da tela de playlists (o resto da lista continua salvando). */
private val ActiveSyncs: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
private val SyncScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
