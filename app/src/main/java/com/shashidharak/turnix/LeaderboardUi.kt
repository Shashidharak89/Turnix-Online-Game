package com.shashidharak.turnix

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

private enum class RankPeriod(val label: String) {
    Today("Today"), Week("Week"), Quarter("Quarter"), All("All Time");

    fun key(now: Long): String {
        val date = Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate()
        return when (this) {
            Today -> "day-$date"
            Week -> "week-${date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))}"
            Quarter -> "quarter-${date.year}-Q${(date.monthValue - 1) / 3 + 1}"
            All -> "all"
        }
    }
}

internal data class RankedPlayer(val uid: String, val name: String, val photo: String, val wins: Long)
internal data class RankingPage(
    val rows: List<RankedPlayer>, val mine: RankedPlayer?, val rank: Long?, val more: Boolean,
)

private fun DocumentSnapshot.player() = RankedPlayer(
    id, getString("displayName") ?: "Player", getString("photoUrl").orEmpty(), getLong("wins") ?: 0L,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LeaderboardScreen(uid: String, now: () -> Long, cache: MutableMap<String, RankingPage>) {
    var period by remember { mutableStateOf(RankPeriod.Today) }
    var instant by remember { mutableLongStateOf(now()) }
    val key = period.key(instant)
    var operation by remember { mutableIntStateOf(0) }
    var append by remember { mutableStateOf(false) }
    var loading by remember(key) { mutableStateOf(true) }
    var error by remember(key) { mutableStateOf(false) }
    var errorMessage by remember(key) { mutableStateOf("Could not refresh rankings. Check your connection.") }
    var page by remember(key) { mutableStateOf(cache[key]) }

    fun load(more: Boolean) {
        instant = now()
        append = more && period.key(instant) == key
        operation++
    }

    LaunchedEffect(key, operation, uid) {
        val players = FirebaseFirestore.getInstance().collection("leaderboards")
            .document(key).collection("players")
        val sorted = players.orderBy("wins", Query.Direction.DESCENDING).orderBy("uid")
        val old = page
        val tail = if (append) old?.rows?.lastOrNull() else null
        val query = if (tail == null) sorted else sorted.startAfter(tail.wins, tail.uid)
        loading = true
        error = false
        errorMessage = "Could not refresh rankings. Check your connection."
        try {
            val result = query.limit(21).get(Source.SERVER).await()
            val rows = result.documents.take(20).map { it.player() }
            val own = if (tail == null) players.document(uid).get(Source.SERVER).await()
                .takeIf { it.exists() }?.player() else old?.mine
            val position = if (tail != null) old?.rank else own?.let {
                sorted.endBefore(it.wins, it.uid).count().get(AggregateSource.SERVER).await().count + 1
            }
            page = RankingPage(((if (tail == null) emptyList() else old?.rows.orEmpty()) + rows).distinctBy { it.uid },
                own, position, result.size() > 20).also { cache[key] = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FirebaseDiagnostics.log("Firestore", "loadLeaderboard", "leaderboards/{period}/players", failure,
                authReady = FirebaseAuth.getInstance().currentUser != null)
            errorMessage = FirebaseDiagnostics.userMessage(failure, "Could not refresh rankings. Check your connection.")
            if (page == null) {
                try {
                    val cached = sorted.limit(20).get(Source.CACHE).await().documents.map { it.player() }
                    if (cached.isNotEmpty()) page = RankingPage(cached, null, null, false)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (cacheFailure: Exception) {
                    FirebaseDiagnostics.log("Firestore", "loadCachedLeaderboard", "leaderboards/{period}/players", cacheFailure,
                        authReady = FirebaseAuth.getInstance().currentUser != null)
                }
            }
            error = true
        } finally {
            loading = false
        }
    }

    val colors = if (androidx.compose.foundation.isSystemInDarkTheme()) darkColorScheme(
        background = Bg, surface = Panel, primary = Violet, onSurface = White, onBackground = White,
    ) else lightColorScheme(primary = Color(0xFF6341AE))
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column {
                PrimaryTabRow(selectedTabIndex = period.ordinal) {
                    RankPeriod.entries.forEach { item ->
                        Tab(selected = period == item, onClick = {
                            period = item
                            load(false)
                        }, text = { Text(item.label, maxLines = 1) })
                    }
                }
                PullToRefreshBox(isRefreshing = loading && page != null && !append,
                    onRefresh = { load(false) }, modifier = Modifier.fillMaxSize()) {
                    Crossfade(targetState = key, animationSpec = tween(if (LocalMotionEnabled.current) 140 else 0),
                        label = "ranking period") { shown ->
                        val data = if (shown == key) page else cache[shown]
                        LazyColumn(contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (data == null && loading) item { SkeletonScreen("leaderboard") }
                            if (error) item {
                                Text(errorMessage)
                                TextButton(onClick = { load(false) }) { Text("Retry") }
                            }
                            if (data != null) {
                                if (data.rows.isEmpty()) item { Text("No verified wins in this period yet.") }
                                else item { LeaderboardPodium(data.rows.take(3)) }
                                item {
                                    val own = data.mine
                                    if (own != null) RankingRow(data.rank, own, true)
                                    else Text(if (error) "Your rank is unavailable offline." else "Win an online match to enter the rankings.")
                                }
                                itemsIndexed(data.rows, key = { _, player -> player.uid }) { index, player ->
                                    RankingRow((index + 1).toLong(), player, player.uid == uid)
                                }
                                if (data.more) item {
                                    OutlinedButton(onClick = { load(true) }, enabled = !loading,
                                        modifier = Modifier.fillMaxWidth()) {
                                        Text(if (loading && append) "Loading…" else "Load 20 more")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeaderboardPodium(players: List<RankedPlayer>) {
    val medals = listOf(Color(0xFFF6C75E), Color(0xFFCFD9EF), Color(0xFFE4A475))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom) {
        listOf(1, 0, 2).forEach { index ->
            val player = players.getOrNull(index)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (player != null) {
                    AccountAvatar(Profile(name = player.name, photoUrl = player.photo), 44)
                    Text(player.name, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text("${player.wins} wins", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(listOf(100, 76, 59)[index].dp)
                        .depthSurface(medals[index], 16.dp), contentAlignment = Alignment.Center) {
                        Text("#${index + 1}", color = Color(0xFF251B31), fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun RankingRow(rank: Long?, player: RankedPlayer, own: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().depthSurface(if (own) colors.primaryContainer else colors.surface)
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(rank?.let { "#$it" } ?: "—", fontWeight = FontWeight.Bold)
        AccountAvatar(Profile(name = player.name, photoUrl = player.photo), 36)
        Text(if (own) "${player.name} · You" else player.name, Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${player.wins} wins", fontWeight = FontWeight.SemiBold)
    }
}
