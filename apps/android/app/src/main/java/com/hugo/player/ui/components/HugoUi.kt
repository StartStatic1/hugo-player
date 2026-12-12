@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.hugo.player.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.hugo.player.ui.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest

/**
 * Sistema visual do Hugo Player (mockups aprovados, cor ORIGINAL violeta/rosa/ciano):
 * fundo navy quase preto com brilho diagonal, painéis de vidro escuro translúcido
 * com borda fina clara, cantos 16–20dp, tipografia grande e fina (Medium/SemiBold)
 * e foco do D-pad em gradiente violeta→rosa com borda clara e leve escala.
 */
object HugoColors {
    val Background = Color(0xFF07071A)
    val Panel = Color(0xFF12122C)
    val Card = Color(0xFF151533)
    val CardAlt = Color(0xFF20204A)
    /** vidro escuro translúcido dos painéis/tiles (sobre o backdrop) */
    val Glass = Color(0xB31A1A38)
    val GlassLight = Color(0xCC23234D)
    val GlassBorder = Color(0x2EFFFFFF)
    val Accent = Color(0xFF8B5CF6)
    val Violet = Color(0xFF7C3AED)
    val Pink = Color(0xFFEC4899)
    val Cyan = Color(0xFF06B6D4)
    val Gold = Color(0xFFF5C542)
    val TextMuted = Color(0xFFA5B0C8)
    val TextDim = Color(0xFF6E7A96)
}

/** Gradiente de foco/seleção: violeta → rosa (o "aceso" dos mockups). */
val HugoFocusGradient = Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFFDB2777)))

/** Gradiente da marca: violeta → rosa → ciano. */
val HugoBrandGradient = Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFFEC4899), Color(0xFF06B6D4)))

/** Fundo base (brush simples, mantido para quem já usa). */
val HugoBackdrop = Brush.linearGradient(
    listOf(Color(0xFF191238), Color(0xFF0A0A1E), Color(0xFF071826))
)

/**
 * Backdrop novo: diagonal navy quase preta + brilhos radiais sutis
 * (violeta no canto superior direito, rosa/ciano no inferior direito)
 * e um filete diagonal de luz, como nos mockups. Desenhado, não chapado.
 */
fun Modifier.hugoBackdrop(): Modifier = this.drawBehind {
    drawRect(
        Brush.linearGradient(
            colors = listOf(Color(0xFF14102E), Color(0xFF08081C), Color(0xFF050A18)),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )
    )
    // brilho violeta — canto superior direito
    val violetCenter = Offset(size.width * 1.02f, -size.height * 0.12f)
    val violetRadius = size.maxDimension * 0.62f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF7C3AED).copy(alpha = 0.34f), Color.Transparent),
            center = violetCenter, radius = violetRadius,
        ),
        radius = violetRadius, center = violetCenter,
    )
    // brilho rosa — canto inferior direito
    val pinkCenter = Offset(size.width * 1.05f, size.height * 1.08f)
    val pinkRadius = size.maxDimension * 0.55f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFEC4899).copy(alpha = 0.20f), Color.Transparent),
            center = pinkCenter, radius = pinkRadius,
        ),
        radius = pinkRadius, center = pinkCenter,
    )
    // brilho ciano — canto inferior esquerdo, bem sutil
    val cyanCenter = Offset(-size.width * 0.08f, size.height * 1.05f)
    val cyanRadius = size.maxDimension * 0.5f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF06B6D4).copy(alpha = 0.13f), Color.Transparent),
            center = cyanCenter, radius = cyanRadius,
        ),
        radius = cyanRadius, center = cyanCenter,
    )
    // filete diagonal de luz atravessando a tela (o corte dos mockups)
    val sheen = Path().apply {
        moveTo(size.width * 0.58f, 0f)
        lineTo(size.width * 0.78f, 0f)
        lineTo(size.width * 0.52f, size.height)
        lineTo(size.width * 0.40f, size.height)
        close()
    }
    drawPath(
        sheen,
        Brush.linearGradient(
            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.045f), Color.Transparent),
            start = Offset(size.width * 0.4f, 0f),
            end = Offset(size.width * 0.8f, size.height),
        ),
    )
}

/** Caixa com o backdrop novo já aplicado. */
@Composable
fun HugoBackdropBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.hugoBackdrop(), content = content)
}

/**
 * Superfície clicável e focável por D-pad: escala e borda ao receber foco.
 * Funciona igual no toque (celular) e no controle remoto (TV).
 * [gradient]/[focusedGradient]/[selectedGradient] substituem as cores chapadas
 * pelo gradiente violeta→rosa quando informados.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    color: Color = HugoColors.Glass,
    focusedColor: Color = HugoColors.GlassLight,
    selected: Boolean = false,
    selectedColor: Color = HugoColors.Accent,
    focusScale: Float = 1.03f,
    onFocused: (() -> Unit)? = null,
    /** borda do foco (pôsteres usam mais grossa, para enxergar de longe na TV) */
    focusBorderWidth: Dp = 2.dp,
    focusBorderColor: Color = Color.White,
    /** segurar (toque) — opcional */
    onLongClick: (() -> Unit)? = null,
    /** fundos em gradiente (opcionais; têm prioridade sobre as cores) */
    gradient: Brush? = null,
    focusedGradient: Brush? = null,
    selectedGradient: Brush? = null,
    /** borda fina quando sem foco */
    borderColor: Color = HugoColors.GlassBorder,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "focusScale")
    val brush = when {
        selected && focused -> selectedGradient ?: focusedGradient ?: gradient
        selected -> selectedGradient ?: gradient
        focused -> focusedGradient ?: gradient
        else -> gradient
    }
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(
                if (brush != null) Modifier.background(brush)
                else Modifier.background(
                    when {
                        selected -> selectedColor
                        focused -> focusedColor
                        else -> color
                    }
                )
            )
            .border(
                if (focused) focusBorderWidth else 1.dp,
                if (focused) focusBorderColor else borderColor,
                shape,
            )
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .then(
                if (onLongClick != null) Modifier.combinedClickable(interactionSource = interaction, indication = null, onLongClick = onLongClick, onClick = onClick)
                else Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
            )
    ) {
        content(focused)
    }
}

/**
 * Cartão de popup compacto (substitui o AlertDialog do Material, grande demais):
 * largura limitada, altura no máximo 94% da tela (cabe no celular em paisagem,
 * ~360dp de altura) e respiro curto. O conteúdo decide o que rola por dentro —
 * título e botões ficam fora da área rolável de quem usa.
 */
@Composable
fun HugoCompactDialog(
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 400.dp,
    dismissOnClickOutside: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // janela própria sem decor: o imePadding empurra o popup para ACIMA do teclado
    // do celular (antes o teclado cobria campos e botões); na TV o ime é zero.
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = dismissOnClickOutside),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .clip(RoundedCornerShape(16.dp))
                    .background(HugoColors.Panel)
                    .border(1.dp, HugoColors.GlassBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                content = content,
            )
        }
    }
}

/** Título de popup: 16sp, sem o título gigante do AlertDialog. */
@Composable
fun HugoDialogTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier,
    )
}

/** Painel de vidro escuro translúcido com borda fina clara (base das telas novas). */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(shape)
            .background(HugoColors.Glass)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.055f), Color.Transparent, Color.Black.copy(alpha = 0.10f))
                )
            )
            .border(1.dp, HugoColors.GlassBorder, shape)
            .padding(contentPadding),
        content = content,
    )
}

/** Selo pequeno (VIP, 4K, DUB/LEG…): preenchido em gradiente ou só contorno. */
@Composable
fun HugoChip(
    text: String,
    filled: Boolean = false,
    color: Color = HugoColors.Accent,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .then(if (filled) Modifier.background(HugoFocusGradient) else Modifier.background(color.copy(alpha = 0.10f)))
            .border(1.dp, if (filled) Color.White.copy(alpha = 0.35f) else color.copy(alpha = 0.75f), shape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (filled) Color.White else color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Botão-pílula focável: [primary] = gradiente violeta→rosa cheio;
 * senão vidro escuro com borda fina (foco acende o gradiente).
 */
@Composable
fun HugoPillButton(
    label: String,
    icon: ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    loading: Boolean = false,
    trailingChevron: Boolean = false,
    enabled: Boolean = true,
    /** altura mínima/fonte menores em telas baixas (paisagem de celular); padrão = visual atual */
    minHeight: Dp = 48.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 15.sp,
) {
    val shape = RoundedCornerShape(14.dp)
    FocusSurface(
        onClick = { if (enabled && !loading) onClick() },
        modifier = modifier.heightIn(min = minHeight),
        shape = shape,
        color = HugoColors.Glass,
        gradient = when {
            danger -> Brush.horizontalGradient(listOf(Color(0xFFB91C1C), Color(0xFFDC2626)))
            primary -> HugoFocusGradient
            else -> null
        },
        focusedGradient = if (danger) null else HugoFocusGradient,
        focusedColor = Color(0xFFDC2626),
        focusBorderWidth = 2.dp,
        focusScale = 1.03f,
        borderColor = if (primary || danger) Color.White.copy(alpha = 0.28f) else Color(0x40FFFFFF),
    ) { focused ->
        Row(
            Modifier.align(Alignment.Center).padding(
                horizontal = 18.dp,
                vertical = ((minHeight.value - 20f) / 2f).coerceIn(4f, 10f).dp,
            ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                loading -> CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                icon != null -> Icon(icon, null, tint = Color.White, modifier = Modifier.size(if (fontSize.value < 14f) 17.dp else 20.dp))
            }
            if (loading || icon != null) Spacer(Modifier.width(9.dp))
            Text(
                label,
                color = if (enabled) Color.White else HugoColors.TextDim,
                fontSize = fontSize,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingChevron) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.ChevronRight, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Rodapé: texto discreto à esquerda e dicas de tecla em TEXTO PURO à direita
 * (sem caixa/fundo fingindo botão — no toque elas não fazem nada).
 * Se [onBack] for passado, o VOLTAR vira botão de verdade: clicável no toque,
 * focável no D-pad com foco visível, e executa a volta.
 */
@Composable
fun HugoFooterHint(modifier: Modifier = Modifier, left: String? = null, onBack: (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!left.isNullOrBlank()) {
                Text(
                    left, color = HugoColors.TextDim, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text("OK selecionar", color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(18.dp))
            if (onBack != null) {
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val shape = RoundedCornerShape(8.dp)
                Box(
                    Modifier
                        .clip(shape)
                        .then(if (focused) Modifier.background(HugoFocusGradient) else Modifier.background(Color.White.copy(alpha = 0.05f)))
                        .border(1.dp, Color.White.copy(alpha = if (focused) 0.6f else 0.22f), shape)
                        .clickable(interactionSource = interaction, indication = null, onClick = onBack)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("VOLTAR", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp, maxLines = 1)
                }
            } else {
                Text("VOLTAR sair", color = HugoColors.TextMuted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** Título de seção grande e fino, com subtítulo opcional e ação à direita. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = HugoColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
    }
}

/** Breadcrumb simples ("Filmes › Título") no estilo do mockup de detalhe. */
@Composable
fun HugoBreadcrumb(parts: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, part ->
            if (i > 0) {
                Icon(Icons.Default.ChevronRight, null, tint = HugoColors.TextDim, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(2.dp))
            }
            Text(
                part,
                color = if (i == parts.lastIndex) Color.White else HugoColors.TextMuted,
                fontSize = 16.sp,
                fontWeight = if (i == parts.lastIndex) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (i < parts.lastIndex) Spacer(Modifier.width(6.dp))
        }
    }
}

/** Logo do canal com fallback para as iniciais. */
@Composable
fun ChannelLogo(url: String?, name: String, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Box(
        modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0F1220)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNullOrBlank()) {
            Initials(name)
        } else {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(ctx).data(url).crossfade(true).size(256).build(),
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(4.dp),
                loading = { Initials(name) },
                error = { Initials(name) },
            )
        }
    }
}

@Composable
private fun Initials(name: String) {
    val initials = name.split(' ', '-', '|', '.').filter { it.isNotBlank() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifBlank { "TV" }
    Text(initials, color = HugoColors.TextMuted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}

/** Card de pôster 2:3 para filmes e séries: vidro, borda fina, foco em gradiente. */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    subtitle: String?,
    rating: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        focusScale = 1.06f,
        onFocused = onFocused,
        focusBorderWidth = 2.dp,
        focusedGradient = HugoFocusGradient,
    ) { focused ->
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Color(0xFF0F1220))) {
                PosterPlaceholder(title)
                if (!imageUrl.isNullOrBlank()) {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(ctx).data(imageUrl).crossfade(true).size(400, 600).build(),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        error = { PosterPlaceholder(title) },
                    )
                }
                if (rating != null && rating > 0) {
                    Row(
                        Modifier.align(Alignment.TopEnd).padding(6.dp)
                            .background(Color(0xCC000000), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Star, null, tint = HugoColors.Gold, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("%.1f".format(rating), color = Color.White, fontSize = 11.sp)
                    }
                }
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000))))
                )
            }
            Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                Text(
                    title,
                    color = if (focused) Color.White else Color(0xFFE6EAF4),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    minLines = 2,
                )
                subtitle?.let {
                    Text(
                        it,
                        color = if (focused) Color.White.copy(alpha = 0.85f) else HugoColors.TextMuted,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterPlaceholder(title: String) {
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF241E4D), Color(0xFF0D0D24)))
        ),
        contentAlignment = Alignment.Center
    ) {
        // brilho diagonal discreto atrás do título
        Canvas(Modifier.fillMaxSize()) {
            val r = size.maxDimension * 0.7f
            val c = Offset(size.width * 1.05f, -size.height * 0.05f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(HugoColors.Accent.copy(alpha = 0.30f), Color.Transparent),
                    center = c, radius = r,
                ),
                radius = r, center = c,
            )
        }
        Text(
            title,
            color = HugoColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(10.dp)
        )
    }
}

/** Nome de categoria p/ exibição: tira símbolo decorativo do começo ("✨ Telecine" -> "Telecine"). */
fun cleanCategoryName(name: String): String =
    name.trim().trimStart { !it.isLetterOrDigit() }.trim().ifBlank { name.trim() }

/** Item de categoria da barra lateral: vidro escuro; selecionado acende o gradiente. */
@Composable
fun CategoryRow(name: String, count: Int?, selected: Boolean, accent: Color, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        selected = selected,
        selectedGradient = HugoFocusGradient,
        color = Color.White.copy(alpha = 0.035f),
        focusedGradient = if (selected) HugoFocusGradient else Brush.horizontalGradient(
            listOf(HugoColors.Accent.copy(alpha = 0.42f), HugoColors.Pink.copy(alpha = 0.34f))
        ),
        focusScale = 1.02f,
        shape = RoundedCornerShape(13.dp),
        borderColor = Color.White.copy(alpha = 0.07f),
        modifier = Modifier.fillMaxWidth().height(52.dp)
    ) { focused ->
        Row(
            Modifier.fillMaxSize().padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // filete da cor da seção quando não está selecionado
            Box(
                Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (selected || focused) Color.White.copy(alpha = 0.85f) else accent.copy(alpha = 0.75f))
            )
            Spacer(Modifier.width(10.dp))
            Text(
                cleanCategoryName(name),
                color = if (selected || focused) Color.White else Color(0xFFD6DCEC),
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            count?.let {
                Text(
                    "$it",
                    color = if (selected || focused) Color.White.copy(alpha = 0.9f) else HugoColors.TextDim,
                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                )
            }
            if (selected) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.ChevronRight, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun EmptyState(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        GlassPanel(Modifier.widthIn(max = 520.dp), contentPadding = PaddingValues(horizontal = 28.dp, vertical = 24.dp)) {
            Text(
                message, color = HugoColors.TextMuted, fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
