package com.hugo.player.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hugo.player.R
import com.hugo.player.ui.components.HugoColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Abertura animada do Hugo (preview aprovado pelo Botan em 2026-12-13):
 * o H surge crescendo, o circulo/orbital se desenha ao redor, a coroa desce
 * e coroa o H com brilhos, HUGO PLAYER entra embaixo com a linha de
 * carregamento. Nativo em Compose (sem video): ~2,55s, o app carrega por
 * baixo e toque/OK pula direto. Sem som (TV nao assusta ninguem).
 */
const val SPLASH_DURATION_MS = 2550

/** Teclas que pulam a abertura (OK/Enter/Voltar); setas só são consumidas, sem mover o foco de baixo. */
internal fun splashSkipKey(nativeKeyCode: Int): Boolean = nativeKeyCode in setOf(
    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
    android.view.KeyEvent.KEYCODE_ENTER,
    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
    android.view.KeyEvent.KEYCODE_BACK,
)

/** Progresso 0..1 de uma fase da abertura, ja limitado. */
internal fun splashPhase(tSec: Float, startSec: Float, endSec: Float): Float =
    ((tSec - startSec) / (endSec - startSec)).coerceIn(0f, 1f)

internal fun splashEaseOutCubic(p: Float): Float = 1f - (1f - p).pow(3)

internal fun splashEaseOutBack(p: Float, s: Float = 1.35f): Float {
    val q = p - 1f
    return 1f + (s + 1f) * q.pow(3) + s * q.pow(2)
}

/** Queda com quiquezinho ao pousar (a coroa coroando o H). */
internal fun splashEaseOutBounce(p: Float): Float {
    val n1 = 7.5625f
    val d1 = 2.75f
    return when {
        p < 1f / d1 -> n1 * p * p
        p < 2f / d1 -> { val q = p - 1.5f / d1; n1 * q * q + 0.75f }
        p < 2.5f / d1 -> { val q = p - 2.25f / d1; n1 * q * q + 0.9375f }
        else -> { val q = p - 2.625f / d1; n1 * q * q + 0.984375f }
    }
}

@Composable
fun HugoSplash(onDone: () -> Unit) {
    val progress = remember { Animatable(0f) }
    var finished by remember { mutableStateOf(false) }
    fun finish() {
        if (!finished) {
            finished = true
            onDone()
        }
    }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(SPLASH_DURATION_MS, easing = LinearEasing))
        finish()
    }
    // sem foco próprio: o foco inicial fica na tela de baixo (ver MainActivity)

    val t = progress.value * (SPLASH_DURATION_MS / 1000f)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF07071A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { finish() }
    ) {
        val u = (maxHeight / 540.dp).coerceIn(0.55f, 1.25f) // escala TV -> celular deitado
        val symbolH = maxHeight * 0.54f
        val symbolW = symbolH * 1.174f // proporcao do recorte H+coroa

        SplashBackdrop(t)

        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(symbolW, symbolH), contentAlignment = Alignment.Center) {
                // circulo/orbital se desenhando atras do H
                val orbitP = splashEaseOutCubic(splashPhase(t, 0.05f, 0.95f))
                Canvas(Modifier.size(symbolW * 1.42f, symbolH * 1.18f)) {
                    val w = size.width
                    val h = size.height
                    rotate(-11f) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                listOf(HugoColors.Cyan, HugoColors.Accent, HugoColors.Pink, HugoColors.Cyan)
                            ),
                            startAngle = 145f,
                            sweepAngle = 360f * orbitP,
                            useCenter = false,
                            topLeft = Offset(w * 0.04f, h * 0.16f),
                            size = Size(w * 0.92f, h * 0.68f),
                            style = Stroke(width = 3.2f * u + 1f, cap = StrokeCap.Round),
                        )
                        if (orbitP in 0.02f..0.99f) {
                            // cabeca de cometa na ponta do arco
                            val ang = (145f + 360f * orbitP) * PI.toFloat() / 180f
                            val cx = w * 0.5f + cos(ang) * w * 0.46f
                            val cy = h * 0.5f + sin(ang) * h * 0.34f
                            drawCircle(Color.White.copy(alpha = 0.9f), radius = 4.5f * u + 1.5f, center = Offset(cx, cy))
                            drawCircle(HugoColors.Pink.copy(alpha = 0.35f), radius = 11f * u + 3f, center = Offset(cx, cy))
                        }
                    }
                }

                // H surge crescendo com leve giro e depois flutua
                val hP = splashPhase(t, 0.10f, 0.90f)
                val floatY = if (t > 0.9f) sin((t - 0.9f) * 2.4f) * 4f * u else 0f
                val sweepP = splashPhase(t, 1.55f, 2.15f)
                Image(
                    painter = painterResource(R.drawable.hugo_splash_h),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = splashEaseOutCubic(hP)
                            val s = 0.72f + 0.28f * splashEaseOutBack(hP)
                            scaleX = s; scaleY = s
                            rotationZ = -3.5f * (1f - splashEaseOutCubic(hP))
                            translationY = floatY
                        }
                        .drawWithContent {
                            drawContent()
                            if (sweepP in 0.01f..0.99f) {
                                // varredura de luz so sobre os pixels do H
                                drawRect(
                                    Brush.linearGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
                                        start = Offset(size.width * (2.2f * sweepP - 0.7f), 0f),
                                        end = Offset(size.width * (2.2f * sweepP - 0.1f), size.height),
                                    ),
                                    blendMode = BlendMode.SrcAtop,
                                )
                            }
                        },
                )

                // coroa desce e coroa o H (mesmo recorte: encaixe exato)
                val crownP = splashPhase(t, 0.85f, 1.50f)
                if (crownP > 0f) {
                    Image(
                        painter = painterResource(R.drawable.hugo_splash_crown),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = splashPhase(t, 0.85f, 1.05f)
                                val s = 0.72f + 0.28f * splashEaseOutBack(hP)
                                scaleX = s; scaleY = s
                                translationY = floatY - (1f - splashEaseOutBounce(crownP)) * symbolH.toPx() * 0.52f
                            },
                    )
                }

                // explosao de brilhos quando a coroa pousa
                val sparkP = splashPhase(t, 1.42f, 2.0f)
                if (sparkP in 0.01f..0.99f) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width * 0.27f
                        val cy = size.height * 0.16f
                        val reach = size.height * 0.30f * splashEaseOutCubic(sparkP)
                        val fade = 1f - sparkP
                        repeat(16) { i ->
                            val ang = i * (2f * PI.toFloat() / 16f) + 0.35f
                            val r0 = reach * 0.35f
                            val r1 = reach * (0.7f + (i % 3) * 0.22f)
                            drawLine(
                                color = listOf(Color.White, HugoColors.Pink, HugoColors.Cyan)[i % 3]
                                    .copy(alpha = fade),
                                start = Offset(cx + cos(ang) * r0, cy + sin(ang) * r0 * 0.8f),
                                end = Offset(cx + cos(ang) * r1, cy + sin(ang) * r1 * 0.8f),
                                strokeWidth = 2.4f * u + 0.8f,
                                cap = StrokeCap.Round,
                            )
                        }
                        drawCircle(Color.White.copy(alpha = 0.55f * fade), radius = reach * 0.16f, center = Offset(cx, cy))
                    }
                }
            }

            Spacer(Modifier.height(10.dp * u))

            // HUGO letra a letra subindo
            Row(horizontalArrangement = Arrangement.Center) {
                "HUGO".forEachIndexed { i, ch ->
                    val p = splashEaseOutCubic(splashPhase(t, 1.30f + i * 0.09f, 1.75f + i * 0.09f))
                    Text(
                        ch.toString(),
                        color = Color.White.copy(alpha = p),
                        fontSize = (40f * u).sp,
                        lineHeight = (40f * u).sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.offset(y = (14f * u * (1f - p)).dp),
                    )
                    if (i < 3) Spacer(Modifier.width((7f * u).dp))
                }
            }
            Spacer(Modifier.height(2.dp * u))
            // PLAYER espacado em gradiente ciano -> violeta -> rosa
            val playerColors = listOf(
                HugoColors.Cyan, Color(0xFF38BDF8), HugoColors.Accent,
                Color(0xFFC026D3), HugoColors.Pink, Color(0xFFF472B6),
            )
            Row(horizontalArrangement = Arrangement.Center) {
                "PLAYER".forEachIndexed { i, ch ->
                    val p = splashEaseOutCubic(splashPhase(t, 1.55f + i * 0.07f, 2.0f + i * 0.07f))
                    Text(
                        ch.toString(),
                        color = playerColors[i].copy(alpha = p),
                        fontSize = (19f * u).sp,
                        lineHeight = (19f * u).sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.offset(y = (10f * u * (1f - p)).dp),
                    )
                    if (i < 5) Spacer(Modifier.width((13f * u).dp))
                }
            }

            Spacer(Modifier.height(16.dp * u))
            // linha de carregamento em gradiente
            val loadP = splashEaseOutCubic(splashPhase(t, 1.45f, 2.50f))
            Box(
                Modifier
                    .width((210f * u).dp)
                    .height((3.5f * u).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(loadP)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(HugoColors.Cyan, HugoColors.Accent, HugoColors.Pink)
                            )
                        )
                )
            }
        }
    }
}

/** Fundo escuro da identidade: brilhos violeta/rosa/ciano + particulas. */
@Composable
private fun SplashBackdrop(t: Float) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFF2A1060), Color(0xFF0B0620), Color(0xFF07071A)),
                center = Offset(size.width * 0.5f, size.height * 0.42f),
                radius = size.width * 0.62f,
            )
        )
        drawCircle(
            Brush.radialGradient(listOf(HugoColors.Pink.copy(alpha = 0.20f), Color.Transparent)),
            radius = size.width * 0.34f,
            center = Offset(size.width * 0.86f, size.height * 0.10f),
        )
        drawCircle(
            Brush.radialGradient(listOf(HugoColors.Cyan.copy(alpha = 0.16f), Color.Transparent)),
            radius = size.width * 0.30f,
            center = Offset(size.width * 0.08f, size.height * 0.92f),
        )
        // particulas deterministicas cintilando
        repeat(90) { i ->
            val fx = ((i * 7919) % 1000) / 1000f
            val fy = ((i * 104729) % 1000) / 1000f
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2.2f + i * 1.7f))
            drawCircle(
                Color.White.copy(alpha = 0.55f * tw * splashPhase(t, 0f, 0.6f)),
                radius = 1f + (i % 3) * 0.7f,
                center = Offset(fx * size.width, fy * size.height),
            )
        }
    }
}
