package com.shashidharak.turnix.ui.designsystem

import com.shashidharak.turnix.R
import com.shashidharak.turnix.LocalAppResumed
import com.shashidharak.turnix.LocalMotionEnabled
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val DarkTurnix = darkColorScheme(
    background = Color(0xFF101827), surface = Color(0xFF1C293C), surfaceVariant = Color(0xFF25364D),
    onBackground = Color(0xFFF1F6FF), onSurface = Color(0xFFF1F6FF), onSurfaceVariant = Color(0xFFA9B9D0),
    primary = Color(0xFF83C4FA), onPrimary = Color(0xFF10263D), primaryContainer = Color(0xFF263F60),
    onPrimaryContainer = Color(0xFFD8EDFF), secondary = Color(0xFF69DFC5), secondaryContainer = Color(0xFF1D494B),
    onSecondaryContainer = Color(0xFFB4F8E9), tertiary = Color(0xFFFFD166), tertiaryContainer = Color(0xFF403621),
    outline = Color(0xFF586F8A), error = Color(0xFFFFA5A7), errorContainer = Color(0xFF482930),
    onErrorContainer = Color(0xFFFFD9DC),
)
internal val LightTurnix = lightColorScheme(
    background = Color(0xFFEDF3FC), surface = Color(0xFFF8FBFF), surfaceVariant = Color(0xFFE8F1FF),
    onBackground = Color(0xFF142344), onSurface = Color(0xFF142344), onSurfaceVariant = Color(0xFF526581),
    primary = Color(0xFF245BB1), onPrimary = Color.White, primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF142E61), secondary = Color(0xFF0B6D63), secondaryContainer = Color(0xFFC5F3E5),
    onSecondaryContainer = Color(0xFF12584E), tertiary = Color(0xFF825700), tertiaryContainer = Color(0xFFFFEDD2),
    outline = Color(0xFF879FBE), error = Color(0xFF9A3045), errorContainer = Color(0xFFFFE1DE),
    onErrorContainer = Color(0xFF771F32),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val TurnixSans = FontFamily(
    listOf(400, 500, 600, 700, 800).map { weight ->
        Font(R.font.plus_jakarta_sans, weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    }
)
private val baseType = Typography()
private val TurnixType = Typography(
    headlineLarge = baseType.headlineLarge.copy(fontFamily = TurnixSans, fontWeight = FontWeight.Bold),
    headlineMedium = baseType.headlineMedium.copy(fontFamily = TurnixSans, fontWeight = FontWeight.Bold),
    headlineSmall = baseType.headlineSmall.copy(fontFamily = TurnixSans, fontWeight = FontWeight.Bold),
    bodyLarge = baseType.bodyLarge.copy(fontFamily = TurnixSans, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = baseType.bodyMedium.copy(fontFamily = TurnixSans, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = baseType.bodySmall.copy(fontFamily = TurnixSans),
    titleLarge = baseType.titleLarge.copy(fontFamily = TurnixSans, fontWeight = FontWeight.Bold),
    titleMedium = baseType.titleMedium.copy(fontFamily = TurnixSans, fontWeight = FontWeight.SemiBold),
    titleSmall = baseType.titleSmall.copy(fontFamily = TurnixSans, fontWeight = FontWeight.SemiBold),
    labelLarge = baseType.labelLarge.copy(fontFamily = TurnixSans, fontWeight = FontWeight.SemiBold),
    labelMedium = baseType.labelMedium.copy(fontFamily = TurnixSans),
    labelSmall = baseType.labelSmall.copy(fontFamily = TurnixSans),
)

internal enum class TurnixAppearance(val label: String) {
    System("System"), Light("Light"), Dark("Dark")
}

@Composable
internal fun TurnixTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(if (dark) DarkTurnix else LightTurnix,
        typography = TurnixType, content = content)
}

internal enum class Relief { Raised, Inset, Clay }

/** A translucent environment, contact shadow, thin sidewall and gradient face. */
@Composable
internal fun Modifier.softSurface(
    color: Color, radius: Dp, relief: Relief, dark: Boolean,
    endColor: Color = color, pressed: Boolean = false, floatingDistance: Dp = 5.dp,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val inset = relief == Relief.Inset
    val feature = relief == Relief.Clay
    val castsShadow = !inset && floatingDistance > 0.dp
    val ambient = if (dark) Color(0xFF050B17) else Color(0xFF4264A7)
    val resources = LocalContext.current.resources
    val ambientDrawable = remember(resources, dark, castsShadow, feature) {
        if (!castsShadow || !feature) null
        else resources.getDrawable(R.drawable.turnix_ambient_shadow, null).mutate().apply {
            setTint(ambient.toArgb())
            alpha = if (dark) 255 else 216
        }
    }
    return this.drawWithCache {
        val margin = (if (pressed) 15.dp else 20.dp).roundToPx()
        val shadowTop = (if (pressed) 13.dp else 16.dp).roundToPx()
        val shadowBottom = (if (pressed) 18.dp else 24.dp).roundToPx()
        val smallOffset = (if (pressed) 1.dp else floatingDistance).toPx()
        ambientDrawable?.setBounds(-margin, -shadowTop, size.width.toInt() + margin,
            size.height.toInt() + shadowBottom)
        val lip = (if (feature) 3.dp else 2.dp).toPx().coerceAtMost(size.height / 4f)
        val faceHeight = if (inset) size.height else size.height - lip
        val faceSize = Size(size.width, faceHeight)
        val curve = radius.toPx().coerceAtMost(faceSize.minDimension / 2f)
        val corner = CornerRadius(curve)
        val luminance = color.luminance()
        val low = lerp(endColor, ambient, if (dark) .29f else .19f)
        val high = lerp(color, Color.White, if (dark || luminance < .35f) .065f else .46f)
        val insetShade = lerp(color, ambient, if (dark) .19f else .085f)
        val face = Brush.linearGradient(
            colors = if (inset) listOf(insetShade, color, high) else listOf(high, color, endColor),
            end = Offset(size.width * .91f, faceHeight),
        )
        val edge = Brush.linearGradient(listOf(
            Color.White.copy(alpha = if (dark) .22f else if (luminance < .35f) .30f else .78f),
            Color.White.copy(alpha = if (dark) .025f else .24f),
        ), end = Offset(size.width * .43f, faceHeight))
        onDrawBehind {
            if (ambientDrawable != null) {
                drawIntoCanvas { ambientDrawable.draw(it.nativeCanvas) }
            } else if (castsShadow) {
                val spread = 2.dp.toPx()
                drawRoundRect(ambient.copy(alpha = if (dark) .21f else .085f),
                    Offset(-spread, smallOffset - spread),
                    Size(size.width + spread * 2, size.height + spread * 2), CornerRadius(curve + spread))
                drawRoundRect(ambient.copy(alpha = if (dark) .24f else .10f), Offset(0f, smallOffset),
                    size, corner)
            }
            if (!inset) drawRoundRect(low, cornerRadius = corner)
            drawRoundRect(face, size = faceSize, cornerRadius = corner)
            val stroke = (if (feature) 1.dp else .7.dp).toPx()
            if (faceSize.minDimension > stroke * 2) {
                drawRoundRect(edge, Offset(stroke / 2, stroke / 2),
                    Size(faceSize.width - stroke, faceHeight - stroke),
                    CornerRadius((curve - stroke / 2).coerceAtLeast(0f)), style = Stroke(stroke))
            }
        }
    }.clip(shape)
}

@Composable
internal fun Modifier.raised(color: Color = MaterialTheme.colorScheme.surface, radius: Dp = 16.dp): Modifier =
    softSurface(color, radius, Relief.Raised, MaterialTheme.colorScheme.isDark, floatingDistance = 2.dp)

@Composable
internal fun Modifier.recessed(color: Color = MaterialTheme.colorScheme.background, radius: Dp = 16.dp): Modifier =
    softSurface(color, radius, Relief.Inset, MaterialTheme.colorScheme.isDark)

@Composable
internal fun Modifier.clay(color: Color = MaterialTheme.colorScheme.surfaceVariant, radius: Dp = 24.dp): Modifier =
    softSurface(color, radius, Relief.Clay, MaterialTheme.colorScheme.isDark,
        endColor = lerp(color, MaterialTheme.colorScheme.primaryContainer, .18f))

@Composable
internal fun Modifier.floating(
    start: Color, end: Color, radius: Dp = 22.dp, pressed: Boolean = false,
): Modifier = softSurface(start, radius, Relief.Clay, MaterialTheme.colorScheme.isDark, end, pressed)

@Composable
internal fun Modifier.environmentFloor(): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    return drawWithCache {
        val floor = Brush.verticalGradient(
            if (dark) listOf(Color(0xFF111D30), colors.background, Color(0xFF16263A))
            else listOf(Color(0xFFF0F0FF), colors.background, Color(0xFFDDE9FC)),
        )
        val ice = Brush.radialGradient(
            colors = listOf(if (dark) Color(0x445085BA) else Color(0x4777B9F3), Color.Transparent),
            center = Offset(size.width * .92f, size.height * .17f),
            radius = size.width.coerceAtLeast(1f) * .87f,
        )
        val mint = Brush.radialGradient(
            colors = listOf(if (dark) Color(0x26329E9B) else Color(0x30ACEBDD), Color.Transparent),
            center = Offset(0f, size.height * .47f),
            radius = size.width.coerceAtLeast(1f) * 1.1f,
        )
        val seam = if (dark) Color(0x136FAACD) else Color(0x0A7CA2DB)
        onDrawBehind {
            drawRect(floor)
            drawRect(ice)
            drawRect(mint)
            val horizon = size.height * .35f
            for (index in 1..8) {
                val t = index / 8f
                val y = horizon + (size.height - horizon) * t * t
                drawLine(seam, Offset(0f, y + size.width * .10f), Offset(size.width, y), .65.dp.toPx())
            }
            for (index in -2..6) {
                drawLine(seam, Offset(size.width * (.48f + index * .065f), horizon),
                    Offset(size.width * (index * .26f - .2f), size.height), .65.dp.toPx())
            }
        }
    }
}

@Composable
internal fun floatingPressOffset(pressed: Boolean): State<Float> {
    val motion = LocalMotionEnabled.current && LocalAppResumed.current
    return animateFloatAsState(if (pressed && motion) 1.5f else 0f,
        animationSpec = if (motion) tween(100) else snap(), label = "Surface press")
}

internal val ColorScheme.isDark: Boolean get() = background.luminance() < .5f

@Composable
internal fun SoftButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary, foreground: Color = MaterialTheme.colorScheme.onPrimary,
    icon: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val offset = floatingPressOffset(pressed)
    val colors = MaterialTheme.colorScheme
    val face = if (enabled) color else colors.surface
    Row(
        modifier.heightIn(min = 50.dp)
            .graphicsLayer { translationY = offset.value * density }
            .softSurface(face, 16.dp, Relief.Raised, colors.isDark, pressed = pressed, floatingDistance = 2.dp)
            .then(if (focused) Modifier.focusOutline(colors.primary) else Modifier)
            .clickable(interactionSource = source, indication = ripple(), enabled = enabled,
                role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        icon?.invoke()
        Text(label, color = if (enabled) foreground else colors.onSurfaceVariant,
            textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
    }
}

private fun Modifier.focusOutline(color: Color) = drawWithCache {
    val width = 2.dp.toPx()
    onDrawBehind {
        drawRoundRect(color, topLeft = Offset(width, width),
            size = Size((size.width - width * 2).coerceAtLeast(0f), (size.height - width * 2).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(width))
    }
}

@Composable
internal fun SoftField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    label: @Composable () -> Unit, singleLine: Boolean = true, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedTextField(value, onValueChange, modifier, label = label, singleLine = singleLine,
        enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = colors.background, focusedContainerColor = colors.background,
            unfocusedBorderColor = colors.outline, focusedBorderColor = colors.primary,
        ))
}

@Composable
internal fun SoftProgress(progress: () -> Float, modifier: Modifier = Modifier,
                          color: Color = MaterialTheme.colorScheme.primary) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().recessed(radius = 12.dp).padding(3.dp)) {
        LinearProgressIndicator(progress, Modifier.fillMaxWidth().height(6.dp),
            color = color, trackColor = colors.outline.copy(alpha = .24f), gapSize = 0.dp,
            drawStopIndicator = {})
    }
}

@Composable
internal fun <T> SoftSegments(items: List<T>, selected: T, label: (T) -> String, select: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().recessed().selectableGroup().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { item ->
            val current = item == selected
            Box(Modifier.weight(1f).heightIn(min = 48.dp)
                .then(if (current) Modifier.raised(colors.primaryContainer, 12.dp) else Modifier.clip(RoundedCornerShape(12.dp)))
                .selectable(current, role = Role.Tab, onClick = { select(item) }).padding(3.dp),
                contentAlignment = Alignment.Center) {
                Text(label(item), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    color = if (current) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun SoftDialog(
    onDismissRequest: () -> Unit, title: @Composable () -> Unit, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit,
) {
    AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text,
        shape = RoundedCornerShape(26.dp), containerColor = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 0.dp)
}

@Composable
internal fun SoftEmpty(title: String, detail: String, illustration: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().recessed(colors.surface, 20.dp).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        illustration?.invoke()
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(detail, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun SoftError(message: String, retry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().raised(colors.errorContainer, 18.dp).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = colors.onErrorContainer)
        SoftButton("Retry", retry, Modifier.fillMaxWidth(), color = colors.surface, foreground = colors.onSurface)
    }
}
