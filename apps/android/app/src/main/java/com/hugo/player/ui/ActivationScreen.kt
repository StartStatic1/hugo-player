package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.HugoApi
import com.hugo.player.data.LicenseGuard
import org.json.JSONObject
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoIconButton
import com.hugo.player.ui.components.HugoLogo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tela única de início/ativação (v8): TUDO aqui — planos, comprar, "já paguei
 * verificar", suporte e copiar ID/Key — sem botão Continuar e sem segunda tela.
 * Celular deitado (~360dp de altura) e TV, sem rolar. Plano pago ativo entra
 * direto; teste grátis disponível entra pelo botão de teste; teste recusado/
 * vencido ou licença vencida ([blockedTitle]/[blockedMessage], vindos do
 * LicenseGate) ficam nesta mesma tela até ativar um plano.
 */
@Composable
fun ActivationScreen(
    onActivated: (String, String) -> Unit,
    blockedTitle: String? = null,
    blockedMessage: String? = null,
) {
    val context = LocalContext.current
    val identity = remember { DeviceIdentity.get(context) }
    val scope = rememberCoroutineScope()
    var registered by remember { mutableStateOf<Boolean?>(null) }
    // estado do teste vindo do servidor (manda no aviso e no botão) + marca local antiga
    var licenseSnapshot by remember { mutableStateOf<LicenseGuard.Snapshot?>(null) }
    var localTrialDenied by remember { mutableStateOf(DeviceIdentity.isTrialDenied(context)) }
    val primaryFocus = remember { FocusRequester() }
    // qual botão acabou de copiar ("id" / "key" / "both") — vira "Copiado!" por 2s
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) { if (copied != null) { delay(2000); copied = null } }

    fun copy(which: String, label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        copied = which
    }

    suspend fun register() {
        registered = null
        registered = DeviceIdentity.ensureRegistered(context)
        localTrialDenied = DeviceIdentity.isTrialDenied(context)
    }
    var busyPlan by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val (openQr, qrDialog) = rememberQrLinkOpener()

    fun enter() {
        DeviceIdentity.setActivationDone(context)
        LicenseGuard.requestRecheck()
        onActivated(identity.deviceId, identity.deviceKey)
    }

    // já pagou (aqui ou no site)? entra direto, sem tocar em nada
    suspend fun checkPaid(manual: Boolean) {
        if (verifying) return
        verifying = true
        try {
            val body = HugoApi.get("/devices/status", identity.deviceId, identity.deviceKey, readTimeoutMs = 20_000)
            val snap = LicenseGuard.Snapshot.fromStatus(body, System.currentTimeMillis())
            LicenseGuard.save(context, snap)
            licenseSnapshot = snap
            localTrialDenied = DeviceIdentity.isTrialDenied(context)
            when {
                snap.active && snap.plan != "trial" -> enter()
                manual -> notice = LicenseGuard.manualCheckNotice(snap)
            }
        } catch (e: Exception) {
            if (manual) notice = "Não foi possível verificar agora. Confira a internet e tente de novo."
        } finally { verifying = false }
    }

    fun buy(plan: String) {
        if (busyPlan != null) return
        busyPlan = plan; notice = null
        scope.launch {
            try {
                val resp = HugoApi.post("/payments/checkout", "{\"plan\":\"$plan\"}", identity.deviceId, identity.deviceKey)
                val url = JSONObject(resp).optString("checkoutUrl").takeIf { it.isNotBlank() } ?: error("sem checkoutUrl")
                openQr(QrLink(url, "Pagamento", "Aponte a câmera do celular para pagar. Depois toque em \"Já paguei\".", HugoColors.Accent), true)
            } catch (e: Exception) {
                notice = "Não foi possível abrir o pagamento agora. Tente de novo ou fale com o suporte."
            } finally { busyPlan = null }
        }
    }

    LaunchedEffect(Unit) { register(); checkPaid(manual = false) }
    val showTrialButton = LicenseGuard.trialButtonVisible(licenseSnapshot, localTrialDenied, blockedTitle != null)
    val trialDeniedNotice = LicenseGuard.trialDeniedNoticeVisible(licenseSnapshot, localTrialDenied)
    LaunchedEffect(registered, showTrialButton) { if (registered == true) runCatching { primaryFocus.requestFocus() } }

    BoxWithConstraints(Modifier.fillMaxSize().hugoBackdrop()) {
        // paisagem de celular tem ~360dp de altura: tudo encolhe junto, nada rola
        val compact = maxHeight < 460.dp
        Row(
            Modifier.fillMaxSize().padding(
                horizontal = if (compact) 26.dp else 44.dp,
                vertical = if (compact) 10.dp else 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 26.dp else 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // ---------- esquerda: ID + Key copiáveis ----------
            Column(Modifier.weight(1.05f)) {
                HugoLogo(markSize = if (compact) 34.dp else 44.dp, textSize = if (compact) 24.sp else 30.sp)
                Spacer(Modifier.height(if (compact) 7.dp else 16.dp))
                Text(blockedTitle ?: "Ative seu Hugo Player", color = Color.White, fontSize = if (compact) 22.sp else 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Text(
                    blockedMessage ?: "Adicione suas playlists no site com o ID e a Key. Aqui você entra com o teste grátis ou ativa um plano.",
                    color = HugoColors.TextMuted, fontSize = if (compact) 12.sp else 14.sp, lineHeight = if (compact) 16.sp else 20.sp, maxLines = 2,
                )
                Spacer(Modifier.height(if (compact) 9.dp else 18.dp))
                Column(
                    Modifier.fillMaxWidth()
                        .background(HugoColors.Card, RoundedCornerShape(16.dp))
                        .border(1.dp, Color(0xFF1F2638), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 16.dp)
                ) {
                    CopyRow(
                        label = "DEVICE ID", value = identity.deviceId, compact = compact,
                        valueColor = Color.White, copied = copied == "id",
                        onCopy = { copy("id", "Device ID", identity.deviceId) },
                    )
                    Spacer(Modifier.height(if (compact) 7.dp else 12.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
                    Spacer(Modifier.height(if (compact) 7.dp else 12.dp))
                    CopyRow(
                        label = "KEY", value = identity.deviceKey, compact = compact,
                        valueColor = HugoColors.Accent, copied = copied == "key",
                        onCopy = { copy("key", "Device Key", identity.deviceKey) },
                    )
                }
                Spacer(Modifier.height(if (compact) 7.dp else 12.dp))
                FocusSurface(
                    onClick = { copy("both", "ID + Key", "ID ${identity.deviceId} · KEY ${identity.deviceKey}") },
                    modifier = Modifier.fillMaxWidth().height(if (compact) 38.dp else 46.dp),
                    color = Color.White.copy(alpha = 0.06f),
                    focusedColor = HugoColors.Accent.copy(alpha = 0.45f),
                    focusBorderColor = Color.White,
                    focusScale = 1.01f,
                    shape = RoundedCornerShape(12.dp),
                ) { _ ->
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (copied == "both") Icons.Default.Check else Icons.Default.ContentCopy, null,
                            tint = if (copied == "both") Color(0xFF34D399) else Color.White, modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (copied == "both") "Copiado!" else "Copiar ID + Key juntos",
                            color = if (copied == "both") Color(0xFF34D399) else Color.White,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(if (compact) 7.dp else 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (registered) {
                        null -> {
                            CircularProgressIndicator(Modifier.size(15.dp), color = HugoColors.Accent, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Registrando dispositivo...", color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1)
                        }
                        true -> if (trialDeniedNotice) {
                            Icon(Icons.Default.CloudOff, null, tint = Color(0xFFFBBF24), modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Este aparelho já usou o teste grátis: ative um plano com o ID e a Key.",
                                color = Color(0xFFFBBF24), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, modifier = Modifier.weight(1f),
                            )
                        } else {
                            Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF34D399), modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Dispositivo registrado", color = Color(0xFF34D399), fontSize = 12.sp, maxLines = 1)
                        }
                        false -> {
                            Icon(Icons.Default.CloudOff, null, tint = Color(0xFFFBBF24), modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Sem conexão com o servidor", color = Color(0xFFFBBF24), fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            HugoIconButton(Icons.Default.Refresh, "Tentar de novo", onClick = { scope.launch { register() } }, label = "Tentar")
                        }
                    }
                }
            }

            // ---------- direita: planos + continuar ----------
            Column(Modifier.weight(1f)) {
                Text("Planos Premium", color = Color.White, fontSize = if (compact) 20.sp else 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Text("Pix ou cartão · ativa na hora", color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.height(if (compact) 6.dp else 14.dp))
                // mesmos planos/preços da tela de planos e da renovação (Ajustes)
                PlanRow("6 meses", "R$ 29,90", highlight = false, compact = compact, busy = busyPlan == "semiannual") { buy("semiannual") }
                Spacer(Modifier.height(if (compact) 5.dp else 10.dp))
                PlanRow("1 ano", "R$ 44,90", highlight = true, compact = compact, busy = busyPlan == "annual") { buy("annual") }
                Spacer(Modifier.height(if (compact) 5.dp else 10.dp))
                PlanRow("Vitalício", "R$ 119,90", highlight = false, compact = compact, busy = busyPlan == "lifetime") { buy("lifetime") }
                Spacer(Modifier.height(if (compact) 5.dp else 10.dp))
                Text(
                    notice ?: if (trialDeniedNotice) "Teste grátis já usado neste aparelho. Para continuar, ative um plano."
                    else "Toque num plano para pagar (Pix ou cartão). Também dá pelo site com o ID e a Key.",
                    color = if (notice != null || trialDeniedNotice) Color(0xFFFBBF24) else HugoColors.TextDim,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(if (compact) 7.dp else 16.dp))
                // sem Continuar e sem segunda tela: teste disponível entra daqui;
                // bloqueado (teste recusado/vencido, licença vencida) só sai ativando
                // um plano — o "já paguei" verifica e entra sozinho quando confirmar.
                // Quem manda é o servidor: teste ativo mostra o botão mesmo com
                // marca antiga de "já usou"; teste recusado mostra o aviso, sem botão.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showTrialButton) {
                        Button(
                            onClick = { if (registered == true) enter() },
                            enabled = registered == true,
                            colors = ButtonDefaults.buttonColors(containerColor = HugoColors.Accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(if (compact) 42.dp else 54.dp).focusRequester(primaryFocus)
                        ) {
                            Text(
                                when (registered) {
                                    null -> "Registrando..."
                                    false -> "Sem conexão"
                                    else -> "Entrar com teste grátis"
                                },
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(18.dp))
                        }
                    }
                    FocusSurface(
                        onClick = { scope.launch { checkPaid(manual = true) } },
                        modifier = Modifier.weight(1f).height(if (compact) 42.dp else 54.dp)
                            .then(if (!showTrialButton) Modifier.focusRequester(primaryFocus) else Modifier),
                        color = if (!showTrialButton) HugoColors.Accent else Color.White.copy(alpha = 0.08f),
                        focusedColor = HugoColors.Accent.copy(alpha = 0.45f),
                        focusBorderColor = Color.White,
                        focusScale = 1.01f,
                        shape = RoundedCornerShape(12.dp),
                    ) { _ ->
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            if (verifying) {
                                CircularProgressIndicator(Modifier.size(15.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(Modifier.width(7.dp))
                            }
                            Text(
                                if (verifying) "Verificando…" else "Já paguei · verificar",
                                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                val (openSupport, supportDialog) = rememberSupportWhatsapp()
                FocusSurface(
                    onClick = openSupport,
                    modifier = Modifier.fillMaxWidth().height(if (compact) 36.dp else 46.dp),
                    color = Color(0x1A25D366),
                    focusedColor = Color(0x4025D366),
                    focusBorderColor = WhatsappGreen,
                    focusScale = 1.01f,
                    shape = RoundedCornerShape(12.dp),
                ) { _ ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Precisa de ajuda? Suporte no WhatsApp", color = WhatsappGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                supportDialog()
                qrDialog()
            }
        }
    }
}

/** Rótulo + valor + botão Copiar (focável no D-pad, vira "Copiado!" ao copiar). */
@Composable
private fun CopyRow(label: String, value: String, compact: Boolean, valueColor: Color, copied: Boolean, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = HugoColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
            Text(
                value, color = valueColor,
                fontSize = if (compact) 19.sp else 24.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        FocusSurface(
            onClick = onCopy,
            modifier = Modifier.height(if (compact) 38.dp else 44.dp),
            color = HugoColors.Pink,
            focusedColor = HugoColors.Pink,
            focusBorderWidth = 2.dp,
            focusBorderColor = Color.White,
            focusScale = 1.04f,
            shape = RoundedCornerShape(11.dp),
        ) { _ ->
            Row(
                Modifier.fillMaxHeight().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (copied) Icons.Default.Check else Icons.Default.ContentCopy, null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (copied) "Copiado!" else "Copiar", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/** Linha de plano do template: nome à esquerda, preço grande à direita; o anual acende em rosa. */
@Composable
private fun PlanRow(name: String, price: String, highlight: Boolean, compact: Boolean, busy: Boolean = false, onClick: () -> Unit = {}) {
    FocusSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(if (compact) 42.dp else 62.dp),
        color = if (highlight) HugoColors.Pink else HugoColors.Card,
        focusedColor = if (highlight) HugoColors.Pink else HugoColors.Accent.copy(alpha = 0.45f),
        focusBorderWidth = 2.dp,
        focusBorderColor = Color.White,
        focusScale = 1.01f,
        shape = RoundedCornerShape(14.dp),
    ) { _ ->
    Row(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = if (compact) 16.sp else 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (!compact) Text("Pix ou cartão · ativa na hora", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, maxLines = 1)
        }
        if (highlight) {
            Text(
                "MAIS ESCOLHIDO", color = HugoColors.Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
                modifier = Modifier.background(Color(0x33000000), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(price, color = Color.White, fontSize = if (compact) 18.sp else 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        if (busy) {
            Spacer(Modifier.width(10.dp))
            CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
        }
    }
    }
}
