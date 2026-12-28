package com.shashidharak.turnix

import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

sealed interface SearchResult {
    data object Idle : SearchResult
    data class Waiting(val expiresAt: Long, val game: GameKind) : SearchResult
    data class Matched(val id: String) : SearchResult
}

class TurnixRepository(private val db: FirebaseFirestore, private val now: () -> Long) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private fun session(uid: String) = db.collection("sessions").document(uid)
    private fun match(id: String) = db.collection("matches").document(id)
    private fun queue(game: GameKind) = db.collection("matchmaking").document(game.queueId)
    private val serverTime get() = FieldValue.serverTimestamp()

    suspend fun ensureProfile(account: FirebaseUser) {
        val claims = account.getIdToken(false).await().claims
        val identity = mapOf(
            "displayName" to (claims["name"] ?: "Player"),
            "email" to (claims["email"] ?: ""),
            "photoUrl" to (claims["picture"] ?: "")
        )
        val ref = user(account.uid)
        db.runTransaction { tx ->
            val profile = tx.get(ref)
            if (!profile.exists()) {
                tx.set(ref, identity + mapOf(
                    "uid" to account.uid, "role" to "user", "coins" to 0, "createdAt" to serverTime
                ))
            } else if (identity.any { (key, value) -> profile.get(key) != value }) {
                tx.update(ref, identity)
            }
        }.await()
    }

    suspend fun join(uid: String, game: GameKind): SearchResult = retryQueueChange { joinOnce(uid, game) }

    private suspend fun joinOnce(uid: String, game: GameKind): SearchResult {
        require(game.online)
        val queue = queue(game)
        val newMatch = db.collection("matches").document()
        val putJoinerFirst = Random.nextBoolean()
        return db.runTransaction { tx ->
            val ownSession = tx.get(session(uid))
            if (ownSession.getString("state") == "matched") {
                val id = requireNotNull(ownSession.getString("matchId"))
                val old = tx.get(match(id))
                if (old.getString("status") == "active") return@runTransaction SearchResult.Matched(id)
                val oldGame = GameKind.fromId(old.getString("gameId"))
                val lastActor = if ((old.getLong("revision") ?: 0) % 2 == 1L) old.getString("xUid")
                    else old.getString("oUid")
                if (old.getString("winnerUid") == uid && (oldGame == GameKind.Battleship ||
                    (oldGame != GameKind.TicTacToe && lastActor != uid)) &&
                    !tx.get(user(uid).collection("coinTransactions").document(id)).exists()) {
                    return@runTransaction SearchResult.Matched(id)
                }
            }
            val priorGame = GameKind.fromId(ownSession.getString("gameId"))
            if (ownSession.getString("state") == "waiting" && priorGame != game) {
                val prior = tx.get(queue(priorGame))
                val expiry = prior.getTimestamp("queuedAt")?.toDate()?.time?.plus(90_000)
                if (prior.getString("uid") == uid && expiry != null && expiry > now()) {
                    return@runTransaction SearchResult.Waiting(expiry, priorGame)
                }
            }
            val waiting = tx.get(queue)
            val opponent = waiting.getString("uid")
            val expiresAt = waiting.getTimestamp("queuedAt")?.toDate()?.time?.plus(90_000)
            val name = requireNotNull(tx.get(user(uid)).getString("displayName"))
            val clock = now()
            if (opponent != null && expiresAt != null && expiresAt > clock) {
                if (opponent == uid) return@runTransaction SearchResult.Waiting(expiresAt, game)
                val x = if (putJoinerFirst) uid else opponent
                val o = if (putJoinerFirst) opponent else uid
                val shared = mapOf(
                    "playerIds" to listOf(x, o),
                    "xUid" to x, "oUid" to o, "names" to mapOf(uid to name, opponent to waiting.getString("name")),
                    "turnUid" to x, "status" to "active", "winnerUid" to null,
                    "revision" to 0, "updatedAt" to serverTime
                )
                val initial = if (game == GameKind.TicTacToe) mapOf(
                    "board" to (0..8).associate { it.toString() to "" }, "lastCell" to ""
                ) else if (game == GameKind.Battleship) mapOf(
                    "gameId" to game.id, "rulesVersion" to game.rulesVersion, "setupAt" to serverTime,
                    "phase" to "setup", "ready" to listOf(false,false), "turnUid" to null,
                    "shotsX" to emptyMap<String,Int>(), "shotsO" to emptyMap<String,Int>(),
                    "hits" to listOf(0,0), "pending" to -1
                ) else {
                    val arena = Arena.initial(game)
                    mapOf("gameId" to game.id, "rulesVersion" to game.rulesVersion,
                        "cells" to arena.cells.indexed(), "stats" to arena.stats, "lastAction" to -1,
                        "recent" to emptyList<Int>())
                }
                tx.set(newMatch, shared + initial)
                val assignment = mapOf("state" to "matched", "matchId" to newMatch.id)
                tx.set(session(uid), assignment)
                tx.set(session(opponent), assignment)
                tx.delete(queue)
                SearchResult.Matched(newMatch.id)
            } else {
                tx.set(queue, mapOf("uid" to uid, "name" to name, "queuedAt" to serverTime))
                tx.set(session(uid), if (game == GameKind.TicTacToe) mapOf("state" to "waiting")
                    else mapOf("state" to "waiting", "gameId" to game.id))
                SearchResult.Waiting(clock + 90_000, game)
            }
        }.await()
    }

    suspend fun searchExpiry(uid: String, game: GameKind): Long? {
        val snapshot = queue(game).get(com.google.firebase.firestore.Source.SERVER).await()
        return snapshot.getTimestamp("queuedAt")?.toDate()?.time?.plus(90_000)
            ?.takeIf { snapshot.getString("uid") == uid }
    }

    suspend fun cancel(uid: String): SearchResult = retryQueueChange { cancelOnce(uid) }

    private suspend fun cancelOnce(uid: String): SearchResult = db.runTransaction { tx ->
        val own = tx.get(session(uid))
        val queue = queue(GameKind.fromId(own.getString("gameId")))
        val waiting = tx.get(queue)
        if (own.getString("state") == "matched") {
            return@runTransaction SearchResult.Matched(requireNotNull(own.getString("matchId")))
        }
        if (own.getString("state") == "waiting") {
            if (waiting.getString("uid") == uid) tx.delete(queue)
            tx.set(session(uid), mapOf("state" to "idle"))
        }
        SearchResult.Idle
    }.await()

    // A concurrent queue commit can cause rules to reject the stale proposal before
    // Firestore reports a transaction conflict. Re-read the slot in a fresh transaction.
    private suspend fun retryQueueChange(block: suspend () -> SearchResult): SearchResult {
        repeat(3) {
            try {
                return block()
            } catch (error: FirebaseFirestoreException) {
                if (error.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw error
                delay(Random.nextLong(40, 140))
            }
        }
        return block()
    }

    private val functions by lazy { FirebaseFunctions.getInstance("us-central1") }

    suspend fun move(id: String, index: Int, revision: Int) {
        val sequence = revision.toLong() + 1
        val result = try {
            functions.getHttpsCallable("submitOnlineMove")
                .withTimeout(35, TimeUnit.SECONDS)
                .call(mapOf("matchId" to id, "sequence" to sequence, "action" to index))
                .await()
        } catch (error: FirebaseFunctionsException) {
            val message = when (error.code) {
                FirebaseFunctionsException.Code.UNAVAILABLE,
                FirebaseFunctionsException.Code.DEADLINE_EXCEEDED ->
                    "Could not confirm the move. Check your connection and try again."
                FirebaseFunctionsException.Code.UNAUTHENTICATED -> "Sign in again to submit a move."
                FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> "Too many requests. Wait a moment and try again."
                FirebaseFunctionsException.Code.NOT_FOUND -> "The match is no longer available."
                FirebaseFunctionsException.Code.FAILED_PRECONDITION,
                FirebaseFunctionsException.Code.INVALID_ARGUMENT,
                FirebaseFunctionsException.Code.PERMISSION_DENIED,
                FirebaseFunctionsException.Code.ABORTED -> "The server rejected the move. Check the board and try again."
                else -> "Turnix could not confirm the move. Try again."
            }
            throw IllegalStateException(message, error)
        }
        val acceptedSequence = ((result.data as? Map<*, *>)?.get("sequence") as? Number)?.toLong()
        check(acceptedSequence != null && acceptedSequence >= sequence) {
            "Turnix returned an unexpected move response. Check the board before retrying."
        }
    }

    private fun credit(tx: com.google.firebase.firestore.Transaction, uid: String, id: String, game: GameKind) {
        val profile = user(uid)
        tx.update(profile, mapOf("coins" to FieldValue.increment(10L), "lastRewardMatchId" to id))
        tx.set(profile.collection("coinTransactions").document(id), mapOf(
            "type" to "online_win", "matchId" to id, "amount" to 10,
            "gameId" to game.id, "createdAt" to serverTime
        ))
    }

    suspend fun battleClaimed(uid: String, id: String): Boolean =
        user(uid).collection("coinTransactions").document(id)
            .get(com.google.firebase.firestore.Source.SERVER).await().exists()

    suspend fun claimBattle(uid: String, id: String, game: GameKind) {
        db.runTransaction { tx ->
            if (!tx.get(user(uid).collection("coinTransactions").document(id)).exists()) credit(tx, uid, id, game)
        }.await()
    }


    suspend fun fleetCells(id: String, uid: String): Set<Int> =
        (match(id).collection("placements").document(uid)
            .get().await().get("cells") as? List<*>).orEmpty().map { (it as Number).toInt() }.toSet()

    suspend fun placeFleet(id: String, uid: String, ships: Fleet) {
        require(ships.valid)
        db.runTransaction { tx ->
            val ref = match(id)
            val state = tx.get(ref)
            val fleet = readFleet(state)
            val side = if (uid == state.getString("xUid")) 0 else 1
            check(state.getString("status") == "active" && fleet.phase == "setup" && !fleet.ready[side])
            val ready = fleet.ready.toMutableList().apply { this[side] = true }
            tx.set(ref.collection("placements").document(uid), mapOf(
                "cells" to ships.ships.flatMap { listOf(it.first,it.second) }
            ))
            tx.update(ref, mapOf("ready" to ready, "phase" to if (ready.all { it }) "shot" else "setup",
                "turnUid" to if (ready.all { it }) state.getString("xUid") else null,
                "revision" to requireNotNull(state.getLong("revision")) + 1, "updatedAt" to serverTime))
        }.await()
    }

    suspend fun leave(id: String, timeout: Boolean) {
        db.runTransaction { tx ->
            val ref = match(id)
            val match = tx.get(ref)
            if (match.getString("status") != "active") return@runTransaction
            val exit = mapOf("status" to if (timeout) "expired" else "abandoned", "turnUid" to null,
                "revision" to requireNotNull(match.getLong("revision")) + 1, "updatedAt" to serverTime)
            tx.update(ref, if (match.getString("gameId") == GameKind.Battleship.id)
                exit + ("phase" to "terminal") else exit)
        }.await()
    }

    private fun List<Int>.indexed() = indices.associate { it.toString() to this[it] }

    companion object {
        fun readFleet(doc: com.google.firebase.firestore.DocumentSnapshot): FleetBattle {
            fun shots(field: String) = (doc.get(field) as? Map<*, *>).orEmpty()
                .map { (it.key as String).toInt() to (it.value as Number).toInt() }.toMap()
            return FleetBattle(doc.getString("phase").orEmpty(),
                (doc.get("ready") as? List<*>).orEmpty().map { it == true },
                shots("shotsX"), shots("shotsO"), doc.getLong("pending")?.toInt() ?: -1)
        }

        fun readArena(doc: com.google.firebase.firestore.DocumentSnapshot): ArenaState {
            val cells = (doc.get("cells") as? Map<*, *>).orEmpty()
            val ordered = (0 until cells.size).map { (cells[it.toString()] as Number).toInt() }
            val stats = (doc.get("stats") as? List<*>).orEmpty().map { (it as Number).toInt() }
            val recent = (doc.get("recent") as? List<*>).orEmpty().map { (it as Number).toInt() }
            val winner = doc.getString("winnerUid")?.let { if (it == doc.getString("xUid")) 1 else 2 } ?: 0
            val line = if (winner > 0 && ordered.size == 30)
                Arena.connectLines.firstOrNull { it.all { c -> ordered[c] == winner } }.orEmpty()
                else emptyList()
            return ArenaState(ordered, stats, doc.getLong("revision")?.toInt() ?: 0, winner,
                doc.getString("status") != "active", line, recent)
        }

        fun readBoard(value: Any?): List<String> {
            val board = value as? Map<*, *> ?: return emptyList()
            return (0..8).map { board[it.toString()] as? String ?: return emptyList() }
        }
    }
}
