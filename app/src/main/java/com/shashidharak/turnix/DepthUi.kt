package com.shashidharak.turnix

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shashidharak.turnix.ui.designsystem.*

@Composable
internal fun Modifier.depthSurface(color: Color = Panel, radius: Dp = 20.dp): Modifier =
    if (radius >= 22.dp) clay(color, radius.coerceAtLeast(24.dp)) else raised(color, radius)

/** One animation per screen. The shimmer phase is read in draw, never in layout or composition. */
@Composable
internal fun SkeletonScreen(kind: String) {
    val moving = LocalMotionEnabled.current && LocalAppResumed.current
    val phase = if (moving) {
        rememberInfiniteTransition(label = "Loading").animateFloat(0f, 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "Shimmer")
    } else null

    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (kind) {
            "checkin" -> {
                SkeletonBar(142.dp, phase)
                repeat(2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(4) { SkeletonBar(72.dp, phase, Modifier.weight(1f)) }
                    }
                }
            }
            "leaderboard" -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(110, 142, 96).forEach { SkeletonBar(it.dp, phase, Modifier.weight(1f)) }
                }
                repeat(4) { SkeletonRow(51.dp, phase) }
            }
            "history" -> repeat(4) { SkeletonRow(55.dp, phase) }
            "missions" -> repeat(3) { SkeletonBar(92.dp, phase) }
            "season" -> {
                SkeletonBar(180.dp, phase)
                repeat(3) { SkeletonRow(49.dp, phase) }
            }
            "medals", "friends", "notifications", "matches" -> repeat(3) { SkeletonRow(58.dp, phase) }
            "referrals" -> {
                SkeletonBar(138.dp, phase)
                SkeletonBar(58.dp, phase)
                repeat(2) { SkeletonRow(60.dp, phase) }
            }
            "streak" -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(7) { SkeletonBar(51.dp, phase, Modifier.weight(1f)) }
            }
            "room" -> repeat(2) { SkeletonRow(48.dp, phase) }
            else -> SkeletonBar(100.dp, phase)
        }
    }
}

@Composable
private fun SkeletonRow(height: Dp, phase: State<Float>?) {
    Row(Modifier.fillMaxWidth().recessed(Panel, 18.dp).height(height).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        SkeletonBar(30.dp, phase, Modifier.width(30.dp), 12.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SkeletonBar(10.dp, phase, Modifier.fillMaxWidth(.76f), 6.dp)
            SkeletonBar(7.dp, phase, Modifier.fillMaxWidth(.49f), 5.dp)
        }
    }
}

@Composable
private fun SkeletonBar(height: Dp, phase: State<Float>?, modifier: Modifier = Modifier, radius: Dp = 18.dp) {
    val base = lerp(Panel, MaterialTheme.colorScheme.outline, .23f)
    val highlight = lerp(base, White, .14f)
    Spacer(modifier.fillMaxWidth().height(height).recessed(base, radius).drawWithCache {
        val width = size.width
        val corner = CornerRadius(radius.toPx())
        val streak = Brush.horizontalGradient(listOf(Color.Transparent, highlight, Color.Transparent),
            startX = 0f, endX = (width * .66f).coerceAtLeast(1f))
        onDrawBehind {
            phase?.let {
                translate(left = width * (1.7f * it.value - .67f)) {
                    drawRoundRect(streak, size = size.copy(width = width * .66f), cornerRadius = corner)
                }
            }
        }
    })
}
