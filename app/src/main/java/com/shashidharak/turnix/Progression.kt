package com.shashidharak.turnix

import com.google.firebase.Timestamp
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
import java.util.Date

object TurnixCalendar {
    val ist: ZoneOffset = ZoneOffset.ofHoursMinutes(5, 30)
    fun date(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atOffset(ist).toLocalDate()
    fun instant(date: LocalDate): Long = date.atStartOfDay().toInstant(ist).toEpochMilli()
    fun quarter(date: LocalDate) = (date.monthValue - 1) / 3 + 1
    fun season(date: LocalDate) = "${date.year}-Q${quarter(date)}"
    fun seasonStart(date: LocalDate): LocalDate = LocalDate.of(date.year, (quarter(date) - 1) * 3 + 1, 1)
    fun window(date: LocalDate, scope: MissionScope): MissionWindow {
        val quarter = seasonStart(date)
        val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
        val month = date.withDayOfMonth(1)
        return when (scope) {
            MissionScope.Daily -> MissionWindow(scope, date, date.plusDays(1))
            MissionScope.Weekly -> MissionWindow(scope, maxOf(monday, quarter), minOf(monday.plusDays(7), quarter.plusMonths(3)))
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
data class SeasonXp(val id: String, val xp: Int)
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
    private val cursors = mutableMapOf<String, DocumentSnapshot>()
    private val stamp get() = FieldValue.serverTimestamp()
    suspend fun serverNow(uid: String): Long = withTimeoutOrNull(12_000) {
        val clock = user(uid).collection("clock").document("now")
        db.runTransaction { tx -> tx.set(clock,mapOf("time" to stamp)) }.await()
        requireNotNull(clock.get(Source.SERVER).await().getTimestamp("time")).toDate().time
    } ?: error("Could not verify the server date.")

    suspend fun checkIn(uid: String, today: Long) {
        val user = user(uid)
        val ledger = user.collection("coinTransactions").document("checkin-$today")
        db.runTransaction { tx ->
            val before = Checkin.read(tx.get(user))
            if (before.day >= today) return@runTransaction
            val streak = before.next(today)
            val cycle = Checkin.cycle(streak)
            val reward = Checkin.reward(cycle)
            tx.update(user, mapOf("lastCheckinDay" to today, "lastCheckinAt" to stamp,
                "currentStreak" to streak, "longestStreak" to maxOf(before.longest, streak),
                "coins" to FieldValue.increment(reward.toLong())))
            tx.set(ledger, mapOf("type" to "daily_checkin", "day" to today, "cycle" to cycle,
                "amount" to reward, "createdAt" to stamp))
        }.await()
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
        val snapshot = user(uid).collection("seasons").document(id).get(Source.SERVER).await()
        return SeasonXp(id,snapshot.getLong("xp")?.toInt() ?: 0)
    }

    suspend fun seasons(uid: String): List<SeasonXp> =
        user(uid).collection("seasons").get(Source.SERVER).await().documents.map {
            SeasonXp(it.id, it.getLong("xp")?.toInt() ?: 0)
        }.sortedByDescending { it.id }

    suspend fun missions(uid: String, window: MissionWindow): MissionBoard {
        val user = user(uid)
        val progress = user.collection("missionProgress").document(window.id)
        val ledger = user.collection("coinTransactions")
        val range = ledger.whereGreaterThanOrEqualTo("createdAt", Timestamp(Date(TurnixCalendar.instant(window.start))))
            .whereLessThan("createdAt", Timestamp(Date(TurnixCalendar.instant(window.end))))
            .orderBy("createdAt")
        val cursorKey = "$uid/${window.id}"
        var cursor = cursors[cursorKey]
        do {
            val query = if (cursor != null) range.startAfter(cursor) else range
            val batch = query.limit(100).get(Source.SERVER).await().documents
            for (event in batch) {
                run {
                    val receipt = progress.collection("applied").document(event.id)
                    db.runTransaction { tx ->
                        if (tx.get(receipt).exists()) return@runTransaction
                        val before = tx.get(progress)
                        val wins = readWins(before).toMutableList()
                        var days = before.getLong("days") ?: 0
                        if (event.getString("type") == "daily_checkin") days++
                        else if (event.getString("type") == "online_win") wins[GameKind.fromId(event.getString("gameId")).ordinal]++
                        else return@runTransaction
                        tx.set(progress, mapOf("scope" to window.scope.key, "event" to event.id,
                            "wins" to wins, "days" to days))
                        tx.set(receipt, mapOf("at" to stamp))
                    }.await()
                    cursors[cursorKey] = event
                }
            }
            cursor = batch.lastOrNull()
        } while (batch.size == 100)

        val current = progress.get(Source.SERVER).await()
        val wins = readWins(current)
        val days = current.getLong("days")?.toInt() ?: 0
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
            else Mission(i, name, count, target, xp[i], user.collection("missionClaims")
                .document("${window.id}-$i").get(Source.SERVER).await().exists())
        }
        val id = TurnixCalendar.season(window.start)
        val season = user.collection("seasons").document(id).get(Source.SERVER).await()
        return MissionBoard(window, missions, SeasonXp(id, season.getLong("xp")?.toInt() ?: 0))
    }

    suspend fun claim(uid: String, window: MissionWindow, mission: Mission): Boolean {
        val user = user(uid)
        val id = "${window.id}-${mission.index}"
        val claim = user.collection("missionClaims").document(id)
        val seasonId = TurnixCalendar.season(window.start)
        val season = user.collection("seasons").document(seasonId)
        return db.runTransaction { tx ->
            if (tx.get(claim).exists()) return@runTransaction false
            val xp = tx.get(season).getLong("xp") ?: 0
            tx.set(season, mapOf("xp" to xp + mission.xp, "lastClaim" to id))
            tx.set(claim, mapOf("scope" to window.scope.key, "n" to mission.index,
                "season" to seasonId, "xp" to mission.xp, "createdAt" to stamp))
            true
        }.await()
    }

    private fun readWins(doc: DocumentSnapshot): List<Int> =
        (doc.get("wins") as? List<*>)?.map { (it as Number).toInt() } ?: List(6) { 0 }
}
