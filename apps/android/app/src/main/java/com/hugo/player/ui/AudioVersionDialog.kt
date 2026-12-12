package com.hugo.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hugo.player.ui.components.HugoColors

/** Gradiente de foco da folha (cor original violeta → rosa). */
private val SheetFocusGradient = Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF9333EA), Color(0xFFEC4899)))

/**
 * Folha lateral direita fina (mesmo desenho do card de áudio/legendas, template v6):
 * título + ✕ no topo, opções em linhas, fecha no ✕, no Voltar ou tocando fora.
 * O toque fora é consumido pela folha e não atravessa para a tela de trás.
 */
@Composable
private fun SideSheet(title: String, question: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 500.dp // celular paisagem; TV mantém respiro maior
            val sheetWidth = minOf(if (compact) 292.dp else 340.dp, maxWidth * 0.42f)
            Box(
                Modifier.fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            )
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(sheetWidth)
                    .padding(end = if (compact) 10.dp else 18.dp, top = if (compact) 10.dp else 18.dp, bottom = if (compact) 10.dp else 18.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0B0B22))
                    .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(18.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 12.dp else 16.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontSize = if (compact) 16.sp else 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(question, color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeFocused by closeInteraction.collectIsFocusedAsState()
                    Box(
                        Modifier.size(34.dp).clip(CircleShape)
                            .then(
                                if (closeFocused) Modifier.background(SheetFocusGradient).border(2.dp, Color.White, CircleShape)
                                else Modifier.background(Color(0x1AFFFFFF))
                            )
                            .focusable(interactionSource = closeInteraction)
                            .clickable(interactionSource = closeInteraction, indication = null, onClick = onDismiss)
                            .semantics { contentDescription = "Fechar" },
                        contentAlignment = Alignment.Center,
                    ) { Text("✕", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                }
                Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
                content()
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.height(8.dp))
                Text("Fecha no ✕, no Voltar ou tocando fora.", color = HugoColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Linha de opção da folha: selecionada = rosa cheio com ✓; focada = gradiente + borda branca. */
@Composable
private fun SheetRow(label: String, selected: Boolean = false, muted: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(
                when {
                    focused -> Modifier.background(SheetFocusGradient).border(2.dp, Color.White, RoundedCornerShape(10.dp))
                    selected -> Modifier.background(HugoColors.Pink)
                    muted -> Modifier.background(HugoColors.CardAlt)
                    else -> Modifier.background(Color(0xFF1E293B))
                }
            )
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.CenterStart) {
            if (selected) Text("✓", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Escolha Dublado / Legendado: card PEQUENO e CENTRADO, só do tamanho do
 * conteúdo (título + as duas opções) — nada de folha grande na lateral.
 * Controle: ▲▼ e OK; Voltar ou toque fora fecha.
 */
@Composable
fun AudioVersionDialog(title: String, onDubbed: () -> Unit, onSubtitled: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 500.dp
            Box(
                Modifier.fillMaxSize().background(Color(0x73000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            )
            Column(
                Modifier
                    .align(Alignment.Center)
                    .width(minOf(if (compact) 300.dp else 340.dp, maxWidth * 0.86f))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0B0B22))
                    .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(18.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 16.dp)
            ) {
                Text(title, color = Color.White, fontSize = if (compact) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Como quer assistir?", color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SheetRow("Dublado", modifier = Modifier.focusRequester(first), onClick = onDubbed)
                    SheetRow("Legendado", onClick = onSubtitled)
                }
            }
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(120); runCatching { first.requestFocus() } }
}

/**
 * Escolha entre várias versões (qualidade do canal; Dublado / Legendado / 4K do filme).
 * Lista vertical na folha lateral (▲▼ e OK; Voltar fecha). [selected] ganha ✓ e o foco inicial.
 */
@Composable
fun VersionPickerDialog(
    title: String,
    question: String,
    options: List<String>,
    selected: Int? = null,
    extraLabel: String? = null,
    onExtra: () -> Unit = {},
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    val focusIdx = (selected ?: 0).coerceIn(0, (options.size - 1).coerceAtLeast(0))
    SideSheet(title = title, question = question, onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEachIndexed { i, label ->
                SheetRow(
                    label,
                    selected = i == selected,
                    modifier = if (i == focusIdx) Modifier.focusRequester(first) else Modifier,
                ) { onPick(i) }
            }
            if (extraLabel != null) SheetRow(extraLabel, muted = true, onClick = onExtra)
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(120); runCatching { first.requestFocus() } }
}
