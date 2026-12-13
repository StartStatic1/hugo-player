package com.hugo.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hugo.player.ui.components.HugoColors

/** Gradiente de foco (cor original violeta → rosa). */
private val CardFocusGradient = Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF9333EA), Color(0xFFEC4899)))

/**
 * Card PEQUENO e CENTRADO de escolha (Dublado/Legendado, versões, qualidade):
 * só do tamanho do conteúdo, no meio da tela — nada de folha grande na lateral.
 * Fecha no ✕, no Voltar ou tocando fora; o toque fora não atravessa para trás.
 */
@Composable
private fun CenteredChoiceCard(
    title: String,
    question: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 500.dp // celular paisagem; TV mantém respiro maior
            Box(
                Modifier.fillMaxSize().background(Color(0x73000000))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            )
            Column(
                Modifier
                    .align(Alignment.Center)
                    .width(minOf(if (compact) 308.dp else 348.dp, maxWidth * 0.86f))
                    .heightIn(max = maxHeight * 0.92f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0B0B22))
                    .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(18.dp))
                    .pointerInput(Unit) { detectTapGestures { } } // toque no card não fecha; sem virar alvo de foco
                    .padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 16.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontSize = if (compact) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(question, color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeFocused by closeInteraction.collectIsFocusedAsState()
                    Box(
                        Modifier.size(32.dp).clip(CircleShape)
                            .then(
                                if (closeFocused) Modifier.background(CardFocusGradient).border(2.dp, Color.White, CircleShape)
                                else Modifier.background(Color(0x1AFFFFFF))
                            )
                            .clickable(interactionSource = closeInteraction, indication = null, onClick = onDismiss)
                            .semantics { contentDescription = "Fechar" },
                        contentAlignment = Alignment.Center,
                    ) { Text("✕", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
                Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
                content()
            }
        }
    }
}

/** Linha de opção do card: selecionada = rosa cheio com ✓; focada = gradiente + borda branca. */
@Composable
private fun ChoiceRow(label: String, selected: Boolean = false, muted: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(
                when {
                    focused -> Modifier.background(CardFocusGradient).border(2.dp, Color.White, RoundedCornerShape(10.dp))
                    selected -> Modifier.background(HugoColors.Pink)
                    muted -> Modifier.background(HugoColors.CardAlt)
                    else -> Modifier.background(Color(0xFF1E293B))
                }
            )
            // só clickable (já é focável): focusable() antes criava 2 alvos de foco
            // e o OK do controle caía no de fora, sem clique — card travado na TV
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
 * Escolha Dublado / Legendado: card pequeno e centrado, só título + as duas opções.
 * Controle: ▲▼ e OK; Voltar ou toque fora fecha.
 */
@Composable
fun AudioVersionDialog(title: String, onDubbed: () -> Unit, onSubtitled: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    CenteredChoiceCard(title = title, question = "Como quer assistir?", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoiceRow("Dublado", modifier = Modifier.focusRequester(first), onClick = onDubbed)
            ChoiceRow("Legendado", onClick = onSubtitled)
        }
    }
    // foco inicial na 1ª opção; tenta de novo se o diálogo ainda estiver abrindo
    // (sem foco dentro do card, o OK do controle não sai do lugar na TV)
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(80)
        if (!runCatching { first.requestFocus() }.isSuccess) {
            kotlinx.coroutines.delay(220)
            runCatching { first.requestFocus() }
        }
    }
}

/**
 * Escolha entre várias versões (Dublado / Legendado / opção 2…; qualidade do canal).
 * Mesmo card pequeno e centrado, com rolagem interna se forem muitas opções.
 * [selected] ganha ✓ e o foco inicial.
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
    CenteredChoiceCard(title = title, question = question, onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEachIndexed { i, label ->
                ChoiceRow(
                    label,
                    selected = i == selected,
                    modifier = if (i == focusIdx) Modifier.focusRequester(first) else Modifier,
                ) { onPick(i) }
            }
            if (extraLabel != null) ChoiceRow(extraLabel, muted = true, onClick = onExtra)
        }
    }
    // foco inicial na 1ª opção; tenta de novo se o diálogo ainda estiver abrindo
    // (sem foco dentro do card, o OK do controle não sai do lugar na TV)
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(80)
        if (!runCatching { first.requestFocus() }.isSuccess) {
            kotlinx.coroutines.delay(220)
            runCatching { first.requestFocus() }
        }
    }
}
