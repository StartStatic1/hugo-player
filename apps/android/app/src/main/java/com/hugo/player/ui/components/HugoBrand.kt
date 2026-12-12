package com.hugo.player.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Gradiente violeta → rosa (mantido; o de foco/marca vive em HugoUi). */
val HugoGradient = Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFFEC4899)))

/**
 * Marca "H" dos mockups: H itálico em gradiente violeta→rosa→ciano com o
 * triângulo de play sobre a perna direita, dentro de quadrado de vidro
 * arredondado com borda em gradiente. Substitui o ícone de TV retrô.
 */
@Composable
fun HugoMark(size: Dp = 64.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.26f)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF241B52), Color(0xFF120E30), Color(0xFF0A1428))
                )
            )
            .border(1.5.dp, HugoBrandGradient, shape),
        contentAlignment = Alignment.Center,
    ) {
        // brilho diagonal de vidro
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.maxDimension * 0.85f
            val c = Offset(this.size.width * 1.05f, -this.size.height * 0.1f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(HugoColors.Accent.copy(alpha = 0.45f), Color.Transparent),
                    center = c, radius = r,
                ),
                radius = r, center = c,
            )
            val r2 = this.size.maxDimension * 0.7f
            val c2 = Offset(this.size.width * 1.1f, this.size.height * 1.1f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(HugoColors.Cyan.copy(alpha = 0.30f), Color.Transparent),
                    center = c2, radius = r2,
                ),
                radius = r2, center = c2,
            )
        }
        Text(
            "H",
            style = TextStyle(
                brush = Brush.linearGradient(
                    listOf(Color.White, Color(0xFFE9D5FF), Color(0xFFF9A8D4))
                ),
                fontSize = (size.value * 0.66f).sp,
                fontWeight = FontWeight.ExtraBold,
                fontStyle = FontStyle.Italic,
            ),
            modifier = Modifier.graphicsLayer { translationX = -size.value * 0.06f },
        )
        // triângulo de play sobre a perna direita do H
        Canvas(
            Modifier
                .size(size * 0.34f)
                .align(Alignment.Center)
                .graphicsLayer {
                    translationX = size.value * 0.34f
                    translationY = size.value * 0.10f
                }
        ) {
            val w = this.size.width
            val h = this.size.height
            val path = Path().apply {
                moveTo(w * 0.18f, h * 0.08f)
                lineTo(w * 0.95f, h * 0.50f)
                lineTo(w * 0.18f, h * 0.92f)
                close()
            }
            drawPath(
                path,
                Brush.linearGradient(
                    listOf(HugoColors.Pink, HugoColors.Cyan),
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height),
                ),
            )
        }
    }
}

/**
 * Wordmark empilhado dos mockups: "HUGO" branco sobre "PLAYER" em gradiente
 * espaçado, sublinhado curto em gradiente e tagline opcional.
 */
@Composable
fun HugoWordmark(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 44.sp,
    tagline: String? = null,
    showUnderline: Boolean = true,
) {
    Column(modifier) {
        Text(
            "HUGO",
            color = Color.White,
            fontSize = fontSize,
            lineHeight = fontSize,
            fontWeight = FontWeight.Bold,
            letterSpacing = (fontSize.value * 0.02f).sp,
            maxLines = 1,
        )
        Text(
            "PLAYER",
            style = TextStyle(
                brush = Brush.horizontalGradient(
                    listOf(HugoColors.Accent, HugoColors.Pink, HugoColors.Cyan)
                ),
                fontSize = fontSize,
                lineHeight = fontSize,
                fontWeight = FontWeight.Bold,
                letterSpacing = (fontSize.value * 0.16f).sp,
            ),
            maxLines = 1,
        )
        if (showUnderline) {
            Spacer(Modifier.height((fontSize.value * 0.14f).dp))
            Box(
                Modifier
                    .width((fontSize.value * 1.15f).dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(HugoBrandGradient)
            )
        }
        if (!tagline.isNullOrBlank()) {
            Spacer(Modifier.height((fontSize.value * 0.16f).dp))
            com.hugo.player.ui.Text(
                tagline,
                color = Color(0xFFC7CFE4),
                fontSize = (fontSize.value * 0.36f).coerceAtLeast(12f).sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** Logo do topo das telas: marca H + HUGO/PLAYER empilhados (assinatura antiga mantida). */
@Composable
fun HugoLogo(modifier: Modifier = Modifier, markSize: Dp = 36.dp, textSize: TextUnit = 22.sp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        HugoMark(size = markSize)
        Spacer(Modifier.width(10.dp))
        HugoWordmark(fontSize = (textSize.value * 0.68f).sp, showUnderline = false)
    }
}

/**
 * Botão compacto de vidro com ícone (e texto opcional), focável por D-pad.
 * Foco acende o gradiente violeta→rosa; [background] = Accent pede o botão
 * primário (gradiente cheio), como nos chamadores antigos.
 */
@Composable
fun HugoIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    tint: Color = Color.White,
    background: Color = HugoColors.CardAlt,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(13.dp)
    val primary = background == HugoColors.Accent
    Row(
        modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .then(
                when {
                    focused || primary -> Modifier.background(HugoFocusGradient)
                    background == HugoColors.CardAlt -> Modifier.background(HugoColors.Glass)
                    else -> Modifier.background(background)
                }
            )
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) Color.White else Color.White.copy(alpha = 0.16f),
                shape,
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = if (label != null) 14.dp else 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon, contentDescription = contentDescription,
            tint = if (!enabled) HugoColors.TextDim else if (focused || primary) Color.White else tint,
            modifier = Modifier.size(19.dp),
        )
        if (label != null) {
            Spacer(Modifier.width(7.dp))
            com.hugo.player.ui.Text(
                label,
                color = if (enabled) Color.White else HugoColors.TextDim,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
    }
}

/** Bloco com brilho animado para skeleton de carregamento. */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(16.dp)) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX",
    )
    Box(
        modifier.clip(shape)
            .background(HugoColors.Glass)
            .border(1.dp, HugoColors.GlassBorder, shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent),
                    start = Offset(x * 1200f - 400f, 0f),
                    end = Offset(x * 1200f, 200f),
                )
            )
    )
}

/** Avatar com a inicial do nome, em gradiente (círculo ou quadrado arredondado). */
@Composable
fun InitialAvatar(
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
    brush: Brush = HugoGradient,
    icon: ImageVector? = null,
    shape: Shape = CircleShape,
) {
    Box(
        modifier.size(size).clip(shape).background(brush)
            .border(1.dp, Color.White.copy(alpha = 0.25f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.45f))
        else Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.42f).sp
        )
    }
}
