package com.shashidharak.turnix

import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

sealed interface SearchResult {
    data object Idle : SearchResult
    data class Waiting(val expiresAt: Long) : SearchResult
    data class Matched(val id: String) : SearchResult
}

class TurnixRepository(private val db: FirebaseFirestore) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private fun session(uid: String) = db.collection("sessions").document(uid)
    private fun match(id: String) = db.collection("matches").document(id)
    private val queue = db.collection("matchmaking").document("ticTacToe")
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

    suspend fun join(uid: String): SearchResult = retryQueueChange { joinOnce(uid) }

    private suspend fun joinOnce(uid: String): SearchResult {
        val newMatch = db.collection("matches").document()
        val putJoinerFirst = Random.nextBoolean()
        return db.runTransaction { tx ->
            val ownSession = tx.get(session(uid))
            if (ownSession.getString("state") == "matched") {
                val id = requireNotNull(ownSession.getString("matchId"))
                if (tx.get(match(id)).getString("status") == "active") {
                    return@runTransaction SearchResult.Matched(id)
                }
            }
            val waiting = tx.get(queue)
            val opponent = waiting.getString("uid")
            val expiresAt = waiting.getTimestamp("queuedAt")?.toDate()?.time?.plus(90_000)
            val name = requireNotNull(tx.get(user(uid)).getString("displayName"))
            val now = System.currentTimeMillis()
            if (opponent != null && expiresAt != null && expiresAt > now) {
                if (opponent == uid) return@runTransaction SearchResult.Waiting(expiresAt)
                val x = if (putJoinerFirst) uid else opponent
                val o = if (putJoinerFirst) opponent else uid
                tx.set(newMatch, mapOf(
                    "playerIds" to listOf(x, o),
                    "xUid" to x, "oUid" to o, "names" to mapOf(uid to name, opponent to waiting.getString("name")),
                    "board" to (0..8).associate { it.toString() to "" },
                    "turnUid" to x, "status" to "active", "winnerUid" to null,
                    "revision" to 0, "lastCell" to "", "updatedAt" to serverTime
                ))
                val assignment = mapOf("state" to "matched", "matchId" to newMatch.id)
                tx.set(session(uid), assignment)
                tx.set(session(opponent), assignment)
                tx.delete(queue)
                SearchResult.Matched(newMatch.id)
            } else {
                tx.set(queue, mapOf("uid" to uid, "name" to name, "queuedAt" to serverTime))
                tx.set(session(uid), mapOf("state" to "waiting"))
                SearchResult.Waiting(now + 90_000)
            }
        }.await()
    }

    suspend fun searchExpiry(uid: String): Long? {
        val snapshot = queue.get(com.google.firebase.firestore.Source.SERVER).await()
        return snapshot.getTimestamp("queuedAt")?.toDate()?.time?.plus(90_000)
            ?.takeIf { snapshot.getString("uid") == uid }
    }

    suspend fun cancel(uid: String): SearchResult = retryQueueChange { cancelOnce(uid) }

    private suspend fun cancelOnce(uid: String): SearchResult = db.runTransaction { tx ->
        val own = tx.get(session(uid))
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

    suspend fun move(uid: String, id: String, index: Int, revision: Int) {
        db.runTransaction { tx ->
            val ref = match(id)
            val match = tx.get(ref)
            check(match.getString("status") == "active" && match.getString("turnUid") == uid &&
                match.getLong("revision")?.toInt() == revision) { "The board has changed." }
            val board = readBoard(match.get("board")).toMutableList()
            check(board.getOrNull(index) == "") { "That square is occupied." }
            val isX = match.getString("xUid") == uid
            board[index] = if (isX) "X" else "O"
            val won = TicTacToe.winner(board) != null
            val status = when {
                won -> "won"
                TicTacToe.done(board) -> "draw"
                else -> "active"
            }
            tx.update(ref, mapOf(
                "board" to board.indices.associate { it.toString() to board[it] },
                "status" to status, "winnerUid" to if (won) uid else null,
                "turnUid" to if (status == "active") match.getString(if (isX) "oUid" else "xUid") else null,
                "revision" to revision + 1, "lastCell" to index.toString(), "updatedAt" to serverTime
            ))
            if (won) {
                val profile = user(uid)
                tx.update(profile, mapOf("coins" to FieldValue.increment(10L), "lastRewardMatchId" to id))
                tx.set(profile.collection("coinTransactions").document(id), mapOf(
                    "type" to "online_win", "matchId" to id, "amount" to 10, "createdAt" to serverTime
                ))
            }
        }.await()
    }

    suspend fun leave(id: String, timeout: Boolean) {
        db.runTransaction { tx ->
            val ref = match(id)
            val match = tx.get(ref)
            if (match.getString("status") != "active") return@runTransaction
            tx.update(ref, mapOf(
                "status" to if (timeout) "expired" else "abandoned", "turnUid" to null,
                "revision" to requireNotNull(match.getLong("revision")) + 1, "updatedAt" to serverTime
            ))
        }.await()
    }

    companion object {
        fun readBoard(value: Any?): List<String> {
            val board = value as? Map<*, *> ?: return emptyList()
            return (0..8).map { board[it.toString()] as? String ?: return emptyList() }
        }
    }
}
