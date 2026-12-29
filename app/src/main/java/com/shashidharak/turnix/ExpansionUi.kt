package com.shashidharak.turnix

import com.shashidharak.turnix.ui.designsystem.*
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.io.ByteArrayOutputStream
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.time.LocalDate

private val avatarCache = object : android.util.LruCache<String, ImageBitmap>(2 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

@Composable
internal fun AccountAvatar(profile: Profile, size: Int, description: String? = null) {
    val key = profile.photoUrl
    val cached = remember(key) { if (key.isNotBlank()) avatarCache.get(key) else null }
    val photo by produceState<ImageBitmap?>(cached, key) {
        if (cached != null) {
            value = cached
            return@produceState
        }
        if (key.isBlank()) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val url = URI(profile.photoUrl)
                val host = url.host.orEmpty()
                if (url.scheme != "https" || !host.endsWith(".googleusercontent.com")) return@runCatching null
                val connection = url.toURL().openConnection() as javax.net.ssl.HttpsURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 3000
                    connection.readTimeout = 3000
                    if (connection.responseCode != 200) return@runCatching null
                    val bytes = connection.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var count = input.read(buffer)
                        while (count != -1 && out.size() + count <= 256_000) {
                            out.write(buffer,0,count)
                            count = input.read(buffer)
                        }
                        if (count != -1) return@runCatching null
                        out.toByteArray()
                    }
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    if (options.outWidth !in 1..1024 || options.outHeight !in 1..1024) return@runCatching null
                    val sample = Integer.highestOneBit((maxOf(options.outWidth,options.outHeight) / 128).coerceAtLeast(1))
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                        ?.also { avatarCache.put(key,it) }
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }
    }
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
        .border(1.dp, Violet, CircleShape)
        .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description }),
        contentAlignment = Alignment.Center) {
        val bitmap = photo
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else {
            val initials = profile.name.split(" ").filter { it.isNotBlank() }
                .take(2).mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
            Text(initials.ifBlank { "T" }, color = Violet, fontSize = (size / 2.7f).sp,
                fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ArenaOnline(vm: TurnixViewModel, leave: () -> Unit) {
    val battle = vm.match ?: return
    val state = battle.arena ?: return
    val side = if (battle.xUid == vm.uid) 1 else 2
    val turn = battle.turnUid == vm.uid
    val opponent = battle.names[if (side == 1) battle.oUid else battle.xUid] ?: "Opponent"
    val seconds = secondsUntil(battle.deadlineMs, vm::estimatedServerTime)
    if (battle.status != "active") {
        val won = battle.winnerUid == vm.uid
        val rewarded = won && battle.confirmedReward(vm.uid)
        EndSummary(
            if (battle.cached) "Reconnecting…" else resultTitle(battle.status, won),
            won && !battle.cached,
            when {
                battle.cached -> "Waiting for the server to confirm the result."
                rewarded -> "+${battle.rewardAmount} coins"
                else -> "No coins awarded"
            },
            eventKey = if (won && !battle.cached) "arena_win_${battle.id}" else null,
            showRewardCoin = rewarded, rewardKey = "arena_coin_${battle.id}",
        )
        ArenaContent(battle.game, state, side, false, false, boardKey = "online_${battle.id}") {}
        if (!battle.cached) Action(if (vm.rematchWaitingForRival) "Rematch request sent" else "Request rematch",
            vm::requestRematch, !vm.busy && !vm.rematchWaitingForRival, ButtonKind.Secondary)
        Action("Play again", { vm.findMatch(battle.game) }, !battle.cached && !vm.busy)
        Action("Back to home", { vm.go(Page.Home) }, !vm.busy, ButtonKind.Secondary)
        return
    }
    Players(if (side == 1) "X" else "O", opponent, turn)
    TurnBanner(when {
        battle.cached -> "Reconnecting…"
        seconds == 0L -> "Turn expired"
        turn -> "Your turn"
        else -> "Opponent’s turn"
    }, "${seconds.toString().padStart(2, '0')}s")
    ArenaContent(battle.game, state, side, turn && !vm.busy && !battle.cached && seconds > 0, vm.haptics, boardKey = "online_${battle.id}", onAction = vm::move)
    if (seconds == 0L) Action("End expired match", { vm.leave(true) }, !vm.busy && !battle.cached)
    Action("Leave battle", leave, !vm.busy, ButtonKind.Secondary)
}

private fun resultTitle(status: String, won: Boolean) = when (status) {
    "won" -> if (won) "Victory!" else "Defeat"
    "draw" -> "Draw"
    "expired" -> "Turn expired"
    else -> "Match ended"
}

@Composable
internal fun ArenaPractice(vm: TurnixViewModel) {
    val state = vm.arenaPractice
    if (state.ended) EndSummary(when (state.winner) {
        1 -> "Victory!"
        2 -> "Computer wins"
        else -> "Draw"
    }, state.winner == 1, "Practice · No coins awarded",
        eventKey = if (state.winner == 1) "arena_practice_${vm.selectedGame.id}_${state.ply}" else null)
    else {
        Players("X", "Computer", !vm.botThinking)
        TurnBanner(if (vm.botThinking) "Computer is thinking…" else "Your turn", "Practice")
    }
    ArenaContent(vm.selectedGame, state, 1, !vm.botThinking && !state.ended, vm.haptics, boardKey = "practice_${vm.selectedGame.id}", onAction = vm::arenaMove)
    Action(if (state.ended) "Play again" else "Restart practice", vm::resetBot)
    if (state.ended) Action("Back to home", { vm.go(Page.Home) }, kind = ButtonKind.Secondary)
}

@Composable
private fun EndSummary(title: String, victory: Boolean, detail: String,
                       eventKey: String? = null, showRewardCoin: Boolean = false, rewardKey: String? = null) {
    val colors = MaterialTheme.colorScheme
    val face = when {
        victory -> colors.tertiaryContainer
        title.contains("draw", ignoreCase = true) -> colors.surfaceVariant
        else -> colors.errorContainer
    }
    Column(Modifier.fillMaxWidth().clay(face).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusBadge(victory, 76,
            mode = if (eventKey != null) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
            eventKey = eventKey, victory = true)
        CenteredTitle(title)
        if (showRewardCoin) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MotionIcon(TurnixIcon.Coin, Modifier.size(22.dp),
                    mode = if (rewardKey != null) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                    eventKey = rewardKey)
                Text(detail, color = Gold, fontWeight = FontWeight.Bold)
            }
        } else {
            Text(detail, color = if (victory) Gold else Muted, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ArenaContent(game: GameKind, s: ArenaState, side: Int, enabled: Boolean,
                         haptics: Boolean, boardKey: String = game.id, onAction: (Int) -> Unit) {
    val feedback = LocalHapticFeedback.current
    val legal = if (enabled) Arena.legal(game,s) else emptyList()
    val tap: (Int) -> Unit = { action ->
        if (action in legal) {
            if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onAction(action)
        }
    }
    when (game) {
        GameKind.ConnectFour -> ConnectBoard(s, legal, boardKey, tap)
        GameKind.HeroDuel -> HeroBoard(s, side, legal, boardKey, tap)
        GameKind.NumberDuel -> NumberBoard(s, legal, boardKey, tap)
        GameKind.Dots -> DotsBoard(s, legal, boardKey, tap)
        else -> Unit
    }
}

@Composable
private fun ConnectBoard(s: ArenaState, legal: List<Int>, boardKey: String, tap: (Int) -> Unit) {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val session = LocalMotionSession.current
    val initialCells = remember(boardKey) { s.cells.toList() }
    CenteredText("Choose a column")
    Column(Modifier.fillMaxWidth().recessed(radius = 24.dp).padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(6) { column ->
                val columnSummary = (0..4).map { s.cells[it * 6 + column] }
                    .joinToString(", ") { if (it == 0) "empty" else "Player $it" }
                Column(Modifier.weight(1f).clip(CardShape)
                    .semantics { contentDescription = "Column ${column + 1}: $columnSummary" }
                    .clickable(enabled = column in legal, role = Role.Button) { tap(column) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("⌄", color = if (column in legal) Mint else Muted, fontSize = 20.sp)
                    repeat(5) { row ->
                        val cell = row * 6 + column
                        val mark = s.cells[cell]
                        val isNew = mark != 0 && initialCells.getOrNull(cell) != mark
                        val eventKey = "c4:$boardKey:$cell:$mark"
                        val shouldDrop = isNew && motionEnabled && appResumed && remember(eventKey) { session.consumeEvent(eventKey) }
                        val dropFraction = remember(eventKey, shouldDrop) { Animatable(if (shouldDrop) 0f else 1f) }
                        LaunchedEffect(eventKey, shouldDrop) {
                            if (shouldDrop) {
                                dropFraction.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(250, easing = FastOutSlowInEasing)
                                )
                            } else {
                                dropFraction.snapTo(1f)
                            }
                        }
                        val startY = -(row + 1) * 44f
                        Box(Modifier.fillMaxWidth(.9f).aspectRatio(1f).recessed(Panel, 100.dp)) {
                            if (mark != 0) Box(Modifier.fillMaxSize()
                                .graphicsLayer {
                                    translationY = startY * (1f - dropFraction.value) * density
                                }
                                .clay(markColor(mark), 100.dp).then(if (cell in s.line)
                                    Modifier.border(2.dp, White, CircleShape) else Modifier),
                                contentAlignment = Alignment.Center) {
                                Text(mark.toString(), color = if (mark == 1) Bg else MaterialTheme.colorScheme.onPrimary,
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clearAndSetSemantics { })
                            }
                        }
                    }
                }
            }
        }
    }
    CenteredText("Connect four discs to win.")
}

@Composable
private fun HeroBoard(s: ArenaState, side: Int, legal: List<Int>, boardKey: String, tap: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(side,3-side).forEachIndexed { n, player ->
            val i = (player - 1) * 3
            Column(Modifier.weight(1f).clay(if (n == 0) Active else MaterialTheme.colorScheme.primaryContainer, 24.dp).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeroGuardAnimated(Modifier.size(24.dp), mode = PlaybackMode.STATIC)
                    Text(if (n == 0) "You" else "Rival", fontWeight = FontWeight.Bold)
                }
                val hp by animateFloatAsState(s.stats[i] / 80f,
                    animationSpec = if (LocalMotionEnabled.current && LocalAppResumed.current) tween(160) else snap(),
                    label = "Health")
                SoftProgress(progress = { hp }, color = markColor(player))
                Text("HP ${s.stats[i]} / 80", color = markColor(player))
                Text("Energy ${s.stats[i + 1]} / 3", color = Muted, fontSize = 12.sp)
                if (s.stats[i+2] == 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HeroGuardAnimated(
                            modifier = Modifier.size(18.dp),
                            mode = PlaybackMode.ON_EVENT,
                            eventKey = "guard:$boardKey:$player:${s.ply}"
                        )
                        Text("Guard active", color = Violet, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Choose your action", fontWeight = FontWeight.Bold)
        Text("${s.ply} / 16 turns", color = Muted, fontSize = 12.sp)
    }
    val actions = listOf("Attack" to "15 damage · +1 energy", "Guard" to "Halve the next hit",
        "Heal" to "+10 HP · 1 energy", "Power" to "24 damage · 2 energy")
    actions.chunked(2).forEachIndexed { row, pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEachIndexed { column, (label, detail) ->
                val index = row * 2 + column
                Surface(onClick = { tap(index) }, enabled = index in legal, shape = CardShape, color = Color.Transparent,
                    modifier = Modifier.weight(1f).heightIn(min = 62.dp).raised(radius = 18.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(label, color = if (index in legal) Mint else Muted, fontWeight = FontWeight.Bold)
                        Text(detail, fontSize = 11.sp, color = Muted)
                    }
                }
            }
        }
    }
    if (s.recent.isNotEmpty()) CenteredText("Last action · ${actions[s.recent.last()].first}")
}

@Composable
private fun NumberBoard(s: ArenaState, legal: List<Int>, boardKey: String, tap: (Int) -> Unit) {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val session = LocalMotionSession.current
    val lastDelta = s.recent.lastOrNull()
    val deltaKey = "nd:$boardKey:${s.ply}:$lastDelta"
    val shouldFloat = lastDelta != null && s.ply > 0 && motionEnabled && appResumed &&
        remember(deltaKey) { session.consumeEvent(deltaKey) }
    val deltaOffset = remember(deltaKey, shouldFloat) { Animatable(if (shouldFloat) 10f else 0f) }
    val deltaAlpha = remember(deltaKey, shouldFloat) { Animatable(if (shouldFloat) 0.25f else 1f) }
    LaunchedEffect(deltaKey, shouldFloat) {
        if (shouldFloat) {
            deltaOffset.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
            deltaAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        } else {
            deltaOffset.snapTo(0f)
            deltaAlpha.snapTo(1f)
        }
    }
    Column(Modifier.fillMaxWidth().clay(MaterialTheme.colorScheme.primaryContainer).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        CenteredText("SHARED TOTAL")
        Text(s.stats[0].toString(), fontSize = 48.sp, fontWeight = FontWeight.Black)
        Text("Target 21", color = Gold, fontWeight = FontWeight.Bold)
        if (lastDelta != null) {
            Text(
                "+$lastDelta",
                color = Mint,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier.graphicsLayer {
                    translationY = deltaOffset.value * density
                    alpha = deltaAlpha.value
                }
            )
        }
        Spacer(Modifier.height(10.dp))
        val progress by animateFloatAsState(s.stats[0] / 21f,
            animationSpec = if (motionEnabled && appResumed) tween(160) else snap(), label = "Total")
        SoftProgress(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    if (s.recent.isNotEmpty()) Info("Recent moves", s.recent.joinToString("   ") { "+$it" })
    Row(Modifier.fillMaxWidth().recessed().padding(7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        (1..4).forEach { value ->
            SoftButton("+$value", { tap(value) }, Modifier.weight(1f), value in legal)
        }
    }
}

@Composable
private fun DotsBoard(s: ArenaState, legal: List<Int>, boardKey: String, tap: (Int) -> Unit) {
    val motionEnabled = LocalMotionEnabled.current
    val appResumed = LocalAppResumed.current
    val session = LocalMotionSession.current
    val initialEdges = remember(boardKey) { s.cells.toList() }
    val edgeProgress = remember(boardKey) { List(12) { Animatable(1f) } }
    LaunchedEffect(s.cells, boardKey, motionEnabled, appResumed) {
        if (!motionEnabled || !appResumed) {
            edgeProgress.forEach { it.snapTo(1f) }
            return@LaunchedEffect
        }
        repeat(12) { edge ->
            val owner = s.cells[edge]
            if (owner != 0 && initialEdges.getOrNull(edge) != owner) {
                val eventKey = "dots:$boardKey:$edge:$owner"
                if (motionEnabled && appResumed && session.consumeEvent(eventKey)) {
                    edgeProgress[edge].snapTo(0f)
                    edgeProgress[edge].animateTo(1f, tween(220, easing = FastOutSlowInEasing))
                }
            }
        }
    }
    CenteredText("Mint ${s.stats.count { it == 1 }}  ·  Violet ${s.stats.count { it == 2 }}")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f)
            .recessed(Panel, 24.dp).padding(16.dp)) {
            val edgeColors = listOf(Bg, Mint, Violet)
            val gridColor = Line
            val dotColor = White
            val step = maxWidth / 2
            Canvas(Modifier.fillMaxSize()) {
                val dx = size.width / 2
                val dy = size.height / 2
                s.stats.forEachIndexed { box, owner ->
                    if (owner != 0) drawRect(edgeColors[owner].copy(alpha = .36f),
                        Offset(dx * (box % 2), dy * (box / 2)),
                        androidx.compose.ui.geometry.Size(dx, dy))
                }
                repeat(12) { edge ->
                    val horizontal = edge < 6
                    val row = if (horizontal) edge / 2 else (edge-6) / 3
                    val col = if (horizontal) edge % 2 else (edge-6) % 3
                    val start = Offset(dx * col, dy * row)
                    val fullEnd = Offset(dx * (col + if (horizontal) 1 else 0), dy * (row + if (horizontal) 0 else 1))
                    if (s.cells[edge] == 0) {
                        drawLine(gridColor, start, fullEnd, strokeWidth = 2.dp.toPx())
                    } else {
                        val p = edgeProgress[edge].value.coerceIn(0f, 1f)
                        val end = Offset(start.x + (fullEnd.x - start.x) * p, start.y + (fullEnd.y - start.y) * p)
                        drawLine(edgeColors[s.cells[edge]], start, end, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
                repeat(9) { dot -> drawCircle(dotColor,3.dp.toPx(),Offset(dx*(dot%3),dy*(dot/3))) }
            }
            s.stats.forEachIndexed { box, owner ->
                if (owner != 0) {
                    Box(Modifier.offset(step * (box % 2), step * (box / 2)).size(step),
                        contentAlignment = Alignment.Center) {
                        Text(if (owner == 1) "M" else "V", color = White, fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { contentDescription = "Box ${box + 1}: ${if (owner == 1) "Mint" else "Violet"}" })
                    }
                }
            }
            repeat(12) { edge ->
                val h = edge < 6
                val row = if (h) edge / 2 else (edge-6) / 3
                val col = if (h) edge % 2 else (edge-6) % 3
                val x = (step * (col + if (h) .5f else 0f) - 24.dp).coerceIn(0.dp,maxWidth-48.dp)
                val y = (step * (row + if (h) 0f else .5f) - 24.dp).coerceIn(0.dp,maxHeight-48.dp)
                Box(Modifier.offset(x,y).size(48.dp).semantics {
                    contentDescription = "${if (h) "Horizontal" else "Vertical"} edge, row ${row+1}, column ${col+1}"
                }.clickable(enabled = edge in legal, role = Role.Button) { tap(edge) })
            }
        }
    }
    CenteredText("Draw one edge per turn. Most completed boxes wins.")
}

@Composable
private fun markColor(side: Int) = when (side) { 1 -> Mint; 2 -> Violet; else -> Bg }

@Composable
internal fun FleetScreen(vm: TurnixViewModel) {
    val fleet = vm.fleetPractice
    if (fleet.enemy == null) {
        CenteredTitle("Place your fleet")
        CenteredText("Select two adjacent squares for each of your two ships.")
        SeaGrid(fleet.fleet.occupied, emptySet(), emptySet(), fleet.start,
            (0..15).toSet() - fleet.fleet.occupied, vm::placeFleet)
        Info("Fleet setup", "${fleet.ships.size} / 2 ships placed")
        Action("Clear fleet", vm::clearFleet, kind = ButtonKind.Secondary)
        Action("Confirm fleet", vm::confirmFleet, fleet.fleet.valid)
        return
    }
    if (fleet.winner != 0) EndSummary(if (fleet.winner == 1) "Victory!" else "Computer wins",
        fleet.winner == 1, "Practice · No coins awarded",
        eventKey = if (fleet.winner == 1) "fleet_practice_win_${fleet.hits.size}" else null)
    else TurnBanner(if (vm.botThinking) "Computer is aiming…" else "Your turn", "Practice")
    Text("Enemy waters · ${fleet.hits.size} / 4 hits", fontWeight = FontWeight.Bold)
    SeaGrid(emptySet(), fleet.shots, fleet.hits, null,
        if (vm.botThinking || fleet.winner != 0) emptySet() else (0..15).toSet() - fleet.shots, vm::fleetShot,
        boardKey = "fleet_p_enemy")
    Text("Your fleet", fontWeight = FontWeight.Bold)
    SeaGrid(fleet.fleet.occupied, fleet.enemyShots, fleet.enemyHits, null, emptySet(), {}, boardKey = "fleet_p_self")
    Action(if (fleet.winner == 0) "Restart practice" else "Play again", vm::resetBot)
}

@Composable
private fun SeaGrid(ships: Set<Int>, shots: Set<Int>, hits: Set<Int>, selected: Int?,
                    enabled: Set<Int>, tap: (Int) -> Unit, boardKey: String? = null) {
    val initialShots = remember(boardKey) { shots.toSet() }
    val initialHits = remember(boardKey) { hits.toSet() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 270.dp).fillMaxWidth().recessed(Panel, 22.dp).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (row in 0..3) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (col in 0..3) {
                    val cell = row*4+col
                    val label = "${'A'+row}${col+1}"
                    val state = when (cell) { in hits -> "Hit"; in shots -> "Miss"; in ships -> "Ship"; else -> "" }
                    val isNewHit = boardKey != null && cell in hits && cell !in initialHits
                    val isNewMiss = boardKey != null && cell in shots && cell !in hits && cell !in initialShots
                    Box(Modifier.weight(1f).aspectRatio(1f)
                        .then(when (cell) {
                            in hits -> Modifier.recessed(Danger, 11.dp)
                            in ships -> Modifier.clay(Active, 11.dp)
                            selected -> Modifier.raised(MaterialTheme.colorScheme.primaryContainer, 11.dp)
                            else -> Modifier.recessed(radius = 11.dp)
                        })
                        .semantics { contentDescription = "$label $state".trim() }
                        .clickable(enabled = cell in enabled, role = Role.Button) { tap(cell) },
                        contentAlignment = Alignment.Center) {
                        when {
                            cell in hits -> BattleshipHitAnimated(
                                modifier = Modifier.fillMaxSize(0.62f),
                                mode = if (isNewHit) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                                eventKey = if (isNewHit) "$boardKey:hit:$cell" else null
                            )
                            cell in shots -> BattleshipMissAnimated(
                                modifier = Modifier.fillMaxSize(0.62f),
                                mode = if (isNewMiss) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                                eventKey = if (isNewMiss) "$boardKey:miss:$cell" else null
                            )
                            else -> Text(if (cell in ships) "▬" else label,
                                color = if (cell in ships) Mint else Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CheckinScreen(vm: TurnixViewModel, visitKey: Int, streak: () -> Unit) {
    val uiState = vm.checkinUiState
    val day = vm.today.toEpochDay()
    val credited = vm.checkin.day == day
    val count = vm.checkin.effective(day)
    val cycle = Checkin.cycle(if (credited) count else vm.checkin.next(day))

    // Show error banner for recoverable errors without hiding valid already-loaded status.
    if (uiState is DailyCheckInUiState.Error) {
        Info(if (uiState.isOffline) "Offline" else "Check-in status", uiState.message)
    } else if (vm.checkinMessage != null) {
        Info("Check-in status", vm.checkinMessage!!)
    }

    if (!vm.checkinReady) {
        when (uiState) {
            is DailyCheckInUiState.Error -> {
                Action("Retry check-in status", vm::retryDailyStatus)
                if (uiState.isOffline) CenteredText("Reconnect to the internet to check in.")
            }
            DailyCheckInUiState.Loading, DailyCheckInUiState.Claiming -> SkeletonScreen("checkin")
            else -> {
                Action("Retry check-in status", vm::retryDailyStatus)
            }
        }
        Action("View my streak", streak, kind = ButtonKind.Secondary)
        return
    }

    Column(Modifier.fillMaxWidth().clay(MaterialTheme.colorScheme.tertiaryContainer).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (credited) {
            MotionIcon(
                TurnixIcon.Coin,
                modifier = Modifier.size(58.dp),
                mode = if (uiState is DailyCheckInUiState.ClaimedSuccess || vm.rewardedCheckinDay == day)
                    PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                eventKey = "checkin_coin_$day"
            )
        } else {
            MotionIcon(
                TurnixIcon.StreakFlameGold,
                modifier = Modifier.size(58.dp),
                mode = PlaybackMode.ONCE_PER_VISIT,
                visitKey = visitKey,
                isActive = count > 0,
                contentDescription = if (count > 0) "Active streak flame" else "Inactive streak flame"
            )
        }
        CenteredTitle(if (credited) "${vm.loginStreak}-day login streak" else "Day $cycle reward")
        if (credited) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusBadge(true, 22,
                    mode = if (uiState is DailyCheckInUiState.ClaimedSuccess || vm.rewardedCheckinDay == day)
                        PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                    eventKey = "checkin_ok_$day")
                Text("+${Checkin.reward(cycle)} coins credited today", color = Muted, fontSize = 13.sp)
            }
        } else {
            CenteredText("+${Checkin.reward(cycle)} coins after verified check-in")
        }
    }
    Text("Seven-day reward cycle", fontSize = 18.sp, fontWeight = FontWeight.Bold)
    (1..7).chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { i ->
                val active = i == cycle
                Column(Modifier.weight(1f).clay(if (active) MaterialTheme.colorScheme.tertiaryContainer else Panel, 18.dp).padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Day $i", color = Muted, fontSize = 11.sp)
                    Coin(24)
                    Text("+${Checkin.reward(i)}", color = Gold, fontWeight = FontWeight.Bold)
                    Text(when { i < cycle -> "Done"; active && credited -> "Credited"; active -> "Today"; else -> "Upcoming" },
                        color = if (active) Mint else Muted, fontSize = 10.sp)
                }
            }
            repeat(4-row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    when {
        uiState is DailyCheckInUiState.Claiming || vm.checkinBusy -> Loading("Verifying today’s check-in…")
        !credited -> Action(
            if (uiState is DailyCheckInUiState.Error) "Retry check-in" else "Check in",
            vm::claimDailyCheckIn
        )
        else -> {
            val next = Checkin.cycle(count + 1)
            Info("Next reward", "Day $next · +${Checkin.reward(next)} coins tomorrow")
        }
    }
    if (uiState is DailyCheckInUiState.Error && uiState.isOffline && !credited) {
        CenteredText("No internet connection detected.")
    }
    Action("View my streak", streak, kind = ButtonKind.Secondary)
}

@Composable
internal fun StreakScreen(vm: TurnixViewModel, back: () -> Unit) {
    vm.checkinMessage?.let { Info("Streak status", it) }
    vm.progressionMessage?.let { Info("Streak history", it) }
    if (!vm.checkinReady) {
        if (vm.checkinError) Action("Retry streak status", vm::retryDailyStatus)
        else SkeletonScreen("streak")
        return
    }
    val day = vm.today.toEpochDay()
    val streak = vm.loginStreak
    CardBox(color = Active, shape = FeatureShape) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MotionIcon(
                TurnixIcon.StreakFlameGold,
                modifier = Modifier.size(64.dp),
                mode = PlaybackMode.CONTINUOUS_WHILE_ACTIVE,
                isActive = streak > 0,
                contentDescription = if (streak > 0) "Active streak flame" else "Inactive streak flame"
            )
            CenteredTitle("$streak days")
            CenteredText(if (streak > 0) "Continuous login streak" else "Sign in to start a streak")
        }
    }
    Info("Longest streak", "${vm.longestLoginStreak} days")
    Info("Cycle day", "${Checkin.cycle(vm.checkin.effective(day))} / 7")
    Text("Check-ins in the last 7 days", fontWeight = FontWeight.Bold)
    if (vm.progressionBusy && vm.streakDays.isEmpty()) SkeletonScreen("streak")
    else if (vm.progressionError) Action("Retry", vm::refreshProgression, kind = ButtonKind.Secondary)
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (day-6..day).forEach {
            Column(Modifier.weight(1f).recessed(if (it in vm.streakDays) Active else Panel, 12.dp)
                .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val date = LocalDate.ofEpochDay(it)
                Text(date.dayOfMonth.toString(), color = Muted, fontSize = 12.sp,
                    modifier = Modifier.semantics { contentDescription = date.toString() })
                Text(if (it in vm.streakDays) "✓" else "–", color = Mint)
            }
        }
    }
    Info("Rolling rewards", "Day 8 returns to 1 coin. A missed day restarts the reward cycle.")
    Action("View daily check-in", back, kind = ButtonKind.Secondary)
}

@Composable
internal fun MissionsScreen(vm: TurnixViewModel) {
    val board = vm.missionBoard
    vm.progressionMessage?.let { Info("Mission progress", it) }
    (board?.season ?: vm.currentSeason)?.let { SeasonBanner(it) }
    SoftSegments(MissionScope.entries, vm.missionScope, { it.label }, vm::selectMissionScope)
    if (vm.progressionBusy && board == null) SkeletonScreen("missions")
    if (vm.progressionError) Action("Retry mission progress", vm::refreshProgression, kind = ButtonKind.Secondary)
    if (board != null) {
        CenteredText("Resets ${board.window.end} at midnight IST")
        for (mission in board.missions) {
            val done = mission.claimed || mission.count >= mission.target
            CardBox(color = if (mission.claimed) Active else Panel, padding = 14) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (done) {
                        MissionCheckAnimated(
                            modifier = Modifier.size(22.dp),
                            mode = PlaybackMode.STATIC
                        )
                    }
                    Text(mission.name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text("+${mission.xp} XP", color = Gold, fontWeight = FontWeight.Bold)
                }
                SoftProgress(progress = { (mission.count.toFloat() / mission.target).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth())
                Text("${mission.count.coerceAtMost(mission.target)} / ${mission.target}",
                    color = Muted, fontSize = 12.sp)
                if (mission.claimed) Text("Claimed", color = Mint, fontWeight = FontWeight.Bold)
                else if (mission.count >= mission.target) Action("Claim XP", { vm.claimMission(mission) }, !vm.progressionBusy)
            }
        }
    }
    CenteredText("Mission XP applies to your current season.")
}

@Composable
internal fun MissionReward(mission: Mission?, grant: MissionGrant?, back: () -> Unit) {
    if (mission == null) {
        Action("Back to missions", back)
        return
    }
    EndSummary("Mission complete!", true, mission.name, eventKey = grant?.claimId)
    CardBox(color = Active) { CenteredTitle("+${mission.xp} XP") }
    val upgraded = grant?.season?.takeIf { grant.rankUp }
    if (upgraded != null) {
        val medal = Medal.from(upgraded.xp)
        CardBox(color = Active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MedalAnimated(medal, Modifier.size(50.dp), mode = PlaybackMode.ON_EVENT, eventKey = grant.claimId)
                Text("Rank up · ${medal.title}", fontWeight = FontWeight.Bold)
            }
        }
    }
    CenteredText("Awarded to your season. Your coin balance is unchanged.")
    Action("Back to missions", back)
}

@Composable
private fun SeasonBanner(season: SeasonXp, animateMedal: Boolean = false, visitKey: Int? = null) {
    val medal = Medal.from(season.xp)
    val next = Medal.entries.getOrNull(medal.ordinal+1)
    Column(Modifier.fillMaxWidth().clay(MaterialTheme.colorScheme.primaryContainer).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(season.id, color = Muted, fontSize = 12.sp)
        if (animateMedal) {
            MedalAnimated(
                medal = medal,
                modifier = Modifier.size(72.dp),
                mode = PlaybackMode.ONCE_PER_VISIT,
                visitKey = visitKey
            )
        } else {
            Art(medal.art, Modifier.size(72.dp), "${medal.title} medal")
        }
        Text(medal.title, color = Gold, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
        Text("${season.xp} XP", fontWeight = FontWeight.Bold)
        if (next != null) {
            val progress = ((season.xp-medal.threshold).toFloat()/(next.threshold-medal.threshold)).coerceIn(0f,1f)
            SoftProgress(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Gold)
            Text("${next.threshold-season.xp} XP to ${next.title}", color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun SeasonScreen(vm: TurnixViewModel, visitKey: Int, navigate: (Page) -> Unit) {
    vm.progressionMessage?.let { Info("Season data", it) }
    val current = TurnixCalendar.season(vm.today)
    if (vm.progressionBusy && vm.seasons.isEmpty()) SkeletonScreen("season")
    else if (vm.progressionError) Action("Retry season", vm::refreshProgression, kind = ButtonKind.Secondary)
    else SeasonBanner(vm.seasons.firstOrNull { it.id == current } ?: SeasonXp(current,0), animateMedal = true, visitKey = visitKey)
    val start = TurnixCalendar.seasonStart(vm.today)
    CenteredText("$start – ${start.plusMonths(3).minusDays(1)} · IST")
    CenteredText("${start.plusMonths(3).toEpochDay() - vm.today.toEpochDay()} calendar days left")
    Text("Ranks this quarter", fontWeight = FontWeight.Bold)
    for (medal in Medal.entries) {
        CardBox(padding = 8) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val unlocked = vm.currentSeason?.takeIf { it.id == current }?.let { it.xp >= medal.threshold }
                Art(medal.art, Modifier.size(32.dp))
                Text(medal.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Column(horizontalAlignment = Alignment.End) {
                    Text("${medal.threshold} XP", color = Muted, fontSize = 12.sp)
                    if (unlocked != null) Text(if (unlocked) "Unlocked" else "Locked",
                        color = if (unlocked) Mint else Muted, fontSize = 11.sp)
                }
            }
        }
    }
    Action("View medal archive", { navigate(Page.Medals) }, kind = ButtonKind.Secondary)
    Action("Season calendar", { navigate(Page.Calendar) }, kind = ButtonKind.Secondary)
}

@Composable
internal fun MedalArchive(vm: TurnixViewModel) {
    vm.progressionMessage?.let { Info("Medal archive", it) }
    val current = TurnixCalendar.season(vm.today)
    val past = vm.seasons.filter { it.id < current }
    Text("Past quarters", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (vm.progressionBusy && vm.seasons.isEmpty()) SkeletonScreen("medals")
    else if (vm.progressionError) Action("Retry archive", vm::refreshProgression, kind = ButtonKind.Secondary)
    else if (past.isEmpty()) CenteredText("Completed seasons you earned XP in will appear here.")
    else past.forEach { season ->
        val medal = Medal.entries.firstOrNull { it.title == season.archivedMedal } ?: Medal.from(season.xp)
        CardBox(color = MaterialTheme.colorScheme.tertiaryContainer, shape = FeatureShape) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Art(medal.art, Modifier.size(48.dp), "${medal.title} medal")
                Column {
                    Text("${season.id} · ${medal.title}", fontWeight = FontWeight.Bold)
                    Text("${season.xp} XP", color = Muted)
                }
            }
        }
    }
}

@Composable
internal fun SeasonCalendar(today: LocalDate) {
    Text("Four fixed seasons", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    CenteredText("Each new quarter starts at 0 XP.")
    for (quarter in 1..4) {
        val start = LocalDate.of(today.year,(quarter-1)*3+1,1)
        Info("Q$quarter${if (TurnixCalendar.quarter(today) == quarter) " · Current season" else ""}",
            "$start – ${start.plusMonths(3).minusDays(1)} · IST")
    }
    Info("Previous medals are archived", "Coins and check-in streaks carry forward.")
}

@Composable
internal fun OnlineFleet(vm: TurnixViewModel, leave: () -> Unit) {
    val battle = vm.match ?: return
    val fleet = battle.fleet ?: return
    val side = if (battle.xUid == vm.uid) 1 else 2
    val mine = fleet.shots(side)
    val theirs = fleet.shots(3-side)
    val seconds = secondsUntil(battle.deadlineMs, vm::estimatedServerTime)
    val active = battle.status == "active"
    val ownTurn = battle.turnUid == vm.uid
    val enabled = active && !battle.cached && !vm.busy && seconds > 0
    if (!active) {
        val win = battle.winnerUid == vm.uid && battle.status == "won" && !battle.cached
        val rewarded = win && battle.confirmedReward(vm.uid)
        EndSummary(if (battle.cached) "Reconnecting…" else resultTitle(battle.status,win),win,when {
            battle.cached -> "Waiting for the server"
            rewarded -> "+${battle.rewardAmount} coins"
            else -> "No coins awarded"
        },
            eventKey = if (win) "fleet_win_${battle.id}" else null,
            showRewardCoin = rewarded, rewardKey = "fleet_coin_${battle.id}")
        if (!battle.cached) Action(if (vm.rematchWaitingForRival) "Rematch request sent" else "Request rematch",
            vm::requestRematch, !vm.busy && !vm.rematchWaitingForRival, ButtonKind.Secondary)
        Action("Play again", { vm.findMatch(GameKind.Battleship) }, !vm.busy && !battle.cached)
        Action("Back to home", { vm.go(Page.Home) }, !vm.busy, ButtonKind.Secondary)
        return
    }
    if (fleet.phase == "setup") {
        val ready = fleet.ready[side-1]
        TurnBanner(if (ready) "Waiting for rival fleet" else "Place your fleet", "${seconds}s")
        CenteredText("Place two ships of length two on your own board.")
        val draft = vm.fleetPractice
        SeaGrid(if (ready) vm.onlineFleetCells else draft.fleet.occupied,emptySet(),emptySet(),draft.start,
            if (ready || !enabled) emptySet() else (0..15).toSet()-draft.fleet.occupied,vm::placeFleet)
        if (!ready) {
            Action("Clear fleet",vm::clearFleet,enabled,ButtonKind.Secondary)
            Action("Confirm fleet",vm::confirmOnlineFleet,enabled && draft.fleet.valid)
        }
    } else {
        val pending = fleet.pending
        val cell = if (pending in 0..15) "${'A'+pending/4}${pending%4+1}" else ""
        TurnBanner(when {
            battle.cached -> "Reconnecting…"
            fleet.phase == "resolve" -> if (ownTurn) "Shot sent · $cell" else "Confirm shot · $cell"
            ownTurn -> "Choose a square"
            else -> "Opponent’s turn"
        }, "${seconds}s")
        Text("Enemy waters · ${mine.values.count { it == 2 }} / 4 hits",fontWeight = FontWeight.Bold)
        SeaGrid(emptySet(),mine.keys,mine.filterValues { it == 2 }.keys,
            pending.takeIf { ownTurn && fleet.phase == "resolve" },
            if (enabled && ownTurn && fleet.phase == "shot") (0..15).toSet()-mine.keys else emptySet(),
            vm::shootOnlineFleet, boardKey = "fleet_o_enemy_${battle.id}")
        Text("Your fleet",fontWeight = FontWeight.Bold)
        SeaGrid(vm.onlineFleetCells,theirs.keys,theirs.filterValues { it == 2 }.keys,
            pending.takeIf { !ownTurn && fleet.phase == "resolve" },emptySet(), {}, boardKey = "fleet_o_self_${battle.id}")
    }
    if (seconds == 0L) Action("End expired match",{ vm.leave(true) },!vm.busy && !battle.cached)
    Action("Leave battle",leave,!vm.busy,ButtonKind.Secondary)
}
