package com.shashidharak.turnix.ui.designsystem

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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val DarkTurnix = darkColorScheme(
    background = Color(0xFF171426), surface = Color(0xFF252039), surfaceVariant = Color(0xFF302943),
    onBackground = Color(0xFFF5F2FF), onSurface = Color(0xFFF5F2FF), onSurfaceVariant = Color(0xFFBDB6D3),
    primary = Color(0xFFA991F7), onPrimary = Color(0xFF211737), primaryContainer = Color(0xFF3E315E),
    onPrimaryContainer = Color(0xFFEDE3FF), secondary = Color(0xFF80E7CE), secondaryContainer = Color(0xFF203C3E),
    onSecondaryContainer = Color(0xFFA4EFDA), tertiary = Color(0xFFFFD66B), tertiaryContainer = Color(0xFF403249),
    outline = Color(0xFF625879), error = Color(0xFFFFB4BC), errorContainer = Color(0xFF492B40),
    onErrorContainer = Color(0xFFFFD9DD),
)
internal val LightTurnix = lightColorScheme(
    background = Color(0xFFEEEAF7), surface = Color(0xFFF8F5FF), surfaceVariant = Color.White,
    onBackground = Color(0xFF252039), onSurface = Color(0xFF252039), onSurfaceVariant = Color(0xFF625B76),
    primary = Color(0xFF7041CC), onPrimary = Color.White, primaryContainer = Color(0xFFE7DCFC),
    onPrimaryContainer = Color(0xFF3E226E), secondary = Color(0xFF126F62), secondaryContainer = Color(0xFFD7EDE7),
    onSecondaryContainer = Color(0xFF15594F), tertiary = Color(0xFF865800), tertiaryContainer = Color(0xFFFFEDD0),
    outline = Color(0xFF817694), error = Color(0xFF9A3045), errorContainer = Color(0xFFF9DEE4),
    onErrorContainer = Color(0xFF771F32),
)

private val TurnixType = Typography(
    bodyLarge = Typography().bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = Typography().bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    titleLarge = Typography().titleLarge.copy(fontWeight = FontWeight.Bold),
    labelLarge = Typography().labelLarge.copy(fontWeight = FontWeight.SemiBold),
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

/** Static relief drawn with cached brushes. The lower lip is inside the component bounds. */
internal fun Modifier.softSurface(color: Color, radius: Dp, relief: Relief, dark: Boolean): Modifier =
    drawWithCache {
        val corner = CornerRadius(radius.toPx().coerceAtMost(size.minDimension / 2f))
        val inset = relief == Relief.Inset
        val clay = relief == Relief.Clay
        val lip = (if (clay) 4.dp else 2.dp).toPx().coerceAtMost(size.height / 4)
        val luminance = color.luminance()
        val shadeAmount = when {
            dark && inset && luminance > .25f -> .12f
            dark -> .40f
            inset && luminance < .35f -> .10f
            else -> .25f
        }
        val shade = lerp(color, if (dark) Color.Black else Color(0xFF8B7AA4), shadeAmount)
        val highlightAmount = when {
            dark && clay -> .10f
            dark -> .075f
            luminance < .35f -> .08f
            else -> .85f
        }
        val highlight = lerp(color, Color.White, highlightAmount)
        val edge = lerp(color, if (dark) Color.White else Color(0xFF88769F), if (dark) .16f else .23f)
        val face = Brush.linearGradient(
            colors = if (inset) listOf(shade, color, highlight) else listOf(highlight, color, color),
            end = Offset(size.width * .87f, size.height),
        )
        val faceSize = if (inset) size else Size(size.width, size.height - lip)
        onDrawBehind {
            if (!inset) drawRoundRect(shade, cornerRadius = corner)
            drawRoundRect(face, size = faceSize, cornerRadius = corner)
            if (size.minDimension > 2.dp.toPx()) {
                val half = .5.dp.toPx()
                drawRoundRect(edge, topLeft = Offset(half, half),
                    size = Size(faceSize.width - 2 * half, faceSize.height - 2 * half),
                    cornerRadius = corner, style = Stroke(2 * half))
            }
        }
    }.clip(RoundedCornerShape(radius))

@Composable
internal fun Modifier.raised(color: Color = MaterialTheme.colorScheme.surface, radius: Dp = 16.dp): Modifier =
    softSurface(color, radius, Relief.Raised, MaterialTheme.colorScheme.isDark)

@Composable
internal fun Modifier.recessed(color: Color = MaterialTheme.colorScheme.background, radius: Dp = 16.dp): Modifier =
    softSurface(color, radius, Relief.Inset, MaterialTheme.colorScheme.isDark)

@Composable
internal fun Modifier.clay(color: Color = MaterialTheme.colorScheme.surfaceVariant, radius: Dp = 26.dp): Modifier =
    softSurface(color, radius, Relief.Clay, MaterialTheme.colorScheme.isDark)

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
    val colors = MaterialTheme.colorScheme
    val face = if (enabled) color else colors.surface
    Row(
        modifier.heightIn(min = 50.dp)
            .softSurface(face, 16.dp, if (pressed) Relief.Inset else Relief.Raised, colors.isDark)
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
