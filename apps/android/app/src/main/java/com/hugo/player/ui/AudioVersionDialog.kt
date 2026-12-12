package com.hugo.player.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoCompactDialog

/** Escolha Dublado / Legendado (controle: ◀ ▶ e OK; Voltar fecha). */
@Composable
fun AudioVersionDialog(title: String, onDubbed: () -> Unit, onSubtitled: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    HugoCompactDialog(onDismissRequest = onDismiss, maxWidth = 360.dp) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
        Text("Como quer assistir?", color = HugoColors.TextMuted, fontSize = 13.sp,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VersionButton("Dublado", Modifier.weight(1f).focusRequester(first), onDubbed)
            VersionButton("Legendado", Modifier.weight(1f), onSubtitled)
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
}

@Composable
private fun VersionButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.height(42.dp), focusedColor = HugoColors.Accent, focusBorderWidth = 2.dp, shape = RoundedCornerShape(10.dp)) { _ ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Escolha entre várias versões (qualidade do canal; Dublado / Legendado / 4K do filme).
 * Lista vertical para o controle (▲▼ e OK; Voltar fecha). [selected] ganha o foco inicial.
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
    // a lista rola dentro do cartão; título e pergunta ficam sempre visíveis
    val listMax = (LocalConfiguration.current.screenHeightDp * 0.58f).dp
    HugoCompactDialog(onDismissRequest = onDismiss, maxWidth = 380.dp) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
        Text(question, color = HugoColors.TextMuted, fontSize = 13.sp,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 10.dp))
        Column(
            Modifier.fillMaxWidth().heightIn(max = listMax).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEachIndexed { i, label ->
                PickerRow(
                    if (i == selected) "$label  ✓" else label,
                    if (i == focusIdx) Modifier.focusRequester(first) else Modifier,
                ) { onPick(i) }
            }
            if (extraLabel != null) PickerRow(extraLabel, Modifier, muted = true, onClick = onExtra)
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
}

@Composable
private fun PickerRow(label: String, modifier: Modifier, muted: Boolean = false, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(42.dp), focusedColor = HugoColors.Accent,
        color = if (muted) HugoColors.CardAlt else HugoColors.Card, focusBorderWidth = 2.dp, shape = RoundedCornerShape(10.dp),
    ) { _ ->
        Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
