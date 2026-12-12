package com.hugo.player.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.ui.components.FocusSurface
import com.hugo.player.ui.components.HugoColors
import com.hugo.player.ui.components.HugoCompactDialog

/**
 * Teclado numérico na tela (setas + OK) — sem teclado do sistema. Os números do controle também funcionam.
 * [onSubmit] devolve null se aceitou, ou a mensagem de erro.
 */
@Composable
fun PinDialog(title: String, subtitle: String? = null, onSubmit: (String) -> String?, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    fun submit() { error = onSubmit(pin); if (error != null) pin = "" }
    fun type(d: Char) { if (pin.length < 6) { pin += d; error = null } }
    HugoCompactDialog(onDismissRequest = onDismiss, maxWidth = 272.dp) {
        Column(
            Modifier.fillMaxWidth()
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val c = ev.key.nativeKeyCode
                    when {
                        c in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> { type('0' + (c - AndroidKeyEvent.KEYCODE_0)); true }
                        c == AndroidKeyEvent.KEYCODE_DEL -> { pin = pin.dropLast(1); true }
                        else -> false
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            subtitle?.let { Text(it, color = HugoColors.TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 3.dp)) }
            Spacer(Modifier.height(8.dp))
            Text(if (pin.isEmpty()) "– – – –" else "●".repeat(pin.length), color = Color.White, fontSize = 20.sp, letterSpacing = 4.sp)
            error?.let { Text(it, color = Color(0xFFFCA5A5), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp)) }
            Spacer(Modifier.height(8.dp))
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
            rows.forEachIndexed { r, row ->
                if (r > 0) Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { i, k ->
                        FocusSurface(
                            onClick = {
                                when (k) {
                                    "⌫" -> pin = pin.dropLast(1)
                                    "OK" -> submit()
                                    else -> type(k[0])
                                }
                            },
                            modifier = Modifier.size(width = 68.dp, height = 42.dp).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier),
                            color = if (k == "OK") HugoColors.Accent.copy(alpha = 0.6f) else HugoColors.CardAlt,
                            focusedColor = HugoColors.Accent,
                            focusBorderWidth = 2.dp,
                            shape = RoundedCornerShape(9.dp),
                        ) { _ ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(k, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
    }
    // foco inicial no "1" (pronto para digitar no controle); tenta de novo se o
    // diálogo ainda estiver abrindo e o primeiro pedido cair no vazio
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(80)
        if (!runCatching { first.requestFocus() }.isSuccess) {
            kotlinx.coroutines.delay(220)
            runCatching { first.requestFocus() }
        }
    }
}
