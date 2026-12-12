package com.hugo.player.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.ui.Text
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Visual novo (cópia "Hugo Novo"): azul-marinho, vidro, brilho no foco, azul → roxo → rosa. */
object Novo {
    val Bg = Color(0xFF060A1C)
    val BgDeep = Color(0xFF0A1030)
    val BgPurple = Color(0xFF140B2E)
    val Blue = Color(0xFF3B82F6)
    val Sky = Color(0xFF38BDF8)
    val Violet = Color(0xFF8B5CF6)
    val Pink = Color(0xFFEC4899)
    val Live = Color(0xFFEF4444)
    val Green = Color(0xFF22C55E)
    val Gold = Color(0xFFFACC15)
    val Glass = Color(0x14FFFFFF)
    val GlassHi = Color(0x24FFFFFF)
    val GlassBorder = Color(0x26FFFFFF)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFFA5B0C8)
    val Dim = Color(0xFF6B7690)
    val Accent: Brush = Brush.horizontalGradient(listOf(Violet, Pink))
    val BlueViolet: Brush = Brush.horizontalGradient(listOf(Blue, Violet))
    val Light = FontWeight.Light
    val Regular = FontWeight.Normal
    val Title = FontWeight.SemiBold
}

/** Fundo escuro com ondas de luz suaves (azul/roxo); purple = fundo roxo das telas de detalhe. */
@Composable
fun NovoBackground(modifier: Modifier = Modifier, purple: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier.background(
            Brush.verticalGradient(if (purple) listOf(Novo.BgPurple, Color(0xFF0B0820)) else listOf(Novo.BgDeep, Novo.Bg))
        )
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width; val h = size.height
            drawCircle(Brush.radialGradient(listOf((if (purple) Novo.Pink else Novo.Blue).copy(alpha = 0.20f), Color.Transparent), center = Offset(w * 0.85f, h * 0.15f), radius = w * 0.45f), radius = w * 0.45f, center = Offset(w * 0.85f, h * 0.15f))
            drawCircle(Brush.radialGradient(listOf(Novo.Violet.copy(alpha = 0.18f), Color.Transparent), center = Offset(w * 0.1f, h * 0.95f), radius = w * 0.5f), radius = w * 0.5f, center = Offset(w * 0.1f, h * 0.95f))
            // ondas de luz finas
            for (k in 0 until 5) {
                val p = Path()
                val baseY = h * (0.58f + k * 0.045f)
                val amp = h * (0.06f + k * 0.01f)
                p.moveTo(0f, baseY)
                var x = 0f
                while (x <= w) {
                    val y = baseY + amp * kotlin.math.sin((x / w) * 6.28f * 1.1f + k * 0.6f).toFloat()
                    p.lineTo(x, y); x += w / 60f
                }
                drawPath(p, Brush.horizontalGradient(listOf(Color.Transparent, (if (k % 2 == 0) Novo.Sky else Novo.Violet).copy(alpha = 0.16f), Color.Transparent)), style = Stroke(width = 1.4f + k * 0.4f))
            }
        }
        content()
    }
}

/** Painel de vidro (não clicável). */
fun Modifier.glass(shape: RoundedCornerShape = RoundedCornerShape(18.dp), fill: Color = Novo.Glass, border: Color = Novo.GlassBorder): Modifier =
    this.clip(shape).background(Brush.verticalGradient(listOf(fill.copy(alpha = fill.alpha * 1.4f), fill)), shape).border(1.dp, border, shape)

/**
 * Card de vidro clicável e focável por D-pad (TV) ou toque: no foco ganha borda gradiente brilhante e um halo colorido.
 */
@Composable
fun GlassCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    glow: Color = Novo.Blue,
    glowBrush: Brush? = null,
    selected: Boolean = false,
    fill: Color = Novo.Glass,
    focusScale: Float = 1.03f,
    onFocused: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "glassScale")
    val lit = focused || selected
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (focused) Modifier.shadow(18.dp, shape, ambientColor = glow, spotColor = glow) else Modifier)
            .clip(shape)
            .background(
                if (lit) Brush.verticalGradient(listOf(glow.copy(alpha = if (focused) 0.30f else 0.18f), Novo.GlassHi.copy(alpha = 0.10f)))
                else Brush.verticalGradient(listOf(fill.copy(alpha = fill.alpha * 1.4f), fill)),
                shape,
            )
            .border(
                if (focused) BorderStroke(2.dp, glowBrush ?: Brush.linearGradient(listOf(glow, glow.copy(alpha = 0.6f), Color.White.copy(alpha = 0.8f))))
                else BorderStroke(1.dp, if (selected) glow.copy(alpha = 0.7f) else Novo.GlassBorder),
                shape,
            )
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
    ) { content(focused) }
}

/** Botão principal em gradiente roxo → rosa (o foco ganha borda branca e halo). */
@Composable
fun NovoPrimaryButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 48.dp, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "primaryScale")
    Row(
        modifier.height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (focused) Modifier.shadow(16.dp, shape, ambientColor = Novo.Pink, spotColor = Novo.Violet) else Modifier)
            .clip(shape)
            .background(if (enabled) Novo.Accent else Brush.horizontalGradient(listOf(Novo.Dim, Novo.Dim)), shape)
            .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = Novo.Title, maxLines = 1)
    }
}

/** Botão secundário de vidro com ícone fino. */
@Composable
fun NovoButton(label: String?, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 44.dp, active: Boolean = false, glow: Color = Novo.Violet, enabled: Boolean = true) {
    GlassCard(onClick = onClick, modifier = modifier.height(height), shape = RoundedCornerShape(12.dp), glow = glow, selected = active, focusScale = 1.05f, enabled = enabled) { focused ->
        Row(Modifier.fillMaxHeight().padding(horizontal = if (label == null) 11.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, label, tint = if (focused || active) Color.White else Novo.Muted, modifier = Modifier.size(19.dp))
            if (icon != null && label != null) Spacer(Modifier.width(8.dp))
            if (label != null) Text(label, color = if (enabled) Color.White else Novo.Dim, fontSize = 13.sp, fontWeight = Novo.Regular, maxLines = 1)
        }
    }
}

/** Chip fino (ano, nota, duração, gênero). */
@Composable
fun NovoChip(text: String, modifier: Modifier = Modifier, color: Color = Novo.Muted, icon: ImageVector? = null, iconTint: Color = color) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Novo.Glass).border(1.dp, Novo.GlassBorder, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, color = color, fontSize = 12.sp, fontWeight = Novo.Regular, maxLines = 1)
    }
}

/** Selo pequeno (DUB / LEG / 4K / AO VIVO). */
@Composable
fun NovoTag(text: String, color: Color = Novo.Violet, filled: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        text, color = if (filled) Color.White else color, fontSize = 10.sp, fontWeight = Novo.Title, maxLines = 1, letterSpacing = 0.6.sp,
        modifier = modifier.clip(RoundedCornerShape(6.dp))
            .then(if (filled) Modifier.background(color) else Modifier.border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(6.dp)))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Barra de progresso fina roxo → rosa. */
@Composable
fun NovoProgress(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp, brush: Brush = Novo.Accent) {
    Box(modifier.height(height).clip(RoundedCornerShape(50)).background(Color(0x26FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(brush))
    }
}

/** Relógio (HH:mm) e, opcionalmente, a data. */
@Composable
fun NovoClock(showDate: Boolean = false, size: Int = 20) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    Column(horizontalAlignment = Alignment.End) {
        Text(SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(now)), color = Color.White, fontSize = size.sp, fontWeight = Novo.Light)
        if (showDate) Text(SimpleDateFormat("EEE, d 'de' MMM", Locale("pt", "BR")).format(Date(now)).replaceFirstChar { it.uppercase() }, color = Novo.Muted, fontSize = 11.sp, fontWeight = Novo.Light)
    }
}

/** Logo fino "Hugo" + subtítulo opcional (sem negrito pesado). */
@Composable
fun NovoLogo(markSize: Dp = 40.dp, textSize: Int = 26, subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.hugo.player.R.drawable.hugo_logo_mark),
            contentDescription = null,
            modifier = Modifier.size(markSize).clip(RoundedCornerShape(markSize * 0.24f)),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            androidx.compose.material3.Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White, fontWeight = Novo.Title)); append("Hugo "); pop()
                    pushStyle(androidx.compose.ui.text.SpanStyle(brush = Novo.Accent, fontWeight = Novo.Light)); append("Player"); pop()
                },
                fontSize = textSize.sp,
            )
            if (subtitle != null) Text(subtitle, color = Novo.Muted, fontSize = (textSize * 0.45f).sp, fontWeight = Novo.Light, letterSpacing = 0.5.sp)
        }
    }
}

/** Dica de tecla do rodapé: [OK] selecionar. */
@Composable
fun NovoKeyHint(key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = Color.White, fontSize = 10.sp, fontWeight = Novo.Title, modifier = Modifier.border(1.dp, Novo.GlassBorder, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Novo.Muted, fontSize = 11.sp, fontWeight = Novo.Light)
    }
}

/** "Buscar" da Home: a próxima tela (canais/filmes/séries) abre com a busca ativa. */
object NovoSearch {
    @Volatile var pending = false
    fun consume(): Boolean = pending.also { pending = false }
}

/** Pop-up do visual novo: painel de vidro compacto, lateral (direita) em tela larga e centralizado no celular em pé. */
@Composable
fun NovoSidePanel(onDismiss: () -> Unit, width: Dp = 380.dp, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)) {
            val wide = maxWidth >= 600.dp
            val mw = maxWidth; val mh = maxHeight
            Box(Modifier.fillMaxSize().padding(if (wide) 16.dp else 12.dp), contentAlignment = if (wide) Alignment.CenterEnd else Alignment.Center) {
                Column(
                    Modifier.width(if (wide) width else mw - 24.dp).heightIn(max = mh - 32.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xF2111A42), Color(0xF20A1030))))
                        .border(1.dp, Novo.GlassBorder, RoundedCornerShape(22.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .padding(16.dp),
                    content = content,
                )
            }
        }
    }
}

/** Item compacto de pop-up: selecionado com check, foco com brilho. */
@Composable
fun NovoOption(label: String, selected: Boolean, modifier: Modifier = Modifier, muted: Boolean = false, onClick: () -> Unit) {
    GlassCard(onClick = onClick, modifier = modifier.fillMaxWidth().height(40.dp), shape = RoundedCornerShape(12.dp), glow = Novo.Violet, glowBrush = Novo.Accent, selected = selected, focusScale = 1.02f) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = if (muted && !focused) Novo.Muted else Color.White, fontSize = 13.sp, fontWeight = if (selected) Novo.Title else Novo.Regular, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (selected) Icon(androidx.compose.material.icons.Icons.Rounded.Check, null, tint = Novo.Pink, modifier = Modifier.size(18.dp))
        }
    }
}
