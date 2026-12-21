package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import com.hugo.player.ui.components.tvTextInput
import com.hugo.player.ui.components.rememberTvTextInput
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.hugo.player.vpn.VpnManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.hugo.player.BuildConfig
import com.hugo.player.data.CrashLog
import androidx.compose.ui.text.font.FontFamily
import com.hugo.player.data.AdultLock
import com.hugo.player.data.AppSettings
import com.hugo.player.data.DiskCache
import com.hugo.player.data.CatalogRepository
import com.hugo.player.data.ListExpiry
import com.hugo.player.data.PlaylistRepository
import com.hugo.player.data.SyncDiagnostic
import com.hugo.player.data.HugoApi
import com.hugo.player.data.WatchHistory
import com.hugo.player.player.StreamTypes
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoFocusGradient
import com.hugo.player.ui.components.HugoFooterHint
import com.hugo.player.ui.components.HugoMark
import com.hugo.player.ui.components.HugoPillButton
import com.hugo.player.ui.components.HugoWordmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.json.JSONObject

private const val SITE_URL = "https://hugo.streamflixvip.online"

/** Categorias do menu lateral (ordem = ordem na tela). */
private enum class SettingsCat(val label: String, val hint: String, val icon: ImageVector) {
    INFO("Informação geral", "Aparelho, licença e lista em uso", Icons.Rounded.Info),
    PLAYER("Player de vídeo", "Formato ao vivo e User-Agent", Icons.Rounded.PlayCircle),
    SUBS("Legendas", "Aparência da legenda", Icons.Rounded.Subtitles),
    PARENTAL("Controle dos pais", "PIN para conteúdo adulto", Icons.Rounded.Lock),
    CACHE("Cache e histórico", "Lista salva no aparelho e histórico", Icons.Rounded.Storage),
    DIAG("Diagnóstico", "Erros de lista e fechamentos", Icons.Rounded.BugReport),
    ABOUT("Site e suporte", "Ajuda e site oficial", Icons.Rounded.Public),
}

/**
 * Configurações em 2 painéis: menu à esquerda (cima/baixo troca a categoria) e o conteúdo à direita.
 * D-pad: direita ou OK entra no painel; esquerda/voltar retorna ao item ativo do menu.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(deviceId: String, deviceKey: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val (openQrLink, supportDialog) = rememberQrLinkOpener()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var catalogTtl by remember { mutableIntStateOf(AppSettings.catalogTtlHours) }
    var subBg by remember { mutableStateOf(AppSettings.subtitleBackground) }
    var autoOpen by remember { mutableStateOf(AppSettings.autoOpenLastPlaylist) }
    var liveFormat by remember { mutableStateOf(AppSettings.liveFormat) }
    var groupQualities by remember { mutableStateOf(AppSettings.groupLiveQualities) }
    var preferredQuality by remember { mutableStateOf(AppSettings.preferredLiveQuality) }
    var ua by remember { mutableStateOf(AppSettings.userAgent) }
    var cacheSize by remember { mutableLongStateOf(0L) }
    var message by remember { mutableStateOf<String?>(null) }
    var licenseType by remember { mutableStateOf<String?>(null) }
    var licensePlan by remember { mutableStateOf<String?>(null) }
    var licenseExpires by remember { mutableStateOf<String?>(null) }
    /** renovação da licença do Player: diálogo de planos + plano com checkout em criação */
    var showRenew by remember { mutableStateOf(false) }
    var renewBusy by remember { mutableStateOf<String?>(null) }
    var renewError by remember { mutableStateOf<String?>(null) }
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    var syncDiag by remember { mutableStateOf(SyncDiagnostic.read(context)) }
    var lockOn by remember { mutableStateOf(AdultLock.isEnabled(context)) }
    // fluxo do PIN: "off" (confirmar p/ desligar), "verify" (antes de trocar), "new", "confirm"
    var pinStep by remember { mutableStateOf<String?>(null) }
    var newPin by remember { mutableStateOf("") }
    var enableAfterSet by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }

    var selected by rememberSaveable { mutableStateOf(SettingsCat.INFO) }
    val railReq = remember { SettingsCat.entries.associateWith { FocusRequester() } }
    var panelFocused by remember { mutableStateOf(false) }

    val playlistId = LiveTvCache.playlistId
    val playlistName = LiveTvCache.playlistName
    val expiryVersion by ListExpiry.version.collectAsState()
    val expiry = remember(playlistId, expiryVersion) { playlistId?.let { ListExpiry.get(context, it) } }
    val expiryState = remember(playlistId, expiryVersion) { playlistId?.let { ListExpiry.state(context, it) } }
    LaunchedEffect(playlistId) { playlistId?.let { ListExpiry.refreshIfStale(context, it, LiveTvCache.playlistUrl) } }

    fun copy(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        message = "$label copiado"
    }

    suspend fun loadLicense() {
        licenseType = null
        try {
            val text = withContext(Dispatchers.IO) { HugoApi.get("/devices/status", deviceId, deviceKey) }
            val json = JSONObject(text)
            val lic = json.optJSONObject("license")
            licenseType = if (lic?.optBoolean("trialDenied") == true) "trial_denied" else lic?.optString("type") ?: "—"
            licensePlan = lic?.optString("plan")?.takeIf { it.isNotBlank() && it != "null" }
            licenseExpires = lic?.optString("expiresAt")?.takeIf { it.isNotBlank() && it != "null" }?.take(10)
        } catch (_: Exception) {
            licenseType = "indisponível"
            licensePlan = null
        }
    }

    LaunchedEffect(Unit) {
        runCatching { railReq.getValue(selected).requestFocus() }
        cacheSize = withContext(Dispatchers.IO) { CatalogRepository.storageBytes(context) }
        loadLicense()
    }
    // voltou do checkout/renovação (ou do segundo plano): relê a licença, sem reabrir o app
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) scope.launch { loadLicense() }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(message) { if (message != null) { kotlinx.coroutines.delay(3500); message = null } }

    // voltar dentro do painel: volta para o menu (o segundo voltar sai)
    BackHandler(enabled = panelFocused && pinStep == null) { runCatching { railReq.getValue(selected).requestFocus() } }

    BoxWithConstraints(Modifier.fillMaxSize().hugoBackdrop()) {
        val compact = maxWidth < 600.dp
        val twoCols = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            // ── menu lateral ──
            Column(
                Modifier.width(if (compact) 76.dp else 264.dp).fillMaxHeight()
                    .padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(HugoColors.Glass)
                    .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(20.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (compact) 8.dp else 14.dp, vertical = 18.dp)
                    // entrar no menu (vindo do painel) cai sempre no item ativo
                    .focusProperties { enter = { railReq.getValue(selected) } }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!compact) {
                    Row(
                        Modifier.padding(start = 4.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HugoMark(size = 42.dp)
                        Spacer(Modifier.width(11.dp))
                        HugoWordmark(fontSize = 17.sp, showUnderline = false)
                    }
                    Text("Configurações", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                    Text("Hugo Player v${BuildConfig.VERSION_NAME}", color = HugoColors.TextDim, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, bottom = 14.dp))
                }
                SettingsCat.entries.forEach { cat ->
                    RailItem(
                        label = cat.label, icon = cat.icon, compact = compact, active = cat == selected,
                        modifier = Modifier.focusRequester(railReq.getValue(cat)),
                        onFocused = { selected = cat },
                        onClick = { selected = cat; focusManager.moveFocus(FocusDirection.Right) },
                    )
                }
                Spacer(Modifier.height(10.dp))
                RailItem(label = "Voltar", icon = Icons.AutoMirrored.Rounded.ArrowBack, compact = compact, active = false, modifier = Modifier, onFocused = {}, onClick = onBack)
            }

            // ── painel da categoria ──
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .onFocusChanged { panelFocused = it.hasFocus }
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = 22.dp)
            ) {
                Text(selected.label, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(selected.hint, color = HugoColors.TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(20.dp))

                when (selected) {
                    SettingsCat.INFO -> {
                        val (licText, licColor) = licenseInfo(licenseType, licensePlan, licenseExpires)
                        val maskedKey = if (deviceKey.length > 4) "•".repeat(6) + deviceKey.takeLast(4) else deviceKey
                        val cards = listOf<@Composable (Modifier) -> Unit>(
                            { m -> InfoCard("Device ID", deviceId, "OK para copiar", m, onClick = { copy("ID", deviceId) }) },
                            { m -> InfoCard("Key", if (showKey) deviceKey else maskedKey, if (showKey) "OK oculta · segurar copia" else "OK mostra · segurar copia", m, valueColor = HugoColors.Accent, onClick = { showKey = !showKey }, onLongClick = { copy("Key", deviceKey) }) },
                            { m ->
                                val canRenew = context.packageName != "com.hugoplayer.app" &&
                                    licenseType in listOf("expired", "trial_denied", "indisponível")
                                InfoCard(
                                    "Licença", licText,
                                    if (canRenew) "OK para renovar" else null, m, valueColor = licColor,
                                    onClick = if (canRenew) ({ showRenew = true }) else null,
                                )
                            },
                            { m -> InfoCard("Playlist em uso", playlistName ?: "Nenhuma aberta", null, m) },
                            { m ->
                                InfoCard(
                                    "Vencimento da lista",
                                    when {
                                        playlistId == null -> "—"
                                        expiry != null -> expiry.label.removePrefix("Lista ")
                                        expiryState == ListExpiry.State.NOT_XTREAM -> "Lista M3U não informa vencimento"
                                        ListExpiry.isChecking(playlistId) || expiryState == ListExpiry.State.UNCHECKED -> "Verificando…"
                                        else -> "—"
                                    },
                                    null, m,
                                    valueColor = expiry?.let { if (it.level == ListExpiry.Level.OK) Color.White else expiryColor(it.level) } ?: HugoColors.TextMuted,
                                )
                            },
                            { m -> InfoCard("Versão do app", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", null, m) },
                        )
                        cards.chunked(if (twoCols) 2 else 1).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                                row.forEach { c -> c(Modifier.weight(1f)) }
                                if (row.size == 1 && twoCols) Spacer(Modifier.weight(1f))
                            }
                        }
                        // renovar a licença do Player (só na build do site — a da Play não pode ter link de pagamento externo)
                        if (context.packageName != "com.hugoplayer.app") {
                            HugoPillButton(
                                label = "Renovar licença", primary = true,
                                onClick = { showRenew = true },
                                modifier = Modifier.fillMaxWidth().height(54.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                        }
                        // largura total: deixa claro que o app não é só para celular
                        InfoCard("Este aparelho", platformLabel(context), "Funciona em: celular, tablet, Android TV, Fire TV/Firestick e TV Box", Modifier.fillMaxWidth())
                    }

                    SettingsCat.PLAYER -> Panel {
                        Label("Formato ao vivo")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // o valor guardado do HLS é "m3u8"
                            Chip("HLS", liveFormat != "ts") { AppSettings.liveFormat = "m3u8"; liveFormat = AppSettings.liveFormat; message = "Formato: HLS" }
                            Chip("TS", liveFormat == "ts") { liveFormat = "ts"; AppSettings.liveFormat = "ts"; message = "Formato: MPEG-TS" }
                        }
                        Spacer(Modifier.height(16.dp))
                        Label("Agrupar qualidades (SD/HD/FHD/4K do mesmo canal numa linha)")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Ligado", groupQualities) { groupQualities = true; AppSettings.groupLiveQualities = true; message = "Qualidades agrupadas" }
                            Chip("Desligado", !groupQualities) { groupQualities = false; AppSettings.groupLiveQualities = false; message = "Cada qualidade numa linha" }
                        }
                        if (groupQualities) {
                            Spacer(Modifier.height(16.dp))
                            Label("Qualidade preferida")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                com.hugo.player.data.LiveQuality.PREFERRED.forEach { (key, label) ->
                                    Chip(label, preferredQuality == key) { preferredQuality = key; AppSettings.preferredLiveQuality = key; message = "Qualidade preferida: $label" }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Label("User-Agent (lista, EPG e player)")
                        Text("Um só para tudo: é o mesmo na leitura da lista, no EPG e ao tocar o canal.", color = HugoColors.TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        val uaInput = rememberTvTextInput()
                        if (!uaInput.isTv) {
                            // celular: campo sem teclado tela-cheia (HugoTextField)
                            HugoTextField(ua, { ua = it }, "User-Agent")
                        } else OutlinedTextField(
                            value = ua, onValueChange = { ua = it }, readOnly = uaInput.readOnly,
                            modifier = Modifier.fillMaxWidth().tvTextInput(uaInput), singleLine = true, textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                            shape = RoundedCornerShape(13.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = HugoColors.Pink, unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                                focusedContainerColor = Color.White.copy(alpha = 0.04f), unfocusedContainerColor = Color.White.copy(alpha = 0.03f),
                                cursorColor = HugoColors.Pink,
                            ),
                            supportingText = if (uaInput.isTv && !uaInput.editing) ({ Text("OK para editar", fontSize = 10.sp, color = HugoColors.TextDim) }) else null,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            HugoPillButton(label = "Salvar", primary = true, onClick = { AppSettings.userAgent = ua.trim(); message = "User-Agent salvo" }, modifier = Modifier.height(46.dp))
                            HugoPillButton(label = "Padrão", onClick = { ua = StreamTypes.DEFAULT_USER_AGENT; AppSettings.userAgent = StreamTypes.DEFAULT_USER_AGENT; message = "User-Agent padrão" }, modifier = Modifier.height(46.dp))
                        }
                    }

                    SettingsCat.SUBS -> Panel {
                        Label("Fundo da legenda")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("none" to "Nenhum (contorno)", "translucent" to "Translúcido", "black" to "Preto").forEach { (k, label) ->
                                Chip(label, subBg == k) { subBg = k; AppSettings.subtitleBackground = k; message = "Fundo da legenda: $label" }
                            }
                        }
                    }

                    SettingsCat.PARENTAL -> Panel {
                        fun toggleLock() {
                            val on = !lockOn
                            when {
                                on && !AdultLock.hasPin(context) -> { enableAfterSet = true; pinStep = "new" }
                                on -> { AdultLock.setEnabled(context, true); lockOn = true; message = "Bloqueio ligado" }
                                else -> pinStep = "off"
                            }
                        }
                        // linha inteira focável (controle remoto: OK liga/desliga), com borda no foco
                        FocusSurface(onClick = { toggleLock() }, focusedGradient = HugoFocusGradient, focusScale = 1f, focusBorderWidth = 2.dp, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { _ ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Bloquear categorias adultas: " + if (lockOn) "LIGADO" else "desligado", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Adultos / XXX / +18 em TV, filmes e séries pedem PIN (1 vez por sessão)", color = HugoColors.TextMuted, fontSize = 12.sp)
                                }
                                Switch(checked = lockOn, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = HugoColors.Accent))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FocusSurface(
                            onClick = { enableAfterSet = false; pinStep = if (AdultLock.hasPin(context)) "verify" else "new" },
                            focusedGradient = HugoFocusGradient, focusScale = 1f, focusBorderWidth = 2.dp, shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                        ) { _ ->
                            Text(if (AdultLock.hasPin(context)) "Alterar PIN" else "Definir PIN", color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp))
                        }
                    }

                    SettingsCat.CACHE -> Panel {
                        Label("Validade da lista no aparelho")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AppSettings.CATALOG_TTL_OPTIONS.forEach { h -> Chip(if (h == AppSettings.DEFAULT_CATALOG_TTL_HOURS) "${h}h (padrão)" else "${h}h", catalogTtl == h) { catalogTtl = h; AppSettings.catalogTtlHours = h; message = "Cache: ${h}h" } }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Lista salva no aparelho", color = Color.White, fontSize = 14.sp)
                                Text("${"%.1f".format(cacheSize / 1_048_576.0)} MB", color = HugoColors.TextMuted, fontSize = 12.sp)
                            }
                            HugoPillButton(label = "Limpar", onClick = {
                                scope.launch {
                                    runCatching { CatalogRepository.get(context).clearLocalCatalog() }
                                    PlaylistRepository.clearAllSync(context)
                                    DiskCache.init(context); DiskCache.clear()
                                    cacheSize = withContext(Dispatchers.IO) { CatalogRepository.storageBytes(context) }
                                    message = "Lista do aparelho apagada. Ela será baixada de novo ao abrir a playlist."
                                }
                            }, modifier = Modifier.height(44.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Abrir última playlist ao iniciar", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = autoOpen, onCheckedChange = { autoOpen = it; AppSettings.autoOpenLastPlaylist = it }, colors = SwitchDefaults.colors(checkedTrackColor = HugoColors.Accent))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Idioma do app", color = Color.White, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            I18n.LANGS.forEach { (code, name) ->
                                val on = I18n.lang == code
                                Chip(if (on) "✓ " + name else name, on) { if (!on) I18n.set(code) }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        var dnsMode by remember { mutableStateOf(AppSettings.secureDns) }
                        Text("DNS seguro", color = Color.White, fontSize = 14.sp)
                        Text("Abre listas e canais que a operadora bloqueia, sem VPN.", color = HugoColors.TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("auto" to "Automático", "on" to "Sempre ligado", "off" to "Desligado").forEach { (code, name) ->
                                val on = dnsMode == code
                                Chip(if (on) "✓ " + tr(name) else tr(name), on) { if (!on) { AppSettings.secureDns = code; dnsMode = code } }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        var preferV4 by remember { mutableStateOf(AppSettings.preferIpv4) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Priorizar IPv4", color = Color.White, fontSize = 14.sp)
                                Text("Evita travadas quando o IPv6 da operadora está lento ou instável", color = HugoColors.TextMuted, fontSize = 12.sp)
                            }
                            Switch(checked = preferV4, onCheckedChange = { preferV4 = it; AppSettings.preferIpv4 = it }, colors = SwitchDefaults.colors(checkedTrackColor = HugoColors.Accent))
                        }
                        if (VpnManager.isEnabled) {
                            Spacer(Modifier.height(10.dp))
                            VpnSettings(onMessage = { message = it })
                        }
                        Spacer(Modifier.height(10.dp))
                        HugoPillButton(label = "Limpar continuar assistindo", onClick = { WatchHistory.clearContinue(context); message = "Continuar assistindo limpo" }, modifier = Modifier.fillMaxWidth().height(48.dp))
                    }

                    SettingsCat.DIAG -> Panel {
                        val diag = syncDiag
                        Text("Último erro ao carregar lista", color = Color.White, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        if (diag == null) {
                            Text("Nenhum erro de lista registrado. Se uma lista falhar, a causa e as tentativas ficam aqui.", color = HugoColors.TextMuted, fontSize = 13.sp)
                        } else {
                            Text(
                                diag,
                                color = HugoColors.TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(12.dp)).padding(10.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HugoPillButton(label = "Copiar diagnóstico", onClick = { copy("Diagnóstico Hugo", diag) }, modifier = Modifier.height(44.dp))
                                HugoPillButton(label = "Apagar", onClick = { SyncDiagnostic.clearAll(context); syncDiag = null; message = "Diagnóstico apagado" }, modifier = Modifier.height(44.dp))
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        val log = crash
                        if (log == null) {
                            Text("Nenhum fechamento inesperado registrado.", color = HugoColors.TextMuted, fontSize = 13.sp)
                        } else {
                            Text("Último fechamento do app", color = Color.White, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                log.lineSequence().take(30).joinToString("\n"),
                                color = HugoColors.TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(12.dp)).padding(10.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HugoPillButton(label = "Copiar", onClick = { copy("Erro", log) }, modifier = Modifier.height(44.dp))
                                HugoPillButton(label = "Apagar", onClick = { CrashLog.clear(context); crash = null; message = "Registro apagado" }, modifier = Modifier.height(44.dp))
                            }
                        }
                    }

                    SettingsCat.ABOUT -> {
                        val support: @Composable (Modifier) -> Unit = { m ->
                            LinkButton("Suporte", "Tire dúvidas pelo WhatsApp", WhatsappGreen, m, onClick = { openQrLink(supportQrLink(context), true) }) {
                                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.hugo.player.R.drawable.ic_whatsapp), null, Modifier.fillMaxSize())
                            }
                        }
                        val site: @Composable (Modifier) -> Unit = { m ->
                            LinkButton("Site oficial", "Licença, download e revenda", HugoColors.Cyan, m, onClick = {
                                // na TV: abre no navegador se houver; sem navegador mostra o QR
                                openQrLink(QrLink(SITE_URL, "Site oficial", "Aponte a câmera do celular para o código e abra o site do Hugo Player", HugoColors.Cyan), false)
                            }) {
                                Icon(Icons.Rounded.Language, null, tint = HugoColors.Cyan, modifier = Modifier.fillMaxSize())
                            }
                        }
                        if (compact) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                                support(Modifier.fillMaxWidth()); site(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                                support(Modifier.weight(1f)); site(Modifier.weight(1f))
                            }
                        }
                    }
                }

                message?.let { Spacer(Modifier.height(12.dp)); Text(it, color = Color(0xFFC4B5FD), fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                Spacer(Modifier.height(22.dp))
                HugoFooterHint(left = "Hugo Player v${BuildConfig.VERSION_NAME}", onBack = onBack)
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    supportDialog()
    when (pinStep) {
        "off" -> PinDialog("PIN atual", "Para desligar o bloqueio", onSubmit = { p ->
            if (AdultLock.check(context, p)) { AdultLock.setEnabled(context, false); lockOn = false; pinStep = null; message = "Bloqueio desligado"; null } else AdultLock.pinError(context)
        }, onDismiss = { pinStep = null })
        "verify" -> PinDialog("PIN atual", "Para trocar o PIN", onSubmit = { p ->
            if (AdultLock.check(context, p)) { pinStep = "new"; null } else AdultLock.pinError(context)
        }, onDismiss = { pinStep = null })
        "new" -> PinDialog("Novo PIN", "4 a 6 números", onSubmit = { p ->
            if (AdultLock.validPinFormat(p)) { newPin = p; pinStep = "confirm"; null } else "Use 4 a 6 números"
        }, onDismiss = { pinStep = null })
        "confirm" -> PinDialog("Repita o PIN", null, onSubmit = { p ->
            if (p == newPin) {
                AdultLock.setPin(context, p)
                if (enableAfterSet) { AdultLock.setEnabled(context, true); lockOn = true }
                pinStep = null; newPin = ""; message = if (lockOn) "PIN salvo · bloqueio ligado" else "PIN salvo"; null
            } else { pinStep = "new"; "Não confere, digite de novo" }
        }, onDismiss = { pinStep = null; newPin = "" })
    }

    // renovação da licença do Player: planos + checkout (o mesmo do site; a renovação soma aos dias que ainda restam)
    if (showRenew) {
        val plans = listOf(
            Triple("semiannual", "Premium 6 meses", "R$ 29,90"),
            Triple("annual", "Premium 1 ano", "R$ 44,90"),
            Triple("lifetime", "Premium Vitalício", "R$ 119,90"),
        )
        Dialog(onDismissRequest = { if (renewBusy == null) { showRenew = false; renewError = null } }) {
            val renewFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { renewFocus.requestFocus() } }
            Column(
                Modifier.widthIn(max = 480.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.94f).dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(HugoColors.Panel)
                    .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(20.dp))
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Renovar licença", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("A renovação soma aos dias que ainda restam.", color = HugoColors.TextMuted, fontSize = 13.sp)
                plans.forEachIndexed { index, (plan, name, price) ->
                    val busy = renewBusy == plan
                    FocusSurface(
                        onClick = {
                            if (renewBusy != null) return@FocusSurface
                            renewBusy = plan
                            renewError = null
                            scope.launch {
                                try {
                                    val resp = HugoApi.post("/payments/checkout", "{\"plan\":\"$plan\"}", deviceId, deviceKey)
                                    val checkoutUrl = JSONObject(resp).optString("checkoutUrl").takeIf { it.isNotBlank() }
                                        ?: throw IllegalStateException("sem checkoutUrl")
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkoutUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    message = "Abrindo pagamento…"
                                    showRenew = false
                                } catch (e: Exception) {
                                    renewError = "Não foi possível criar o checkout. Tente de novo."
                                } finally {
                                    renewBusy = null
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(54.dp)
                            .then(if (index == 0) Modifier.focusRequester(renewFocus) else Modifier),
                        shape = RoundedCornerShape(14.dp),
                        focusedGradient = HugoFocusGradient,
                        focusBorderWidth = 2.dp,
                        focusBorderColor = Color.White,
                        focusScale = 1.02f,
                    ) { _ ->
                        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(price, color = Color(0xFFF9A8D4), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            if (busy) {
                                Spacer(Modifier.width(10.dp))
                                CircularProgressIndicator(Modifier.size(16.dp), color = HugoColors.Accent, strokeWidth = 2.dp)
                            }
                        }
                    }
                }
                renewError?.let { Text(it, color = Color(0xFFF87171), fontSize = 13.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    HugoPillButton(label = "Cancelar", onClick = { if (renewBusy == null) { showRenew = false; renewError = null } })
                }
            }
        }
    }
}

private fun platformLabel(context: Context): String {
    val pm = context.packageManager
    val device = when {
        Build.MANUFACTURER.equals("Amazon", true) -> "Fire TV"
        pm.hasSystemFeature("android.software.leanback") -> "Android TV"
        !pm.hasSystemFeature("android.hardware.touchscreen") -> "TV Box"
        else -> "Celular / tablet"
    }
    return "$device · Android ${Build.VERSION.RELEASE}"
}

private fun brDate(isoDay: String?): String? =
    isoDay?.let { Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(it) }?.destructured?.let { (y, m, d) -> "$d/$m/$y" }

private fun licenseInfo(type: String?, plan: String?, expires: String?): Pair<String, Color> {
    val until = brDate(expires)?.let { " · até $it" } ?: ""
    return when (type) {
        null -> "Carregando…" to HugoColors.TextMuted
        "trial" -> "Teste$until" to Color(0xFFFBBF24)
        "premium" -> when (plan) {
            "lifetime" -> "Premium Vitalício" to Color(0xFF34D399)
            "semiannual" -> "Premium 6 meses$until" to Color(0xFF34D399)
            else -> "Premium Anual$until" to Color(0xFF34D399)
        }
        "expired" -> "Expirada" to Color(0xFFF87171)
        "trial_denied" -> "Teste já usado neste aparelho" to Color(0xFFF87171)
        "indisponível" -> "Sem conexão agora" to HugoColors.TextMuted
        else -> type to HugoColors.TextMuted
    }
}

@Composable
private fun RailItem(label: String, icon: ImageVector, compact: Boolean, active: Boolean, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        onFocused = onFocused,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.03f),
        selected = active,
        selectedGradient = HugoFocusGradient,
        focusedGradient = HugoFocusGradient,
        focusBorderWidth = 2.dp,
        focusBorderColor = Color.White,
        borderColor = Color.White.copy(alpha = 0.06f),
        focusScale = 1.02f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize().padding(horizontal = if (compact) 0.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
        ) {
            Icon(
                icon, contentDescription = label,
                tint = if (active || focused) Color.White else HugoColors.TextMuted,
                modifier = Modifier.size(22.dp),
            )
            if (!compact) {
                Spacer(Modifier.width(12.dp))
                Text(
                    label,
                    color = if (active || focused) Color.White else Color(0xFFD6DCEC),
                    fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (active) {
                    Icon(
                        Icons.Rounded.ChevronRight, null,
                        tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

/** Cartão de informação: rótulo pequeno em cima, valor grande; OK/segurar opcionais. */
@Composable
private fun InfoCard(
    label: String, value: String, caption: String?, modifier: Modifier,
    valueColor: Color = Color.White,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: ImageVector? = null,
) {
    if (onClick == null && onLongClick == null) {
        // só informação: sem foco nem clique (item morto no D-pad confunde)
        Row(
            modifier.heightIn(min = 92.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(HugoColors.Glass)
                .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(17.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label.uppercase(), color = HugoColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                Spacer(Modifier.height(4.dp))
                Text(value, color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (caption != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(caption, color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) Icon(trailing, null, tint = HugoColors.Accent, modifier = Modifier.size(20.dp))
        }
        return
    }
    var longPressed by remember { mutableStateOf(false) }
    FocusSurface(
        onClick = { onClick?.invoke() },
        onLongClick = onLongClick,
        modifier = modifier.heightIn(min = 92.dp)
            .then(
                if (onLongClick == null) Modifier else Modifier.onPreviewKeyEvent { ev ->
                    // controle: segurar OK = ação longa (copiar)
                    val code = ev.key.nativeKeyCode
                    val ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
                    when {
                        ev.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && ok && ev.nativeKeyEvent.repeatCount > 0 -> { if (!longPressed) { longPressed = true; onLongClick() }; true }
                        ev.type == androidx.compose.ui.input.key.KeyEventType.KeyUp && ok && longPressed -> { longPressed = false; true }
                        else -> false
                    }
                }
            ),
        shape = RoundedCornerShape(17.dp),
        focusedGradient = androidx.compose.ui.graphics.Brush.horizontalGradient(
            listOf(HugoColors.Accent.copy(alpha = 0.40f), HugoColors.Pink.copy(alpha = 0.32f))
        ),
        focusBorderWidth = 2.dp,
        focusBorderColor = Color.White,
        focusScale = 1.02f,
    ) { focused ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label.uppercase(), color = HugoColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                Spacer(Modifier.height(4.dp))
                Text(value, color = valueColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (caption != null && (focused || onClick == null)) {
                    Spacer(Modifier.height(3.dp))
                    Text(caption, color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                }
            }
            if (trailing != null) Icon(trailing, null, tint = HugoColors.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

/** Painel de vidro escuro que agrupa os controles de uma categoria. */
@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(HugoColors.Glass)
            .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(18.dp))
            .padding(20.dp),
        content = content,
    )
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), color = HugoColors.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
    Spacer(Modifier.height(9.dp))
}

/** Chip de opção: selecionado acende o gradiente; foco com borda clara. */
@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        selected = selected,
        selectedGradient = HugoFocusGradient,
        focusedGradient = HugoFocusGradient,
        shape = RoundedCornerShape(50),
        focusScale = 1.04f,
        modifier = Modifier.height(42.dp),
    ) { focused ->
        Box(Modifier.align(Alignment.Center).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (selected || focused) Color.White else HugoColors.TextMuted,
                fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
        }
    }
}

/** Botão grande de link (Site e suporte): ícone grande à esquerda, título e subtítulo; foco = borda na cor do botão. */
@Composable
private fun LinkButton(title: String, subtitle: String, accent: Color, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(112.dp),
        shape = RoundedCornerShape(18.dp),
        focusedColor = accent.copy(alpha = 0.16f).compositeOver(HugoColors.GlassLight),
        focusBorderWidth = 3.dp,
        focusBorderColor = accent,
        focusScale = 1.03f,
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(accent.copy(alpha = if (focused) 0.22f else 0.12f)).padding(12.dp),
                contentAlignment = Alignment.Center,
            ) { icon() }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = if (focused) Color.White.copy(alpha = 0.85f) else HugoColors.TextMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


/** VPN WireGuard automática: importar .conf, ligar sozinha no 403, desligar, remover. */
@Composable
private fun VpnSettings(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by VpnManager.status.collectAsState()
    val active by VpnManager.activeCountry.collectAsState()
    var countries by remember { mutableStateOf(VpnManager.countries()) }
    var auto by remember { mutableStateOf(VpnManager.autoEnabled) }
    val country = VpnManager.DEFAULT_COUNTRY
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        VpnManager.importConfig(country, uri)
            .onSuccess { countries = VpnManager.countries(); onMessage(tr("Config da VPN importada") + " ($it)") }
            .onFailure { onMessage(tr("Arquivo .conf inválido") + ": ${it.message.orEmpty().take(80)}") }
    }
    Text("VPN automática (WireGuard)", color = Color.White, fontSize = 14.sp)
    Text("Liga sozinha só quando o provedor recusa esta internet (erro 403) e tenta de novo.", color = HugoColors.TextMuted, fontSize = 12.sp)
    val statusText = when (status) {
        VpnManager.Status.ON -> tr("Ligada") + " (${active ?: country})"
        VpnManager.Status.CONNECTING -> tr("Conectando...")
        VpnManager.Status.NEEDS_CONSENT -> tr("Permissão de VPN negada")
        VpnManager.Status.ERROR -> tr("Não conectou")
        VpnManager.Status.OFF -> tr("Desligada")
    }
    val remote = remember(status) { VpnManager.remoteCountries() }
    val cfgText = when {
        countries.isNotEmpty() -> tr("Configs") + ": " + countries.joinToString(", ")
        remote.isNotEmpty() -> tr("Automática") + ": " + remote.joinToString(", ")
        else -> tr("Automática: baixa do servidor quando precisar")
    }
    Text("$statusText · $cfgText", color = HugoColors.TextMuted, fontSize = 12.sp)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Ligar sozinha quando precisar", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = auto, onCheckedChange = { auto = it; VpnManager.autoEnabled = it }, colors = SwitchDefaults.colors(checkedTrackColor = HugoColors.Accent))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HugoPillButton(label = tr("Importar .conf") + " ($country)", onClick = {
            runCatching { picker.launch(arrayOf("*/*")) }.onFailure { onMessage(tr("Sem seletor de arquivos neste aparelho")) }
        }, modifier = Modifier.height(44.dp))
        if (status == VpnManager.Status.ON) HugoPillButton(label = tr("Desligar VPN"), onClick = {
            scope.launch { VpnManager.disconnect(); onMessage(tr("VPN desligada")) }
        }, modifier = Modifier.height(44.dp))
        if (countries.isNotEmpty()) HugoPillButton(label = tr("Remover"), onClick = {
            scope.launch { VpnManager.disconnect(); VpnManager.removeConfig(country); countries = VpnManager.countries(); onMessage(tr("Config da VPN removida")) }
        }, modifier = Modifier.height(44.dp))
    }
}
