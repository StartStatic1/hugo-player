package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.HugoApi
import com.hugo.player.data.LicenseGuard
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoLogo
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Trava de licença única (por dentro do UpdateGate). Antes da ativação não faz nada.
 * Confere no arranque, ao voltar ao app (no máximo a cada 10 min, ou sempre se estiver bloqueado)
 * e quando alguém pede (ativação). Sem internet usa a última resposta do servidor.
 */
@Composable
fun LicenseGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(if (DeviceIdentity.isActivationDone(context)) LicenseGuard.decide(LicenseGuard.Check.Unknown, LicenseGuard.last(context)) else null) }
    var checking by remember { mutableStateOf(false) }
    var lastCheckAt by remember { mutableLongStateOf(0L) }
    val tick by LicenseGuard.recheck.collectAsState()
    val scope = rememberCoroutineScope()

    fun runCheck() {
        if (!DeviceIdentity.isActivationDone(context) || checking) return
        checking = true
        scope.launch {
            try { blocked = LicenseGuard.check(context) } finally { checking = false; lastCheckAt = System.currentTimeMillis() }
        }
    }
    LaunchedEffect(tick) { runCheck() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && (blocked != null || System.currentTimeMillis() - lastCheckAt > 10 * 60_000L)) runCheck()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val b = blocked
    if (b != null) LicenseBlockedScreen(b, checking, onRecheck = { runCheck() }) else content()
}

@Composable
private fun LicenseBlockedScreen(s: LicenseGuard.Snapshot, checking: Boolean, onRecheck: () -> Unit) {
    val context = LocalContext.current
    val identity = remember { DeviceIdentity.get(context) }
    val scope = rememberCoroutineScope()
    val (openQr, qrDialog) = rememberQrLinkOpener()
    val (openSupport, supportDialog) = rememberSupportWhatsapp()
    var busyPlan by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }
    BackHandler { (context as? Activity)?.finish() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); runCatching { firstFocus.requestFocus() } }

    val (title, message) = when {
        s.pending != null -> "Teste grátis aguardando liberação" to
            "O teste deste aparelho ainda não foi liberado. Fale com o suporte ou ative um plano para usar o Hugo Player."
        s.trialDenied -> "Teste grátis já usado" to "Este aparelho já usou o teste grátis. Ative um plano para continuar."
        s.plan == "trial" -> "Seu teste grátis acabou" to "Escolha um plano para continuar usando o Hugo Player."
        else -> "Sua licença venceu" to "Renove para continuar usando o Hugo Player. A renovação soma aos dias que ainda restarem."
    }
    val plans = listOf(
        Triple("semiannual", "Premium 6 meses", "R$ 29,90"),
        Triple("annual", "Premium 1 ano", "R$ 44,90"),
        Triple("lifetime", "Premium Vitalício", "R$ 119,90"),
    )

    Box(Modifier.fillMaxSize().hugoBackdrop(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 600.dp).padding(24.dp)
                .background(HugoColors.Card, RoundedCornerShape(20.dp))
                .border(1.dp, Color(0xFF1F2638), RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HugoLogo(markSize = 36.dp, textSize = 24.sp)
            Icon(Icons.Default.Lock, null, tint = HugoColors.Accent, modifier = Modifier.size(40.dp))
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(message, color = HugoColors.TextMuted, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
            Text("ID ${identity.deviceId}   ·   KEY ${identity.deviceKey}", color = HugoColors.TextMuted, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
            plans.forEachIndexed { i, (plan, name, price) ->
                GateButton(
                    modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                    color = HugoColors.CardAlt,
                    onClick = {
                        if (busyPlan != null) return@GateButton
                        busyPlan = plan; error = null
                        scope.launch {
                            try {
                                val resp = HugoApi.post("/payments/checkout", "{\"plan\":\"$plan\"}", identity.deviceId, identity.deviceKey)
                                val url = JSONObject(resp).optString("checkoutUrl").takeIf { it.isNotBlank() } ?: error("sem checkoutUrl")
                                openQr(QrLink(url, "Pagamento", "Aponte a câmera do celular para pagar. Depois toque em \"Já paguei\".", HugoColors.Accent), true)
                            } catch (e: Exception) {
                                error = "Não foi possível abrir o pagamento agora. Tente de novo."
                            } finally { busyPlan = null }
                        }
                    },
                ) {
                    Text(name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(price, color = HugoColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    if (busyPlan == plan) { Spacer(Modifier.width(10.dp)); CircularProgressIndicator(Modifier.size(16.dp), color = HugoColors.Accent, strokeWidth = 2.dp) }
                }
            }
            error?.let { Text(it, color = Color(0xFFF87171), fontSize = 14.sp, textAlign = TextAlign.Center) }
            GateButton(color = HugoColors.Accent, onClick = onRecheck) {
                Text(if (checking) "Verificando…" else "Já paguei · verificar de novo", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
            GateButton(color = Color(0x1A25D366), onClick = openSupport) {
                Text("Suporte no WhatsApp", color = WhatsappGreen, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
            Text("Também dá para pagar no site hugo.streamflixvip.online com o ID e a KEY acima.", color = HugoColors.TextDim, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
    qrDialog()
    supportDialog()
}

@Composable
private fun GateButton(color: Color, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(12.dp),
        color = color,
        focusedColor = HugoColors.Accent.copy(alpha = 0.55f),
        focusBorderWidth = 3.dp,
        focusBorderColor = Color.White,
        focusScale = 1.02f,
    ) { _ ->
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
