package com.shashidharak.turnix

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Playback policy for [MotionIcon]. */
enum class PlaybackMode {
    /** Always render final static appearance. */
    STATIC,

    /** Play once each time the user enters a page, then settle static. */
    ONCE_PER_VISIT,

    /** Play once for a specific unique eventKey (e.g., matchId+revision, missionId, checkin-day). */
    ON_EVENT,

    /** Loop gently only while visible, active, and app is resumed. */
    CONTINUOUS_WHILE_ACTIVE
}

/**
 * Tracks page-visit counters, one-shot event deduplication, and cold-launch logo playback
 * outside of composition so recomposition, scrolling, and DB updates never replay animations.
 */
class MotionSessionState {
    private var currentPage: Page? = null
    private val visitCounters = mutableMapOf<Page, Int>()
    private val playedEvents = mutableSetOf<String>()

    var coldLaunchLogoPlayed: Boolean = false
        private set

    fun markColdLaunchLogoPlayed() {
        coldLaunchLogoPlayed = true
    }

    /** Call when navigating to [page]. Increments visit counter only when page actually changes. */
    fun onPageChanged(page: Page): Int {
        if (currentPage != page) {
            currentPage = page
            val next = (visitCounters[page] ?: 0) + 1
            visitCounters[page] = next
            return next
        }
        return visitCounters[page] ?: 1
    }

    fun visitCount(page: Page): Int = visitCounters[page] ?: 0

    /** Returns true the first time [key] is consumed; false on subsequent calls. */
    fun consumeEvent(key: String): Boolean = playedEvents.add(key)

    /** Marks [key] as already settled without animating (used for initial snapshots / history). */
    fun markSettled(key: String) {
        playedEvents.add(key)
    }

    fun hasPlayed(key: String): Boolean = key in playedEvents

    fun clear() {
        currentPage = null
        visitCounters.clear()
        playedEvents.clear()
    }
}

val LocalMotionEnabled = compositionLocalOf { true }
val LocalAppResumed = compositionLocalOf { true }
val LocalMotionSession = compositionLocalOf { MotionSessionState() }

/** Observes system animator duration scale (respects reduced motion / disabled animations). */
@Composable
fun rememberSystemAnimatorEnabled(): Boolean {
    val context = LocalContext.current
    val resolver = remember(context) { context.contentResolver }
    var enabled by remember { mutableStateOf(readAnimatorEnabled(resolver)) }

    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = readAnimatorEnabled(resolver)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        if (uri != null) {
            runCatching { resolver.registerContentObserver(uri, false, observer) }
        }
        enabled = readAnimatorEnabled(resolver)
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return enabled
}

private fun readAnimatorEnabled(resolver: ContentResolver): Boolean =
    runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

/** Tracks whether the current lifecycle owner is RESUMED (app in foreground & visible). */
@Composable
fun rememberIsAppResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            resumed = when (event) {
                Lifecycle.Event.ON_RESUME -> true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> false
                else -> resumed
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return resumed
}

/**
 * Helper to determine if a one-shot animation should run right now for [mode] and keys.
 * Returns a trigger token (non-null) when an animation should play, or null to render settled static.
 */
@Composable
private fun rememberPlaybackTrigger(
    mode: PlaybackMode,
    scopeKey: String,
    visitKey: Any?,
    eventKey: Any?,
    isVisible: Boolean,
    isActive: Boolean
): Boolean {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val session = LocalMotionSession.current

    if (!motionEnabled || !appResumed || !isVisible || !isActive) return false

    return when (mode) {
        PlaybackMode.STATIC -> false
        PlaybackMode.CONTINUOUS_WHILE_ACTIVE -> true
        PlaybackMode.ONCE_PER_VISIT -> {
            val key = "visit:$scopeKey:${visitKey ?: 0}"
            remember(key) { session.consumeEvent(key) }
        }
        PlaybackMode.ON_EVENT -> {
            val ek = eventKey?.toString() ?: return false
            val key = "event:$scopeKey:$ek"
            remember(key) { session.consumeEvent(key) }
        }
    }
}

/** Unified icon identifiers mapped from the Turnix_Expansion_Animated manifest. */
enum class TurnixIcon {
    Logo,
    StreakFlameGold,
    StreakFlameMint,
    Coin,
    MedalBronze,
    MedalSilver,
    MedalGold,
    MedalPlatinum,
    MedalDiamond,
    MedalLegend,
    SuccessCheck,
    VictoryCheck,
    MissionComplete,
    TurnActive,
    TicTacToeX,
    TicTacToeO,
    BattleshipHit,
    BattleshipMiss,
    HeroGuard
}

/**
 * Reusable animated icon component supporting STATIC, ONCE_PER_VISIT, ON_EVENT,
 * and CONTINUOUS_WHILE_ACTIVE playback modes.
 * Respects app Settings toggle, system animator duration scale, and app foreground lifecycle.
 */
@Composable
fun MotionIcon(
    icon: TurnixIcon,
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isActive: Boolean = true,
    isVisible: Boolean = true,
    contentDescription: String? = null
) {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val canLoop = mode == PlaybackMode.CONTINUOUS_WHILE_ACTIVE && motionEnabled && appResumed && isVisible && isActive

    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    when (icon) {
        TurnixIcon.Logo -> TurnixLogoAnimated(
            modifier = semanticsModifier,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.StreakFlameGold -> StreakFlameAnimated(
            modifier = semanticsModifier,
            mint = false,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isActive = isActive,
            isVisible = isVisible,
            looping = canLoop
        )
        TurnixIcon.StreakFlameMint -> StreakFlameAnimated(
            modifier = semanticsModifier,
            mint = true,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isActive = isActive,
            isVisible = isVisible,
            looping = canLoop
        )
        TurnixIcon.Coin -> CoinAnimated(
            modifier = semanticsModifier,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.MedalBronze,
        TurnixIcon.MedalSilver,
        TurnixIcon.MedalGold,
        TurnixIcon.MedalPlatinum,
        TurnixIcon.MedalDiamond,
        TurnixIcon.MedalLegend -> {
            val medal = when (icon) {
                TurnixIcon.MedalBronze -> Medal.Bronze
                TurnixIcon.MedalSilver -> Medal.Silver
                TurnixIcon.MedalGold -> Medal.Gold
                TurnixIcon.MedalPlatinum -> Medal.Platinum
                TurnixIcon.MedalDiamond -> Medal.Diamond
                else -> Medal.Legend
            }
            MedalAnimated(
                medal = medal,
                modifier = semanticsModifier,
                mode = mode,
                visitKey = visitKey,
                eventKey = eventKey,
                isVisible = isVisible
            )
        }
        TurnixIcon.SuccessCheck -> CheckBadgeAnimated(
            modifier = semanticsModifier,
            victory = false,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.VictoryCheck -> CheckBadgeAnimated(
            modifier = semanticsModifier,
            victory = true,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.MissionComplete -> MissionCheckAnimated(
            modifier = semanticsModifier,
            mode = mode,
            visitKey = visitKey,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.TurnActive -> TurnActiveDot(
            modifier = semanticsModifier,
            pulsing = canLoop
        )
        TurnixIcon.TicTacToeX -> TicTacToeMarkAnimated(
            mark = "X",
            modifier = semanticsModifier,
            mode = mode,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.TicTacToeO -> TicTacToeMarkAnimated(
            mark = "O",
            modifier = semanticsModifier,
            mode = mode,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.BattleshipHit -> BattleshipHitAnimated(
            modifier = semanticsModifier,
            mode = mode,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.BattleshipMiss -> BattleshipMissAnimated(
            modifier = semanticsModifier,
            mode = mode,
            eventKey = eventKey,
            isVisible = isVisible
        )
        TurnixIcon.HeroGuard -> HeroGuardAnimated(
            modifier = semanticsModifier,
            mode = mode,
            eventKey = eventKey,
            isVisible = isVisible
        )
    }
}

// ---------------------------------------------------------------------------
// 1. Turnix Logo launch & Google Sign-in entrance animation
//    - Fade-in + slight scale-up (0.90 -> 1.0)
//    - Subtle diagonal highlight sweep across the unchanged logo
//    - ~950ms on cold launch, ~750ms on Google sign-in page visit
// ---------------------------------------------------------------------------
@Composable
fun TurnixLogoAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    durationMs: Int = 950,
    isVisible: Boolean = true,
    isColdLaunch: Boolean = false
) {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val session = LocalMotionSession.current

    val shouldPlay = remember(mode, visitKey, eventKey, isColdLaunch) {
        when {
            !motionEnabled || !appResumed || !isVisible -> false
            isColdLaunch -> if (!session.coldLaunchLogoPlayed) {
                session.markColdLaunchLogoPlayed()
                true
            } else false
            mode == PlaybackMode.ONCE_PER_VISIT -> session.consumeEvent("logo:visit:${visitKey ?: 0}")
            mode == PlaybackMode.ON_EVENT && eventKey != null -> session.consumeEvent("logo:event:$eventKey")
            else -> false
        }
    }

    val alpha = remember(shouldPlay, visitKey, eventKey) { Animatable(if (shouldPlay) 0f else 1f) }
    val scale = remember(shouldPlay, visitKey, eventKey) { Animatable(if (shouldPlay) 0.90f else 1f) }
    val shimmer = remember(shouldPlay, visitKey, eventKey) { Animatable(if (shouldPlay) -0.45f else 1.45f) }

    LaunchedEffect(shouldPlay, visitKey, eventKey) {
        if (shouldPlay) {
            launch {
                alpha.animateTo(1f, tween(durationMillis = (durationMs * 0.45f).toInt(), easing = FastOutSlowInEasing))
            }
            launch {
                scale.animateTo(1f, tween(durationMillis = (durationMs * 0.65f).toInt(), easing = FastOutSlowInEasing))
            }
            delay((durationMs * 0.18f).toLong())
            shimmer.animateTo(1.45f, tween(durationMillis = (durationMs * 0.72f).toInt(), easing = FastOutSlowInEasing))
        } else {
            alpha.snapTo(1f)
            scale.snapTo(1f)
            shimmer.snapTo(1.45f)
        }
    }

    // Match the rounded square silhouette of turnix_logo.xml (rx=35 in 160x160 viewport => ~21.875%)
    Box(
        modifier = modifier
            .graphicsLayer {
                this.alpha = alpha.value
                this.scaleX = scale.value
                this.scaleY = scale.value
            }
            .drawWithContent {
                drawContent()
                val progress = shimmer.value
                if (progress in -0.4f..1.4f) {
                    val corner = size.minDimension * (35f / 160f)
                    val clip = Path().apply {
                        addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = 0f, top = 0f, right = size.width, bottom = size.height,
                                cornerRadius = CornerRadius(corner, corner)
                            )
                        )
                    }
                    clipPath(clip) {
                        val bandWidth = size.width * 0.34f
                        val x = size.width * progress
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.22f),
                                    Color.Transparent
                                ),
                                start = Offset(x - bandWidth, 0f),
                                end = Offset(x + bandWidth, size.height)
                            ),
                            size = size
                        )
                    }
                }
            }
    ) {
        Image(
            painter = painterResource(R.drawable.turnix_logo),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Streak Flame (Gold & Mint) — exact SVG Bézier keyframe interpolation
//    Outer dur = 1700ms (keyTimes 0, 0.23, 0.5, 0.76, 1)
//    Inner dur = 1230ms (keyTimes 0, 0.34, 0.7, 1)
// ---------------------------------------------------------------------------
private val OuterFlameFrames = arrayOf(
    floatArrayOf(0f,-22f, 12f,-10f, 8f,-3f, 15f,4f, 21f,16f, 10f,25f, 0f,25f, -15f,25f, -23f,13f, -15f,1f, -13f,10f, -6f,8f, -6f,0f, -7f,-10f, -1f,-15f, 0f,-22f),
    floatArrayOf(3f,-24f, 8f,-13f, 11f,-6f, 16f,3f, 22f,15f, 10f,25f, 0f,25f, -15f,25f, -21f,15f, -16f,3f, -13f,10f, -5f,9f, -6f,0f, -7f,-10f, 4f,-16f, 3f,-24f),
    floatArrayOf(-3f,-20f, 17f,-11f, 8f,-2f, 14f,5f, 20f,17f, 10f,25f, 0f,25f, -15f,25f, -25f,12f, -15f,-1f, -12f,10f, -6f,8f, -7f,-1f, -7f,-9f, -5f,-15f, -3f,-20f),
    floatArrayOf(2f,-26f, 10f,-17f, 9f,-5f, 15f,2f, 23f,15f, 10f,25f, 0f,25f, -15f,25f, -21f,14f, -16f,2f, -13f,10f, -6f,7f, -5f,0f, -7f,-11f, 2f,-17f, 2f,-26f),
    floatArrayOf(0f,-22f, 12f,-10f, 8f,-3f, 15f,4f, 21f,16f, 10f,25f, 0f,25f, -15f,25f, -23f,13f, -15f,1f, -13f,10f, -6f,8f, -6f,0f, -7f,-10f, -1f,-15f, 0f,-22f)
)
private val OuterFlameTimes = floatArrayOf(0f, 0.23f, 0.50f, 0.76f, 1f)

private val InnerFlameFrames = arrayOf(
    floatArrayOf(0f,2f, 9f,9f, 6f,16f, 0f,23f, -6f,17f, -10f,9f, 0f,2f),
    floatArrayOf(2f,-1f, 10f,9f, 7f,16f, 0f,23f, -6f,17f, -8f,9f, 2f,-1f),
    floatArrayOf(-2f,5f, 8f,10f, 6f,17f, 0f,23f, -6f,17f, -11f,10f, -2f,5f),
    floatArrayOf(0f,2f, 9f,9f, 6f,16f, 0f,23f, -6f,17f, -10f,9f, 0f,2f)
)
private val InnerFlameTimes = floatArrayOf(0f, 0.34f, 0.70f, 1f)

private fun interpolateKeyframes(t: Float, times: FloatArray, frames: Array<FloatArray>, out: FloatArray) {
    val clamped = t.coerceIn(0f, 1f)
    var i = 0
    while (i < times.size - 2 && clamped > times[i + 1]) i++
    val span = (times[i + 1] - times[i]).coerceAtLeast(0.0001f)
    val local = ((clamped - times[i]) / span).coerceIn(0f, 1f)
    val a = frames[i]
    val b = frames[i + 1]
    for (k in out.indices) {
        out[k] = a[k] + (b[k] - a[k]) * local
    }
}

@Composable
fun StreakFlameAnimated(
    modifier: Modifier = Modifier,
    mint: Boolean = false,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isActive: Boolean = true,
    isVisible: Boolean = true,
    looping: Boolean = false
) {
    val outerColor = when {
        !isActive -> Color(0xFF535B75)
        mint -> Color(0xFF7BE8CC)
        else -> Color(0xFFFFD47C)
    }
    val innerColor = when {
        !isActive -> Color(0xFF7A829B)
        mint -> Color(0xFFDCFFF2)
        else -> Color(0xFFFFF3BE)
    }

    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val playOnce = rememberPlaybackTrigger(
        mode = if (mode == PlaybackMode.CONTINUOUS_WHILE_ACTIVE) PlaybackMode.STATIC else mode,
        scopeKey = if (mint) "flame_mint" else "flame_gold",
        visitKey = visitKey,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = isActive
    )

    val outerT: Float
    val innerT: Float

    if (looping && isActive && motionEnabled && appResumed && isVisible) {
        val transition = rememberInfiniteTransition(label = "StreakFlame")
        val o by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1700, easing = LinearEasing), RepeatMode.Restart),
            label = "OuterFlame"
        )
        val inn by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1230, easing = LinearEasing), RepeatMode.Restart),
            label = "InnerFlame"
        )
        outerT = o
        innerT = inn
    } else if (playOnce && isActive) {
        val onceOuter = remember(visitKey, eventKey) { Animatable(0f) }
        val onceInner = remember(visitKey, eventKey) { Animatable(0f) }
        LaunchedEffect(visitKey, eventKey) {
            launch { onceOuter.animateTo(1f, tween(1700, easing = LinearEasing)) }
            onceInner.animateTo(1f, tween(1230, easing = LinearEasing))
        }
        outerT = onceOuter.value
        innerT = onceInner.value
    } else {
        outerT = 0f
        innerT = 0f
    }

    val outerPts = remember { FloatArray(OuterFlameFrames[0].size) }
    val innerPts = remember { FloatArray(InnerFlameFrames[0].size) }
    val outerPath = remember { Path() }
    val innerPath = remember { Path() }

    Canvas(modifier = modifier) {
        val s = (size.minDimension / 128f) * 1.75f
        val cx = size.width * 0.5f
        val cy = size.height * (63f / 128f)

        interpolateKeyframes(outerT, OuterFlameTimes, OuterFlameFrames, outerPts)
        interpolateKeyframes(innerT, InnerFlameTimes, InnerFlameFrames, innerPts)

        outerPath.reset()
        outerPath.moveTo(cx + outerPts[0] * s, cy + outerPts[1] * s)
        outerPath.cubicTo(
            cx + outerPts[2] * s, cy + outerPts[3] * s,
            cx + outerPts[4] * s, cy + outerPts[5] * s,
            cx + outerPts[6] * s, cy + outerPts[7] * s
        )
        outerPath.cubicTo(
            cx + outerPts[8] * s, cy + outerPts[9] * s,
            cx + outerPts[10] * s, cy + outerPts[11] * s,
            cx + outerPts[12] * s, cy + outerPts[13] * s
        )
        outerPath.cubicTo(
            cx + outerPts[14] * s, cy + outerPts[15] * s,
            cx + outerPts[16] * s, cy + outerPts[17] * s,
            cx + outerPts[18] * s, cy + outerPts[19] * s
        )
        outerPath.cubicTo(
            cx + outerPts[20] * s, cy + outerPts[21] * s,
            cx + outerPts[22] * s, cy + outerPts[23] * s,
            cx + outerPts[24] * s, cy + outerPts[25] * s
        )
        outerPath.cubicTo(
            cx + outerPts[26] * s, cy + outerPts[27] * s,
            cx + outerPts[28] * s, cy + outerPts[29] * s,
            cx + outerPts[30] * s, cy + outerPts[31] * s
        )
        outerPath.close()

        innerPath.reset()
        innerPath.moveTo(cx + innerPts[0] * s, cy + innerPts[1] * s)
        innerPath.quadraticTo(
            cx + innerPts[2] * s, cy + innerPts[3] * s,
            cx + innerPts[4] * s, cy + innerPts[5] * s
        )
        innerPath.quadraticTo(
            cx + innerPts[6] * s, cy + innerPts[7] * s,
            cx + innerPts[8] * s, cy + innerPts[9] * s
        )
        innerPath.quadraticTo(
            cx + innerPts[10] * s, cy + innerPts[11] * s,
            cx + innerPts[12] * s, cy + innerPts[13] * s
        )
        innerPath.close()

        drawPath(outerPath, color = outerColor)
        drawPath(innerPath, color = innerColor)
    }
}

// ---------------------------------------------------------------------------
// 3. Coin Flip Animation (780ms, exact SVG scale keyframes)
//    values="0.72 0.72;1.09 1.09;0.92 1.02;0.2 1;1.05 1.05;1 1"
//    keyTimes="0;0.22;0.39;0.55;0.78;1"
// ---------------------------------------------------------------------------
@Composable
fun CoinAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "coin",
        visitKey = visitKey,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )

    val scaleX = remember(shouldPlay, visitKey, eventKey) { Animatable(1f) }
    val scaleY = remember(shouldPlay, visitKey, eventKey) { Animatable(1f) }

    LaunchedEffect(shouldPlay, visitKey, eventKey) {
        if (shouldPlay) {
            launch {
                scaleX.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 780
                        0.72f at 0
                        1.09f at 172
                        0.92f at 304
                        0.20f at 429
                        1.05f at 608
                        1.00f at 780
                    }
                )
            }
            scaleY.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 780
                    0.72f at 0
                    1.09f at 172
                    1.02f at 304
                    1.00f at 429
                    1.05f at 608
                    1.00f at 780
                }
            )
        } else {
            scaleX.snapTo(1f)
            scaleY.snapTo(1f)
        }
    }

    Image(
        painter = painterResource(R.drawable.turnix_coin),
        contentDescription = null,
        modifier = modifier.graphicsLayer {
            this.scaleX = scaleX.value
            this.scaleY = scaleY.value
        },
        contentScale = ContentScale.Fit
    )
}

// ---------------------------------------------------------------------------
// 4. Medal Unlock Animation (760ms lift + clipped diagonal shine sweep)
//    scale: 0.86 -> 1.06 -> 0.99 -> 1 (keyTimes 0, 0.35, 0.74, 1)
//    shine: 480ms starting at 270ms, alpha 0 -> 0.22 -> 0, translate -45..45
// ---------------------------------------------------------------------------
@Composable
fun MedalAnimated(
    medal: Medal,
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "medal_${medal.name}",
        visitKey = visitKey,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )

    val scale = remember(shouldPlay, visitKey, eventKey) { Animatable(1f) }
    val shine = remember(shouldPlay, visitKey, eventKey) { Animatable(-1f) }

    LaunchedEffect(shouldPlay, visitKey, eventKey) {
        if (shouldPlay) {
            launch {
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 760
                        0.86f at 0
                        1.06f at 266
                        0.99f at 562
                        1.00f at 760
                    }
                )
            }
            delay(270)
            shine.animateTo(1f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
        } else {
            scale.snapTo(1f)
            shine.snapTo(-1f)
        }
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                this.scaleX = scale.value
                this.scaleY = scale.value
            }
            .drawWithContent {
                drawContent()
                val p = shine.value
                if (p in -0.95f..0.95f) {
                    val alpha = if (p < 0f) (1f + p) * 0.22f else (1f - p) * 0.22f
                    val s = (size.minDimension / 128f) * 1.65f
                    val cx = size.width * 0.5f
                    val cy = size.height * (68f / 128f)
                    val hexClip = Path().apply {
                        moveTo(cx - 23f * s, cy - 11f * s)
                        lineTo(cx, cy - 23f * s)
                        lineTo(cx + 23f * s, cy - 11f * s)
                        lineTo(cx + 23f * s, cy + 9f * s)
                        lineTo(cx, cy + 24f * s)
                        lineTo(cx - 23f * s, cy + 9f * s)
                        close()
                    }
                    clipPath(hexClip) {
                        val tx = p * 45f * s
                        rotate(degrees = -22f, pivot = Offset(cx + tx, cy)) {
                            drawRect(
                                color = Color.White.copy(alpha = alpha.coerceIn(0f, 0.24f)),
                                topLeft = Offset(cx + tx - 5f * s, cy - 38f * s),
                                size = Size(10f * s, 76f * s)
                            )
                        }
                    }
                }
            }
    ) {
        Image(
            painter = painterResource(medal.art),
            contentDescription = "${medal.title} medal",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
    }
}

// ---------------------------------------------------------------------------
// 5. Completion & Victory Check Badge (PathMeasure stroke draw)
//    success_check: 340ms circle scale + 430ms draw starting at 110ms
//    victory_check: 520ms circle bounce + 420ms draw starting at 100ms
// ---------------------------------------------------------------------------
@Composable
fun CheckBadgeAnimated(
    modifier: Modifier = Modifier,
    victory: Boolean = false,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = if (victory) "victory_check" else "success_check",
        visitKey = visitKey,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )

    val badgeScale = remember(shouldPlay, visitKey, eventKey) { Animatable(1f) }
    val checkProgress = remember(shouldPlay, visitKey, eventKey) { Animatable(1f) }

    LaunchedEffect(shouldPlay, visitKey, eventKey) {
        if (shouldPlay) {
            checkProgress.snapTo(0f)
            launch {
                badgeScale.animateTo(
                    targetValue = 1f,
                    animationSpec = if (victory) {
                        keyframes {
                            durationMillis = 520
                            0.74f at 0
                            1.08f at 286
                            0.99f at 416
                            1.00f at 520
                        }
                    } else {
                        keyframes {
                            durationMillis = 340
                            0.84f at 0
                            1.04f at 245
                            1.00f at 340
                        }
                    }
                )
            }
            delay(if (victory) 100L else 110L)
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = if (victory) 420 else 430, easing = FastOutSlowInEasing)
            )
        } else {
            badgeScale.snapTo(1f)
            checkProgress.snapTo(1f)
        }
    }

    val fullPath = remember { Path() }
    val drawnPath = remember { Path() }
    val measure = remember { PathMeasure() }

    val successTint = Mint
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        withTransform({ scale(badgeScale.value, badgeScale.value, center) }) {
            drawCircle(color = Color(0xFF263D3D), radius = 47f * s, center = center)
            drawCircle(
                color = successTint,
                radius = 47f * s,
                center = center,
                style = Stroke(width = 2.5f * s)
            )
        }
        fullPath.reset()
        fullPath.moveTo(42f * s, 65f * s)
        fullPath.lineTo(56f * s, 80f * s)
        fullPath.lineTo(86f * s, 48f * s)
        drawPartialPath(fullPath, drawnPath, measure, checkProgress.value, successTint, 8f * s)
    }
}

// ---------------------------------------------------------------------------
// 6. Mission Complete Violet Check Icon (460ms)
// ---------------------------------------------------------------------------
@Composable
fun MissionCheckAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    visitKey: Any? = null,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "mission_complete",
        visitKey = visitKey,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )

    val progress = remember(shouldPlay, visitKey, eventKey) { Animatable(if (shouldPlay) 0f else 1f) }
    LaunchedEffect(shouldPlay, visitKey, eventKey) {
        if (shouldPlay) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 460, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
    }

    val fullPath = remember { Path() }
    val drawnPath = remember { Path() }
    val measure = remember { PathMeasure() }

    val missionTint = Violet
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        drawRoundRect(
            color = missionTint,
            topLeft = Offset(29f * s, 29f * s),
            size = Size(70f * s, 70f * s),
            cornerRadius = CornerRadius(13f * s, 13f * s),
            style = Stroke(width = 5f * s)
        )
        fullPath.reset()
        fullPath.moveTo(44f * s, 65f * s)
        fullPath.lineTo(57f * s, 78f * s)
        fullPath.lineTo(86f * s, 49f * s)
        drawPartialPath(fullPath, drawnPath, measure, progress.value, missionTint, 6f * s)
    }
}

// ---------------------------------------------------------------------------
// 7. Active Turn Pulse Dot (1500ms loop while active player's turn)
// ---------------------------------------------------------------------------
@Composable
fun TurnActiveDot(
    modifier: Modifier = Modifier,
    pulsing: Boolean = false
) {
    val pulseT: Float
    if (pulsing) {
        val transition = rememberInfiniteTransition(label = "TurnActive")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
            label = "TurnPulse"
        )
        pulseT = p
    } else {
        pulseT = 1f
    }

    val turnTint = Mint
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        if (pulsing && pulseT < 0.8f) {
            val k = (pulseT / 0.8f).coerceIn(0f, 1f)
            val radius = (25f + (43f - 25f) * k) * s
            val alpha = 0.52f * (1f - k)
            drawCircle(
                color = turnTint.copy(alpha = alpha),
                radius = radius,
                center = center,
                style = Stroke(width = 4f * s)
            )
        }
        drawCircle(color = turnTint, radius = 25f * s, center = center)
    }
}

// ---------------------------------------------------------------------------
// 8. Tic-Tac-Toe X / O progressive stroke draw (230ms / 240ms)
// ---------------------------------------------------------------------------
@Composable
fun TicTacToeMarkAnimated(
    mark: String,
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    if (mark.isEmpty()) return
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "ttt_$mark",
        visitKey = null,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )

    val progress = remember(shouldPlay, eventKey) { Animatable(if (shouldPlay) 0f else 1f) }
    LaunchedEffect(shouldPlay, eventKey) {
        if (shouldPlay) {
            progress.snapTo(0f)
            progress.animateTo(
                1f,
                tween(durationMillis = if (mark == "X") 230 else 240, easing = FastOutSlowInEasing)
            )
        } else {
            progress.snapTo(1f)
        }
    }

    val stroke1 = remember { Path() }
    val stroke2 = remember { Path() }
    val temp = remember { Path() }
    val measure = remember { PathMeasure() }

    val xTint = Mint
    val oTint = Violet
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        if (mark == "X") {
            val p1 = (progress.value / 0.55f).coerceIn(0f, 1f)
            val p2 = ((progress.value - 0.45f) / 0.55f).coerceIn(0f, 1f)
            stroke1.reset()
            stroke1.moveTo(26f * s, 26f * s)
            stroke1.lineTo(102f * s, 102f * s)
            drawPartialPath(stroke1, temp, measure, p1, xTint, 12f * s)

            stroke2.reset()
            stroke2.moveTo(102f * s, 26f * s)
            stroke2.lineTo(26f * s, 102f * s)
            drawPartialPath(stroke2, temp, measure, p2, xTint, 12f * s)
        } else {
            val radius = 39f * s
            drawArc(
                color = oTint,
                startAngle = -90f,
                sweepAngle = 360f * progress.value,
                useCenter = false,
                topLeft = Offset(size.width * 0.5f - radius, size.height * 0.5f - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 11f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 9. Battleship Hit (red X draw, 220ms) & Miss (dot pop, 240ms)
// ---------------------------------------------------------------------------
@Composable
fun BattleshipHitAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "battleship_hit",
        visitKey = null,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )
    val progress = remember(shouldPlay, eventKey) { Animatable(if (shouldPlay) 0f else 1f) }
    LaunchedEffect(shouldPlay, eventKey) {
        if (shouldPlay) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
    }

    val p1Path = remember { Path() }
    val p2Path = remember { Path() }
    val temp = remember { Path() }
    val measure = remember { PathMeasure() }
    val hitColor = Color(0xFFFF9DAA)

    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        val p1 = (progress.value / 0.55f).coerceIn(0f, 1f)
        val p2 = ((progress.value - 0.45f) / 0.55f).coerceIn(0f, 1f)
        p1Path.reset()
        p1Path.moveTo(39f * s, 39f * s)
        p1Path.lineTo(89f * s, 89f * s)
        drawPartialPath(p1Path, temp, measure, p1, hitColor, 9f * s)
        p2Path.reset()
        p2Path.moveTo(89f * s, 39f * s)
        p2Path.lineTo(39f * s, 89f * s)
        drawPartialPath(p2Path, temp, measure, p2, hitColor, 9f * s)
    }
}

@Composable
fun BattleshipMissAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "battleship_miss",
        visitKey = null,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )
    val scale = remember(shouldPlay, eventKey) { Animatable(1f) }
    LaunchedEffect(shouldPlay, eventKey) {
        if (shouldPlay) {
            scale.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 240
                    0.15f at 0
                    1.18f at 180
                    1.00f at 240
                }
            )
        } else {
            scale.snapTo(1f)
        }
    }

    val missTint = Muted
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        drawCircle(
            color = missTint,
            radius = 12f * s * scale.value,
            center = Offset(size.width * 0.5f, size.height * 0.5f)
        )
    }
}

// ---------------------------------------------------------------------------
// 10. Hero Duel Guard Shield (700ms scale 1->1.06->1 + outer glow 0->0.35->0)
// ---------------------------------------------------------------------------
@Composable
fun HeroGuardAnimated(
    modifier: Modifier = Modifier,
    mode: PlaybackMode = PlaybackMode.STATIC,
    eventKey: Any? = null,
    isVisible: Boolean = true
) {
    val shouldPlay = rememberPlaybackTrigger(
        mode = mode,
        scopeKey = "hero_guard",
        visitKey = null,
        eventKey = eventKey,
        isVisible = isVisible,
        isActive = true
    )
    val scale = remember(shouldPlay, eventKey) { Animatable(1f) }
    val glowAlpha = remember(shouldPlay, eventKey) { Animatable(0f) }

    LaunchedEffect(shouldPlay, eventKey) {
        if (shouldPlay) {
            launch {
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 700
                        1.00f at 0
                        1.06f at 350
                        1.00f at 700
                    }
                )
            }
            glowAlpha.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 700
                    0f at 0
                    0.35f at 350
                    0f at 700
                }
            )
        } else {
            scale.snapTo(1f)
            glowAlpha.snapTo(0f)
        }
    }

    val shield = remember { Path() }
    val guardTint = Mint
    val guardSurface = Panel
    Canvas(modifier = modifier) {
        val s = size.minDimension / 128f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        shield.reset()
        shield.moveTo(38f * s, 37f * s)
        shield.lineTo(64f * s, 20f * s)
        shield.lineTo(90f * s, 37f * s)
        shield.lineTo(90f * s, 65f * s)
        shield.quadraticTo(64f * s, 91f * s, 38f * s, 65f * s)
        shield.close()

        if (glowAlpha.value > 0.01f) {
            drawPath(
                path = shield,
                color = guardTint.copy(alpha = glowAlpha.value),
                style = Stroke(width = 7f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        withTransform({ scale(scale.value, scale.value, center) }) {
            drawPath(path = shield, color = guardSurface)
            drawPath(
                path = shield,
                color = guardTint,
                style = Stroke(width = 3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawLine(guardTint, Offset(54f * s, 53f * s), Offset(74f * s, 53f * s), 6f * s, StrokeCap.Round)
            drawLine(guardTint, Offset(64f * s, 43f * s), Offset(64f * s, 63f * s), 6f * s, StrokeCap.Round)
        }
    }
}

// ---------------------------------------------------------------------------
// Utility: Draw a partial fraction [progress] of [fullPath] using PathMeasure.
// ---------------------------------------------------------------------------
private fun DrawScope.drawPartialPath(
    fullPath: Path,
    segmentPath: Path,
    measure: PathMeasure,
    progress: Float,
    color: Color,
    strokeWidth: Float
) {
    if (progress <= 0f) return
    measure.setPath(fullPath, false)
    val len = measure.length
    if (len <= 0f) return
    segmentPath.reset()
    measure.getSegment(0f, len * progress.coerceIn(0f, 1f), segmentPath, true)
    drawPath(
        path = segmentPath,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}
