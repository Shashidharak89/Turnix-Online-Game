package com.shashidharak.turnix

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One inexpensive gradient and offset base shared by all dimensional surfaces. */
@Composable
internal fun Modifier.depthSurface(color: Color = Panel, radius: Dp = 20.dp): Modifier {
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val face = remember(color) { Brush.verticalGradient(listOf(color.copy(alpha = 1f).let { it.copy(red = (it.red + .045f).coerceAtMost(1f), green = (it.green + .045f).coerceAtMost(1f), blue = (it.blue + .045f).coerceAtMost(1f)) }, color)) }
    return this
        .drawBehind {
            drawRoundRect(Color.Black.copy(alpha = .25f), topLeft = androidx.compose.ui.geometry.Offset(0f, 4.dp.toPx()),
                size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()))
        }
        .clip(shape)
        .background(face, shape)
        .drawWithContent {
            drawContent()
            drawRect(Color.White.copy(alpha = .10f), size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
            drawRect(Color.Black.copy(alpha = .15f), topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 3.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx()))
        }
}

/** Skeleton phase is created once by this screen, then passed to every placeholder. */
@Composable
internal fun SkeletonScreen(kind: String) {
    val moving = LocalMotionEnabled.current && LocalAppResumed.current
    val p = if (moving) {
        val transition = rememberInfiniteTransition(label = "screen shimmer")
        val phase by transition.animateFloat(0f, 1f,
            animationSpec = infiniteRepeatable(tween(1700, easing = LinearEasing)), label = "shared phase")
        phase
    } else 0f
    when (kind) {
        "checkin" -> {
            SkeletonBar(140.dp, p)
            repeat(2) { SkeletonBar(72.dp, p) }
        }
        "referrals" -> {
            SkeletonBar(120.dp, p)
            repeat(3) { SkeletonBar(56.dp, p) }
        }
        "leaderboard" -> {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { SkeletonBar(140.dp, p, Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(14.dp))
            repeat(4) { SkeletonBar(60.dp, p); Spacer(Modifier.height(8.dp)) }
        }
        "history" -> {
            SkeletonBar(74.dp, p)
            Spacer(Modifier.height(14.dp))
            repeat(4) { SkeletonBar(70.dp, p); Spacer(Modifier.height(10.dp)) }
        }
        "missions" -> {
            SkeletonBar(130.dp, p)
            Spacer(Modifier.height(12.dp))
            repeat(3) { SkeletonBar(100.dp, p); Spacer(Modifier.height(10.dp)) }
        }
        "season", "medals" -> {
            SkeletonBar(180.dp, p)
            Spacer(Modifier.height(12.dp))
            repeat(3) { SkeletonBar(58.dp, p); Spacer(Modifier.height(10.dp)) }
        }
        "streak" -> {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(7) { SkeletonBar(52.dp, p, Modifier.weight(1f)) }
            }
        }
        else -> SkeletonBar(100.dp, p)
    }
}

@Composable
private fun SkeletonBar(height: Dp, phase: Float, modifier: Modifier = Modifier) {
    val base = Color(0xFF2B2941)
    val brush = remember(phase) {
        Brush.linearGradient(listOf(base, if (phase > 0f) Color(0xFF49445F) else base, base),
            start = androidx.compose.ui.geometry.Offset(phase * 1200f - 500f, 0f),
            end = androidx.compose.ui.geometry.Offset(phase * 1200f + 150f, 0f))
    }
    Spacer(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(18.dp)).background(brush))
}
