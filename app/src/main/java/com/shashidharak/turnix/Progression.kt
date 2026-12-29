package com.shashidharak.turnix

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

object TurnixCalendar {
    val ist: ZoneOffset = ZoneOffset.ofHoursMinutes(5, 30)
    fun date(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atOffset(ist).toLocalDate()
    fun instant(date: LocalDate): Long = date.atStartOfDay().toInstant(ist).toEpochMilli()
    fun quarter(date: LocalDate) = (date.monthValue - 1) / 3 + 1
    fun season(date: LocalDate) = "${date.year}-Q${quarter(date)}"
    fun seasonStart(date: LocalDate): LocalDate = LocalDate.of(date.year, (quarter(date) - 1) * 3 + 1, 1)
    fun window(date: LocalDate, scope: MissionScope): MissionWindow {
        val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
        val month = date.withDayOfMonth(1)
        return when (scope) {
            MissionScope.Daily -> MissionWindow(scope, date, date.plusDays(1))
            MissionScope.Weekly -> MissionWindow(scope, monday, monday.plusDays(7))
            MissionScope.Monthly -> MissionWindow(scope, month, month.plusMonths(1))
        }
    }
}

enum class MissionScope(val key: String, val label: String) {
    Daily("d", "Daily"), Weekly("w", "Weekly"), Monthly("m", "Monthly")
}
data class MissionWindow(val scope: MissionScope, val start: LocalDate, val end: LocalDate) {
    val id get() = "${scope.key}-${start.toEpochDay()}"
}
sealed interface DailyCheckInUiState {
    data object Loading : DailyCheckInUiState
    data object ReadyToClaim : DailyCheckInUiState
    data object AlreadyClaimed : DailyCheckInUiState
    data object Claiming : DailyCheckInUiState
    data class ClaimedSuccess(val amount: Long, val cycle: Int) : DailyCheckInUiState
    data class Error(
        val message: String,
        val errorCode: String,
        val isOffline: Boolean,
        val canRetryClaim: Boolean = false,
    ) : DailyCheckInUiState
}

data class DailyCheckInResponse(
    val serverTime: Long,
    val today: Long,
    val credited: Boolean,
    val awarded: Boolean,
    val amount: Long,
    val cycle: Int,
    val day: Long,
    val streak: Int,
    val longest: Int,
    val loginStreak: Int,
    val longestLoginStreak: Int,
)

internal fun parseDailyCheckInResponse(raw: Map<*, *>, name: String): DailyCheckInResponse {
    fun reqLong(key: String): Long = (raw[key] as? Number)?.toLong()
        ?: throw IllegalStateException("Malformed check-in response from $name: missing '$key'.")
    fun optLong(key: String, fallback: Long): Long = (raw[key] as? Number)?.toLong() ?: fallback
    val day = optLong("day", -1L)
    val streak = optLong("streak", 0L).toInt()
    val longest = optLong("longest", 0L).toInt()
    return DailyCheckInResponse(
        serverTime = reqLong("serverTime"),
        today = reqLong("today"),
        credited = raw["credited"] == true,
        awarded = raw["awarded"] == true,
        amount = optLong("amount", 0L),
        cycle = optLong("cycle", Checkin.cycle(streak.coerceAtLeast(1)).toLong()).toInt(),
        day = day,
        streak = streak,
        longest = longest,
        loginStreak = optLong("loginStreak", streak.toLong()).toInt(),
        longestLoginStreak = optLong("longestLoginStreak", longest.toLong()).toInt(),
    )
}

data class Checkin(val day: Long = -1, val streak: Int = 0, val longest: Int = 0) {
    fun effective(today: Long) = if (day >= today - 1) streak else 0
    fun next(today: Long): Int = if (day == today - 1) streak + 1 else 1
    companion object {
        fun cycle(streak: Int) = if (streak == 0) 0 else (streak - 1) % 7 + 1
        fun reward(cycle: Int) = if (cycle == 7) 10 else cycle
        fun read(s: DocumentSnapshot) = Checkin(s.getLong("lastCheckinDay") ?: -1,
            s.getLong("currentStreak")?.toInt() ?: 0, s.getLong("longestStreak")?.toInt() ?: 0)
    }
}
data class SeasonXp(val id: String, val xp: Int, val archivedMedal: String? = null)
data class MissionGrant(val awarded: Boolean, val season: SeasonXp?, val rankUp: Boolean, val claimId: String?)
enum class Medal(val title: String, val threshold: Int, val art: Int) {
    Bronze("Bronze",0,R.drawable.turnix_medal_bronze), Silver("Silver",500,R.drawable.turnix_medal_silver),
    Gold("Gold",1500,R.drawable.turnix_medal_gold), Platinum("Platinum",3000,R.drawable.turnix_medal_platinum),
    Diamond("Diamond",5000,R.drawable.turnix_medal_diamond), Legend("Legend",10000,R.drawable.turnix_medal_legend);
    companion object { fun from(xp: Int) = entries.last { xp >= it.threshold } }
}
data class Mission(val index: Int, val name: String, val count: Int, val target: Int, val xp: Int, val claimed: Boolean)
data class MissionBoard(val window: MissionWindow, val missions: List<Mission>, val season: SeasonXp)

class ProgressionRepository(private val db: FirebaseFirestore) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private val archived = mutableMapOf<String, String>()
    private val stamp get() = FieldValue.serverTimestamp()
    suspend fun serverNow(uid: String): Long = withTimeoutOrNull(12_000) {
        val clock = user(uid).collection("clock").document("now")
        db.runTransaction { tx -> tx.set(clock,mapOf("time" to stamp)) }.await()
        requireNotNull(clock.get(Source.SERVER).await().getTimestamp("time")).toDate().time
    } ?: error("Could not verify the server date.")

    suspend fun dailyCheckIn(uid: String, claim: Boolean): DailyCheckInResponse {
        val name = if (claim) "claimDailyCheckIn" else "getDailyCheckIn"
        val raw = FirebaseAccess.callable(name, expectedUid = uid, retrySafe = true, timeoutMillis = 15_000L)
            as? Map<*, *> ?: throw IllegalStateException("Invalid check-in response from $name.")
        return parseDailyCheckInResponse(raw, name)
    }

    suspend fun streakDays(uid: String, today: Long): Set<Long> = coroutineScope {
        val ledger = user(uid).collection("coinTransactions")
        (today-6..today).map { day ->
            async {
                val event = ledger.document("checkin-$day").get(Source.SERVER).await()
                day.takeIf { event.exists() }
            }
        }.awaitAll().filterNotNull().toSet()
    }

    suspend fun currentSeason(uid: String, date: LocalDate): SeasonXp {
        val id = TurnixCalendar.season(date)
        val snapshot = user(uid).collection("seasons").document(id).get(Source.DEFAULT).await()
        return SeasonXp(id,snapshot.getLong("xp")?.toInt() ?: 0)
    }

    suspend fun seasons(uid: String, today: LocalDate): List<SeasonXp> {
        val id = TurnixCalendar.season(today)
        if (archived[uid] != id) {
            FirebaseAccess.callable("refreshSeasonArchive", expectedUid = uid, retrySafe = true)
            archived[uid] = id
        }
        return user(uid).collection("seasons").get(Source.DEFAULT).await().documents.map {
            SeasonXp(it.id, it.getLong("xp")?.toInt() ?: 0, it.getString("medal"))
        }.sortedByDescending { it.id }
    }

    suspend fun missions(uid: String, window: MissionWindow, today: LocalDate): MissionBoard = coroutineScope {
        val user = user(uid)
        val progress = user.collection("missionProgress").document(window.id)
        val split = TurnixCalendar.seasonStart(today).takeIf { window.scope == MissionScope.Weekly && it > window.start }
        val legacyId = split?.let { "w-${it.toEpochDay()}" }
        val legacyLoad = async { legacyId?.let { user.collection("missionProgress").document(it).get(Source.DEFAULT).await() } }
        val claims = (0..2).map { i -> async {
            user.collection("missionClaims").document("${window.id}-$i").get(Source.DEFAULT).await().exists() ||
                (legacyId != null && user.collection("missionClaims").document("$legacyId-$i").get(Source.DEFAULT).await().exists())
        } }
        val seasonLoad = async { currentSeason(uid, today) }
        val current = progress.get(Source.DEFAULT).await()
        val splitProgress = legacyLoad.await()
        val legacy = (current.get("wins") as? List<*>).orEmpty()
        val splitWins = (splitProgress?.get("wins") as? List<*>).orEmpty()
        val wins = (0..5).map { i ->
            ((legacy.getOrNull(i) as? Number)?.toInt() ?: 0) + (current.getLong("game$i")?.toInt() ?: 0) +
                ((splitWins.getOrNull(i) as? Number)?.toInt() ?: 0)
        }
        val days = (current.getLong("days")?.toInt() ?: 0) + (splitProgress?.getLong("days")?.toInt() ?: 0)
        val definitions = when (window.scope) {
            MissionScope.Daily -> listOf(Triple("Check in today", days, 1),
                Triple("Win 3 online battles", wins.sum(), 3), Triple("Win 1 Connect Four battle", wins[1], 1))
            MissionScope.Weekly -> listOf(Triple("Win 10 online battles", wins.sum(), 10),
                Triple("Check in on 5 days", days, 5), Triple("Win in 3 distinct games", wins.count { it > 0 }, 3))
            MissionScope.Monthly -> listOf(Triple("Win 30 online battles", wins.sum(), 30),
                Triple("Check in on 20 days", days, 20), Triple("Win in 5 distinct games", wins.count { it > 0 }, 5))
        }
        val xp = listOf(listOf(20,60,30),listOf(180,120,150),listOf(500,400,300))[window.scope.ordinal]
        val missions = definitions.mapIndexedNotNull { i, (name, count, target) ->
            if (window.scope == MissionScope.Weekly && i == 1 && window.end.toEpochDay() - window.start.toEpochDay() < target)
                null
            else Mission(i, name, count, target, xp[i], claims[i].await())
        }
        MissionBoard(window, missions, seasonLoad.await())
    }

    suspend fun claim(uid: String, window: MissionWindow, mission: Mission): MissionGrant {
        val result = FirebaseAccess.callable("claimMissionReward",
            mapOf("scope" to window.scope.key, "windowId" to window.id, "index" to mission.index),
            expectedUid = uid, retrySafe = true)
            as? Map<*, *> ?: error("Invalid mission response.")
        val seasonId = result["season"] as? String
        val xp = (result["seasonalXp"] as? Number)?.toInt()
        return MissionGrant(result["awarded"] == true,
            if (seasonId != null && xp != null) SeasonXp(seasonId, xp) else null,
            result["rankUp"] == true, result["claimId"] as? String)
    }
}
