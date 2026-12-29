package com.shashidharak.turnix

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shashidharak.turnix.ui.designsystem.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val illustrationCache = object : LruCache<Int, ImageBitmap>(3 * 1024 * 1024) {
    override fun sizeOf(key: Int, value: ImageBitmap) = value.width * value.height * 4
}

@Composable
internal fun GameIllustration(@DrawableRes id: Int, modifier: Modifier, description: String? = null) {
    val resources = LocalContext.current.resources
    val cached = remember(id) { illustrationCache.get(id) }
    val bitmap by produceState(cached, id, resources) {
        if (cached == null) {
            value = withContext(Dispatchers.IO) {
                illustrationCache.get(id) ?: BitmapFactory.decodeResource(resources, id)
                    ?.asImageBitmap()?.also { illustrationCache.put(id, it) }
            }
        }
    }
    val art = bitmap
    if (art != null) Image(art, description, modifier, contentScale = ContentScale.Fit)
    else Spacer(modifier)
}

internal val GameKind.floatingArt: Int
    get() = when (this) {
        GameKind.TicTacToe -> R.drawable.float_tic
        GameKind.ConnectFour -> R.drawable.float_connect
        GameKind.HeroDuel -> R.drawable.float_hero
        GameKind.NumberDuel -> R.drawable.float_number
        GameKind.Dots -> R.drawable.float_dots
        GameKind.Battleship -> R.drawable.float_fleet
    }

private data class CardColors(val start: Color, val end: Color, val accent: Color)
private val lightGameColors = listOf(
    CardColors(Color(0xFFF8F5FF), Color(0xFFDDDFFF), Color(0xFF4A65BC)),
    CardColors(Color(0xFFF4F8FF), Color(0xFFCDDEFD), Color(0xFF236DB7)),
    CardColors(Color(0xFFFFF6F4), Color(0xFFFBDDDC), Color(0xFFC34E38)),
    CardColors(Color(0xFFEFFBFE), Color(0xFFC8EDF4), Color(0xFF0E7685)),
    CardColors(Color(0xFFE9FCF7), Color(0xFFC3EBE7), Color(0xFF0E766D)),
    CardColors(Color(0xFFEFF7FF), Color(0xFFC7E1FF), Color(0xFF276DB4)),
)
private val darkGameColors = listOf(
    CardColors(Color(0xFF23344D), Color(0xFF333C65), Color(0xFF8DADFA)),
    CardColors(Color(0xFF203550), Color(0xFF284570), Color(0xFF83C4FA)),
    CardColors(Color(0xFF343040), Color(0xFF563A3F), Color(0xFFFFA593)),
    CardColors(Color(0xFF1F374B), Color(0xFF204A5F), Color(0xFF74D5E3)),
    CardColors(Color(0xFF1E3941), Color(0xFF215650), Color(0xFF73DCCB)),
    CardColors(Color(0xFF20364D), Color(0xFF28526F), Color(0xFF8AC8FC)),
)

private data class Goal(val label: String, val status: String, val page: Page, val art: Int, val start: Color, val end: Color)

@Composable
internal fun FloatingDashboard(vm: TurnixViewModel, navigate: (Page) -> Unit, notices: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    LazyColumn(Modifier.widthIn(max = 520.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (vm.message != null || vm.busy) item("notices") { notices() }
        item("banner") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 100.dp).floating(
                    if (dark) Color(0xFF233D61) else Color(0xFFE8EFFF),
                    if (dark) Color(0xFF1F535A) else Color(0xFFA5E4E5), 26.dp,
                ).waveWash(if (dark) Color(0xFF63BBB4) else Color(0xFF409AB9), .15f)
                    .padding(start = 19.dp, end = 10.dp, top = 12.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.brand_slogan), fontSize = 25.sp, lineHeight = 29.sp,
                        fontWeight = FontWeight.ExtraBold, color = colors.onPrimaryContainer)
                    Text("Six games · Online and practice", color = colors.onPrimaryContainer, fontSize = 12.sp,
                        lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                GameIllustration(R.drawable.float_tic, Modifier.width(108.dp).height(73.dp))
            }
        }
        item("daily-goals-heading") { DashboardHeading("Daily goals", true) }
        item("daily-goals") {
            val checkedIn = vm.checkin.day == vm.today.toEpochDay()
            val season = vm.currentSeason?.let { Medal.from(it.xp).title } ?: TurnixCalendar.season(vm.today)
            val goals = listOf(
                Goal("Check-in", if (checkedIn) "Checked in" else "Today’s reward", Page.Checkin, R.drawable.float_calendar,
                    if (dark) Color(0xFF47382E) else Color(0xFFFFF4E4), if (dark) Color(0xFF533C33) else Color(0xFFFFDFBE)),
                Goal("Missions", "Earn XP", Page.Missions, R.drawable.float_missions,
                    if (dark) Color(0xFF203C45) else Color(0xFFE2FCF5), if (dark) Color(0xFF23564F) else Color(0xFFAFE8E0)),
                Goal("Season", season, Page.Season, R.drawable.float_crown,
                    if (dark) Color(0xFF293B58) else Color(0xFFEAF2FF), if (dark) Color(0xFF35496F) else Color(0xFFC8DAFF)),
            )
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                goals.forEach { goal ->
                    val interactions = remember { MutableInteractionSource() }
                    val pressed by interactions.collectIsPressedAsState()
                    val offset = floatingPressOffset(pressed)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 82.dp)
                            .graphicsLayer { translationY = offset.value * density }
                            .floating(goal.start, goal.end, 19.dp, pressed)
                            .clickable(interactions, ripple(), role = Role.Button) { navigate(goal.page) }
                            .padding(horizontal = 5.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        GameIllustration(goal.art, Modifier.size(29.dp))
                        Text(goal.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text(goal.status, color = if (checkedIn && goal.page == Page.Checkin) Mint else Muted,
                            fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        item("game-library-heading") { DashboardHeading("Game library", false) }
        itemsIndexed(GameKind.entries.chunked(2), key = { index, _ -> "games-$index" }) { _, pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { game ->
                    FloatingGameCard(game, !vm.busy, Modifier.weight(1f).fillMaxHeight()) { vm.selectGame(game) }
                }
            }
        }
        item("social-heading") {
            Column {
                Spacer(Modifier.height(6.dp))
                DashboardHeading("Play together", false)
            }
        }
        item("social") {
            CardBox(padding = 8) {
                Action("Friends", { navigate(Page.Friends) }, kind = ButtonKind.Secondary)
                Action("Private room", { navigate(Page.PrivateRoom) }, kind = ButtonKind.Secondary)
                Action("Challenges", { navigate(Page.Challenges) }, kind = ButtonKind.Secondary)
            }
        }
        item("community-heading") { Text("Community", style = MaterialTheme.typography.titleLarge) }
        item("leaderboard") { Action("Leaderboard", { navigate(Page.Leaderboard) }, !vm.busy, ButtonKind.Secondary) }
        item("referrals") { Action("Refer & Earn", { navigate(Page.Referrals) }, !vm.busy, ButtonKind.Secondary) }
        item("notifications") { Action("Notifications", { navigate(Page.Notifications) }, kind = ButtonKind.Secondary) }
    }
}

@Composable
private fun DashboardHeading(title: String, target: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (target) Art(R.drawable.turnix_goals, Modifier.size(21.dp), tint = White)
        else Art(R.drawable.turnix_play_tab, Modifier.size(23.dp), tint = White)
        Text(title, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun FloatingGameCard(game: GameKind, enabled: Boolean, modifier: Modifier, select: () -> Unit) {
    val dark = MaterialTheme.colorScheme.isDark
    val tone = (if (dark) darkGameColors else lightGameColors)[game.ordinal]
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val offset = floatingPressOffset(pressed)
    Column(modifier.graphicsLayer { translationY = offset.value * density }
        .floating(tone.start, tone.end, 21.dp, pressed)
        .clickable(interactions, ripple(), enabled = enabled, onClickLabel = "Choose game mode",
            role = Role.Button, onClick = select)
        .padding(3.dp)) {
        Box(Modifier.fillMaxWidth().height(64.dp).waveWash(tone.accent, if (dark) .19f else .14f),
            contentAlignment = Alignment.Center) {
            GameIllustration(game.floatingArt, Modifier.padding(vertical = 2.dp).fillMaxSize(.98f))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .background(lerp(tone.start, tone.end, .22f), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .padding(start = 10.dp, end = 7.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Column(Modifier.weight(1f)) {
                Text(game.title, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.ExtraBold)
                Text(if (game.online) "Online · Computer" else "Computer", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
            }
            Box(Modifier.size(26.dp).raised(tone.accent, 16.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(9.dp)) {
                    drawPath(Path().apply {
                        moveTo(size.width * .25f, 0f)
                        lineTo(size.width, size.height / 2)
                        lineTo(size.width * .25f, size.height)
                        close()
                    }, if (dark) Color(0xFF10263D) else Color.White)
                }
            }
        }
    }
}

private fun Modifier.waveWash(tint: Color, alpha: Float) = drawWithCache {
    val w = size.width
    val h = size.height
    val wave = Path().apply {
        moveTo(0f, .83f * h)
        cubicTo(.26f * w, .63f * h, .35f * w, 1.09f * h, .61f * w, .72f * h)
        cubicTo(.77f * w, .46f * h, .82f * w, .26f * h, w, .37f * h)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val wash = Brush.linearGradient(listOf(tint.copy(alpha = alpha * .40f), tint.copy(alpha = alpha)),
        end = Offset(w, h))
    onDrawBehind { drawPath(wave, wash) }
}
