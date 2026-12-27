package com.shashidharak.turnix

import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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

@Composable
internal fun AccountAvatar(profile: Profile, size: Int, description: String? = null) {
    val photo by produceState<ImageBitmap?>(null, profile.photoUrl) {
        value = null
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
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }
    }
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(0xFF343354))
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
        val deferred = won && side != (if (state.ply % 2 == 1) 1 else 2)
        EndSummary(
            if (battle.cached) "Reconnecting…" else resultTitle(battle.status, won),
            won && !battle.cached,
            when {
                battle.cached -> "Waiting for the server to confirm the result."
                deferred && !vm.battleClaimed -> "Verified victory · reward ready to claim"
                won -> "+10 coins"
                else -> "No coins awarded"
            }
        )
        ArenaContent(battle.game, state, side, false, false) {}
        if (deferred && !vm.battleClaimed && !battle.cached) {
            Action("Claim +10 coins", vm::claimBattle, !vm.busy)
        }
        Action("Play again", { vm.findMatch(battle.game) }, !battle.cached && !vm.busy && (!deferred || vm.battleClaimed))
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
    ArenaContent(battle.game, state, side, turn && !vm.busy && !battle.cached && seconds > 0, vm.haptics, vm::move)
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
    }, state.winner == 1, "Practice · No coins awarded")
    else {
        Players("X", "Computer", !vm.botThinking)
        TurnBanner(if (vm.botThinking) "Computer is thinking…" else "Your turn", "Practice")
    }
    ArenaContent(vm.selectedGame, state, 1, !vm.botThinking && !state.ended, vm.haptics, vm::arenaMove)
    Action(if (state.ended) "Play again" else "Restart practice", vm::resetBot)
    if (state.ended) Action("Back to home", { vm.go(Page.Home) }, kind = ButtonKind.Secondary)
}

@Composable
private fun EndSummary(title: String, victory: Boolean, detail: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusBadge(victory, 76)
        CenteredTitle(title)
        Text(detail, color = if (victory) Gold else Muted, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ArenaContent(game: GameKind, s: ArenaState, side: Int, enabled: Boolean,
                         haptics: Boolean, onAction: (Int) -> Unit) {
    val feedback = LocalHapticFeedback.current
    val legal = if (enabled) Arena.legal(game,s) else emptyList()
    val tap: (Int) -> Unit = { action ->
        if (action in legal) {
            if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onAction(action)
        }
    }
    when (game) {
        GameKind.ConnectFour -> ConnectBoard(s, legal, tap)
        GameKind.HeroDuel -> HeroBoard(s, side, legal, tap)
        GameKind.NumberDuel -> NumberBoard(s, legal, tap)
        GameKind.Dots -> DotsBoard(s, legal, tap)
        else -> Unit
    }
}

@Composable
private fun ConnectBoard(s: ArenaState, legal: List<Int>, tap: (Int) -> Unit) {
    CenteredText("Choose a column")
    CardBox(padding = 6) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(6) { column ->
                Column(Modifier.weight(1f).clip(CardShape)
                    .semantics { contentDescription = "Column ${column + 1}" }
                    .clickable(enabled = column in legal, role = Role.Button) { tap(column) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("⌄", color = if (column in legal) Mint else Muted, fontSize = 20.sp)
                    repeat(5) { row ->
                        val cell = row * 6 + column
                        val mark = s.cells[cell]
                        val drop by animateDpAsState(if (mark == 0) (-28).dp else 0.dp,
                            animationSpec = tween(durationMillis = 220), label = "Disc drop")
                        Box(Modifier.fillMaxWidth(.9f).aspectRatio(1f).clip(CircleShape).background(Bg)) {
                            if (mark != 0) Box(Modifier.fillMaxSize().offset(y = drop).clip(CircleShape)
                                .background(markColor(mark)).then(if (cell in s.line)
                                    Modifier.border(2.dp, White, CircleShape) else Modifier))
                        }
                    }
                }
            }
        }
    }
    CenteredText("Connect four discs to win.")
}

@Composable
private fun HeroBoard(s: ArenaState, side: Int, legal: List<Int>, tap: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(side,3-side).forEachIndexed { n, player ->
            val i = (player - 1) * 3
            Column(Modifier.weight(1f).clip(CardShape).background(Tile).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(if (n == 0) "You" else "Rival", fontWeight = FontWeight.Bold)
                val hp by animateFloatAsState(s.stats[i] / 80f, label = "Health")
                LinearProgressIndicator(progress = { hp }, color = markColor(player))
                Text("HP ${s.stats[i]} / 80", color = markColor(player))
                Text("Energy ${s.stats[i + 1]} / 3", color = Muted, fontSize = 12.sp)
                if (s.stats[i+2] == 1) Text("Guard active", color = Violet, fontSize = 12.sp)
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
                Surface(onClick = { tap(index) }, enabled = index in legal, shape = CardShape, color = Panel,
                    modifier = Modifier.weight(1f).heightIn(min = 62.dp)) {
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
private fun NumberBoard(s: ArenaState, legal: List<Int>, tap: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(FeatureShape).background(BannerBrush).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        CenteredText("SHARED TOTAL")
        Text(s.stats[0].toString(), fontSize = 48.sp, fontWeight = FontWeight.Black)
        Text("Target 21", color = Gold, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        val progress by animateFloatAsState(s.stats[0] / 21f, label = "Total")
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    if (s.recent.isNotEmpty()) Info("Recent moves", s.recent.joinToString("   ") { "+$it" })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..4).forEach { value ->
            FilledTonalButton(onClick = { tap(value) }, enabled = value in legal,
                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                contentPadding = PaddingValues(0.dp), shape = CardShape) {
                Text("+$value", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DotsBoard(s: ArenaState, legal: List<Int>, tap: (Int) -> Unit) {
    CenteredText("Mint ${s.stats.count { it == 1 }}  ·  Violet ${s.stats.count { it == 2 }}")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f)
            .clip(FeatureShape).background(Panel).padding(16.dp)) {
            val step = maxWidth / 2
            Canvas(Modifier.fillMaxSize()) {
                val dx = size.width / 2
                val dy = size.height / 2
                s.stats.forEachIndexed { box, owner ->
                    if (owner != 0) drawRect(markColor(owner).copy(alpha = .36f),
                        Offset(dx * (box % 2), dy * (box / 2)),
                        androidx.compose.ui.geometry.Size(dx, dy))
                }
                repeat(12) { edge ->
                    val horizontal = edge < 6
                    val row = if (horizontal) edge / 2 else (edge-6) / 3
                    val col = if (horizontal) edge % 2 else (edge-6) % 3
                    drawLine(if (s.cells[edge] == 0) Line else markColor(s.cells[edge]),
                        Offset(dx * col,dy * row),
                        Offset(dx * (col + if (horizontal) 1 else 0), dy * (row + if (horizontal) 0 else 1)),
                        strokeWidth = if (s.cells[edge] == 0) 2.dp.toPx() else 4.dp.toPx())
                }
                repeat(9) { dot -> drawCircle(White,3.dp.toPx(),Offset(dx*(dot%3),dy*(dot/3))) }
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
        fleet.winner == 1, "Practice · No coins awarded")
    else TurnBanner(if (vm.botThinking) "Computer is aiming…" else "Your turn", "Practice")
    Text("Enemy waters · ${fleet.hits.size} / 4 hits", fontWeight = FontWeight.Bold)
    SeaGrid(emptySet(), fleet.shots, fleet.hits, null,
        if (vm.botThinking || fleet.winner != 0) emptySet() else (0..15).toSet() - fleet.shots, vm::fleetShot)
    Text("Your fleet", fontWeight = FontWeight.Bold)
    SeaGrid(fleet.fleet.occupied, fleet.enemyShots, fleet.enemyHits, null, emptySet()) {}
    Action(if (fleet.winner == 0) "Restart practice" else "Play again", vm::resetBot)
}

@Composable
private fun SeaGrid(ships: Set<Int>, shots: Set<Int>, hits: Set<Int>, selected: Int?,
                    enabled: Set<Int>, tap: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 270.dp).fillMaxWidth().clip(CardShape).background(Panel).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (row in 0..3) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (col in 0..3) {
                    val cell = row*4+col
                    val label = "${'A'+row}${col+1}"
                    val state = when (cell) { in hits -> "Hit"; in shots -> "Miss"; in ships -> "Ship"; else -> "" }
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(CardShape)
                        .background(when (cell) { in hits -> Danger; in ships -> Active; selected -> Line; else -> Bg })
                        .semantics { contentDescription = "$label $state".trim() }
                        .clickable(enabled = cell in enabled, role = Role.Button) { tap(cell) },
                        contentAlignment = Alignment.Center) {
                        Text(when (cell) { in hits -> "×"; in shots -> "•"; in ships -> "▬"; else -> label },
                            color = if (cell in hits) Pink else if (cell in ships) Mint else Muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CheckinScreen(vm: TurnixViewModel, streak: () -> Unit) {
    val day = vm.today.toEpochDay()
    val credited = vm.checkin.day == day
    val count = vm.checkin.effective(day)
    val cycle = Checkin.cycle(if (credited) count else vm.checkin.next(day))
    Column(Modifier.fillMaxWidth().clip(FeatureShape).background(BannerBrush).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Coin(58)
        CenteredTitle(if (credited) "$count-day streak" else "Day $cycle reward")
        CenteredText(if (credited) "+${Checkin.reward(cycle)} coins credited today"
            else "+${Checkin.reward(cycle)} coins after verified check-in")
    }
    Text("Seven-day reward cycle", fontSize = 18.sp, fontWeight = FontWeight.Bold)
    (1..7).chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { i ->
                val active = i == cycle
                Column(Modifier.weight(1f).clip(CardShape).background(if (active) Active else Panel).padding(6.dp),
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
    if (vm.checkinBusy) Loading("Verifying today’s check-in…")
    else if (!credited) Action(if (vm.checkinError) "Retry check-in" else "Check in", { vm.onForeground(true) })
    else {
        val next = Checkin.cycle(count+1)
        Info("Next reward", "Day $next · +${Checkin.reward(next)} coins tomorrow")
    }
    if (vm.checkinError && !credited) CenteredText("Connect to Firebase to receive today’s reward.")
    Action("View my streak", streak, kind = ButtonKind.Secondary)
}

@Composable
internal fun StreakScreen(vm: TurnixViewModel, back: () -> Unit) {
    val day = vm.today.toEpochDay()
    val streak = vm.checkin.effective(day)
    CardBox(color = Active) {
        CenteredTitle("$streak days")
        CenteredText("Continuous check-in streak")
    }
    Info("Longest streak", "${vm.checkin.longest} days")
    Info("Cycle day", "${Checkin.cycle(streak)} / 7")
    Text("Last 7 days", fontWeight = FontWeight.Bold)
    if (vm.progressionBusy) Loading("Loading streak dates…")
    else if (vm.progressionError) Action("Retry", vm::refreshProgression, kind = ButtonKind.Secondary)
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (day-6..day).forEach {
            Column(Modifier.weight(1f).clip(CardShape).background(if (it in vm.streakDays) Active else Panel)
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
    (board?.season ?: vm.currentSeason)?.let { SeasonBanner(it) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        MissionScope.entries.forEach { scope ->
            val selected = vm.missionScope == scope
            Box(Modifier.weight(1f).clip(CardShape).background(if (selected) Active else Panel)
                .clickable(role = Role.Tab) { vm.selectMissionScope(scope) }.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center) {
                Text(scope.label, color = if (selected) Mint else Muted, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (vm.progressionBusy && board == null) Loading("Verifying mission progress…")
    if (vm.progressionError) Action("Retry mission progress", vm::refreshProgression, kind = ButtonKind.Secondary)
    if (board != null) {
        CenteredText("Resets ${board.window.end} at midnight IST")
        for (mission in board.missions) {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(mission.name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text("+${mission.xp} XP", color = Gold, fontWeight = FontWeight.Bold)
                }
                LinearProgressIndicator(progress = { (mission.count.toFloat() / mission.target).coerceIn(0f,1f) },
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
internal fun MissionReward(mission: Mission?, back: () -> Unit) {
    if (mission == null) {
        Action("Back to missions", back)
        return
    }
    EndSummary("Mission complete!", true, mission.name)
    CardBox(color = Active) { CenteredTitle("+${mission.xp} XP") }
    CenteredText("Awarded to your season. Your coin balance is unchanged.")
    Action("Back to missions", back)
}

@Composable
private fun SeasonBanner(season: SeasonXp) {
    val medal = Medal.from(season.xp)
    val next = Medal.entries.getOrNull(medal.ordinal+1)
    Column(Modifier.fillMaxWidth().clip(FeatureShape).background(BannerBrush).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(season.id, color = Muted, fontSize = 12.sp)
        Art(medal.art, Modifier.size(72.dp), "${medal.title} medal")
        Text(medal.title, color = Gold, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
        Text("${season.xp} XP", fontWeight = FontWeight.Bold)
        if (next != null) {
            val progress = ((season.xp-medal.threshold).toFloat()/(next.threshold-medal.threshold)).coerceIn(0f,1f)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Gold)
            Text("${next.threshold-season.xp} XP to ${next.title}", color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun SeasonScreen(vm: TurnixViewModel, navigate: (Page) -> Unit) {
    val current = TurnixCalendar.season(vm.today)
    if (vm.progressionBusy) Loading("Loading season…")
    else if (vm.progressionError) Action("Retry season", vm::refreshProgression, kind = ButtonKind.Secondary)
    else SeasonBanner(vm.seasons.firstOrNull { it.id == current } ?: SeasonXp(current,0))
    val start = TurnixCalendar.seasonStart(vm.today)
    CenteredText("$start – ${start.plusMonths(3).minusDays(1)} · IST")
    Text("Ranks this quarter", fontWeight = FontWeight.Bold)
    for (medal in Medal.entries) {
        CardBox(padding = 8) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Art(medal.art, Modifier.size(30.dp))
                Text(medal.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text("${medal.threshold} XP", color = Muted, fontSize = 12.sp)
            }
        }
    }
    Action("View medal archive", { navigate(Page.Medals) }, kind = ButtonKind.Secondary)
    Action("Season calendar", { navigate(Page.Calendar) }, kind = ButtonKind.Secondary)
}

@Composable
internal fun MedalArchive(vm: TurnixViewModel) {
    val current = TurnixCalendar.season(vm.today)
    val past = vm.seasons.filter { it.id < current }
    Text("Past quarters", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (vm.progressionBusy) Loading("Loading medals…")
    else if (vm.progressionError) Action("Retry archive", vm::refreshProgression, kind = ButtonKind.Secondary)
    else if (past.isEmpty()) CenteredText("Completed seasons you earned XP in will appear here.")
    else past.forEach { season ->
        val medal = Medal.from(season.xp)
        CardBox {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Art(medal.art, Modifier.size(48.dp))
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
    val defend = enabled && fleet.phase == "resolve" && !ownTurn
    LaunchedEffect(battle.id, battle.revision, battle.cached) {
        if (defend) vm.resolveOnlineFleet()
    }
    if (!active) {
        val win = battle.winnerUid == vm.uid && battle.status == "won" && !battle.cached
        EndSummary(if (battle.cached) "Reconnecting…" else resultTitle(battle.status,win),win,when {
            battle.cached -> "Waiting for the server"
            win && !vm.battleClaimed -> "Verified victory · reward ready to claim"
            win -> "+10 coins"
            else -> "No coins awarded"
        })
        if (win && !vm.battleClaimed) Action("Claim +10 coins", vm::claimBattle, !vm.busy)
        Action("Play again", { vm.findMatch(GameKind.Battleship) }, !vm.busy && !battle.cached && (!win || vm.battleClaimed))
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
            vm::shootOnlineFleet)
        Text("Your fleet",fontWeight = FontWeight.Bold)
        SeaGrid(vm.onlineFleetCells,theirs.keys,theirs.filterValues { it == 2 }.keys,
            pending.takeIf { !ownTurn && fleet.phase == "resolve" },emptySet()) {}
        if (defend) Action("Confirm shot",vm::resolveOnlineFleet)
    }
    if (seconds == 0L) Action("End expired match",{ vm.leave(true) },!vm.busy && !battle.cached)
    Action("Leave battle",leave,!vm.busy,ButtonKind.Secondary)
}
