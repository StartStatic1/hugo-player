package com.hugo.player.ui


import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hugo.player.data.DeviceIdentity
import com.hugo.player.data.LicenseGuard
import kotlinx.coroutines.launch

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


/**
 * Bloqueado (teste recusado/vencido, licença vencida): a MESMA tela única de
 * início/ativação — planos, comprar, verificar, suporte e copiar ID/Key —
 * sem segunda tela. Pagou e verificou, o LicenseGate reavalia e libera.
 */
@Composable
private fun LicenseBlockedScreen(s: LicenseGuard.Snapshot, checking: Boolean, onRecheck: () -> Unit) {
    val context = LocalContext.current
    BackHandler { (context as? Activity)?.finish() }
    val (title, message) = when {
        s.pending != null -> "Teste grátis aguardando liberação" to
            "O teste deste aparelho ainda não foi liberado. Fale com o suporte ou ative um plano aqui mesmo."
        s.trialDenied -> "Teste grátis já usado" to "Este aparelho já usou o teste grátis. Ative um plano aqui mesmo para usar o Hugo Player."
        s.plan == "trial" -> "Seu teste grátis acabou" to "Escolha um plano aqui mesmo para continuar usando o Hugo Player."
        else -> "Sua licença venceu" to "Renove aqui mesmo para continuar usando o Hugo Player. A renovação soma aos dias que ainda restarem."
    }
    ActivationScreen(
        onActivated = { _, _ -> onRecheck() },
        blockedTitle = title,
        blockedMessage = message,
    )
}
