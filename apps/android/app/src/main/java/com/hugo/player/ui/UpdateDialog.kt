package com.hugo.player.ui

import com.hugo.player.ui.components.hugoBackdrop

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.BuildConfig
import com.hugo.player.data.AppUpdate
import com.hugo.player.data.UpdateInfo
import com.hugo.player.data.UpdateStep
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoCompactDialog
import kotlinx.coroutines.launch

/**
 * Atualização: confere a versão no arranque (e quando o servidor responde 426).
 *  - abaixo da versão mínima → tela que NÃO dá para fechar até atualizar;
 *  - só existe versão nova → popup com "Depois".
 * Sem internet o app não trava (só continua bloqueado se o último aviso já dizia que estava velho).
 */
@Composable
fun UpdateGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    val tick by AppUpdate.recheck.collectAsState()
    LaunchedEffect(tick) { info = AppUpdate.checkWithGate(context) }

    val current = info
    if (current != null && current.mandatory) {
        ForcedUpdateScreen(current, onRetryCheck = { AppUpdate.requestRecheck() })
        return
    }
    content()
    if (current != null && !dismissed) OptionalUpdateDialog(current) { dismissed = true }
}

@Composable
private fun ForcedUpdateScreen(info: UpdateInfo, onRetryCheck: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<UpdateStep>(UpdateStep.Idle) }
    val installError by com.hugo.player.data.ApkInstall.lastError.collectAsState()
    LaunchedEffect(installError) { installError?.let { step = UpdateStep.Failed(it) } }
    val buttonFocus = remember { FocusRequester() }
    BackHandler { /* bloqueado: não sai sem atualizar */ }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); runCatching { buttonFocus.requestFocus() } }

    Box(Modifier.fillMaxSize().hugoBackdrop(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp).padding(16.dp)
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.94f).dp)
                .background(HugoColors.Card, RoundedCornerShape(16.dp))
                .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Default.SystemUpdate, null, tint = HugoColors.Accent, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(8.dp))
            Text("Atualização obrigatória", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(
                "Esta versão do Hugo Player (v${BuildConfig.VERSION_NAME}) não funciona mais. " +
                    "Instale a versão ${info.versionName.ifBlank { "nova" }} para continuar assistindo.",
                color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
            )
            if (info.offline) {
                Spacer(Modifier.height(10.dp))
                Text("Sem internet agora. Conecte o aparelho à internet para baixar a atualização.", color = Color(0xFFFBBF24), fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(16.dp))
            FocusSurface(
                onClick = {
                    if (step.busy) return@FocusSurface
                    scope.launch {
                        runAppUpdate(context, info.apkUrl, resolveUrl = false) { step = it }
                        if (step is UpdateStep.Failed && info.offline) onRetryCheck()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(46.dp).focusRequester(buttonFocus),
                color = HugoColors.Accent,
                focusedColor = HugoColors.Accent,
                focusBorderWidth = 3.dp,
                focusBorderColor = Color.White,
                focusScale = 1.03f,
                shape = RoundedCornerShape(14.dp),
            ) { _ ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(updateButtonText(step, "Baixar e instalar"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (step != UpdateStep.Idle) {
                Spacer(Modifier.height(14.dp))
                UpdateProgress(step)
            }
            Spacer(Modifier.height(10.dp))
            Text("Depois de instalar, abra o Hugo Player de novo.", color = HugoColors.TextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun OptionalUpdateDialog(current: UpdateInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var step by remember { mutableStateOf<UpdateStep>(UpdateStep.Idle) }
    val installError by com.hugo.player.data.ApkInstall.lastError.collectAsState()
    LaunchedEffect(installError) { installError?.let { step = UpdateStep.Failed(it) } }
    val scope = rememberCoroutineScope()
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(150); runCatching { confirmFocus.requestFocus() } }
    HugoCompactDialog(onDismissRequest = { if (!step.busy) onDismiss() }, maxWidth = 420.dp) {
        Text(
            if (current.versionName.isNotBlank()) "Atualização ${current.versionName}" else "Atualização disponível",
            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            current.notes.ifBlank { "Nova versão disponível." },
            color = HugoColors.TextMuted, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
            maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
        )
        if (step != UpdateStep.Idle) {
            Spacer(Modifier.height(12.dp))
            UpdateProgress(step)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // botões continuam focáveis durante o download (o D-pad não perde o foco); só ignoram o clique
            FocusSurface(
                onClick = { if (!step.busy) onDismiss() },
                modifier = Modifier.weight(1f).height(42.dp),
                color = HugoColors.CardAlt,
                focusedColor = HugoColors.CardAlt,
                focusBorderWidth = 2.dp,
                focusBorderColor = Color.White,
                focusScale = 1.02f,
                shape = RoundedCornerShape(11.dp),
            ) { _ ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Depois", color = if (step.busy) Color.Gray else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            FocusSurface(
                onClick = {
                    if (step.busy) return@FocusSurface
                    scope.launch { runAppUpdate(context, current.apkUrl, resolveUrl = false) { step = it } }
                },
                modifier = Modifier.weight(1.5f).height(42.dp).focusRequester(confirmFocus),
                color = HugoColors.Accent,
                focusedColor = HugoColors.Accent,
                focusBorderWidth = 2.dp,
                focusBorderColor = Color.White,
                focusScale = 1.02f,
                shape = RoundedCornerShape(11.dp),
            ) { _ ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(updateButtonText(step, "Baixar e instalar"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
