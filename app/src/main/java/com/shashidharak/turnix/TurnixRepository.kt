package com.shashidharak.turnix

import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.tasks.await

sealed interface SearchResult {
    data object Idle : SearchResult
    data class Waiting(val expiresAt: Long, val game: GameKind) : SearchResult
    data class Matched(val id: String) : SearchResult
}

class TurnixRepository(private val db: FirebaseFirestore) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private val serverTime get() = FieldValue.serverTimestamp()

    suspend fun ensureProfile(account: FirebaseUser) {
        val claims = account.getIdToken(false).await().claims
        val identity = mapOf(
            "displayName" to (claims["name"] ?: "Player"),
            "email" to (claims["email"] ?: ""),
            "photoUrl" to (claims["picture"] ?: "")
        )
        val ref = user(account.uid)
        val cached = try { ref.get(com.google.firebase.firestore.Source.CACHE).await() }
            catch (error: FirebaseFirestoreException) {
                if (error.code != FirebaseFirestoreException.Code.UNAVAILABLE) throw error
                null
            }
        if (cached?.exists() == true && identity.all { (key, value) -> cached.get(key) == value }) return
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

    private suspend fun call(name: String, data: Map<String, Any> = emptyMap()): Map<*, *> = try {
        functions.getHttpsCallable(name).withTimeout(35, TimeUnit.SECONDS)
            .call(data).await().data as? Map<*, *> ?: error("Invalid server response.")
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (error: Exception) {
        FirebaseDiagnostics.log("Functions", name, "callable", error,
            authReady = FirebaseAuth.getInstance().currentUser != null, region = "asia-southeast1")
        throw error
    }

    suspend fun join(game: GameKind): SearchResult = searchResult(
        call("createOnlineMatch", mapOf("game" to game.id)), game
    )

    suspend fun cancel(): SearchResult = searchResult(call("cancelOnlineSearch"), GameKind.TicTacToe)

    private fun searchResult(data: Map<*, *>, game: GameKind): SearchResult = when (data["state"]) {
        "matched" -> SearchResult.Matched(data["matchId"] as String)
        "waiting" -> SearchResult.Waiting((data["expiresAt"] as Number).toLong(), game)
        else -> SearchResult.Idle
    }

    private val functions by lazy { FirebaseFunctions.getInstance("asia-southeast1") }

    suspend fun move(id: String, index: Int, revision: Int) {
        val sequence = revision.toLong() + 1
        val result = try {
            functions.getHttpsCallable("submitOnlineMove")
                .withTimeout(35, TimeUnit.SECONDS)
                .call(mapOf("matchId" to id, "sequence" to sequence, "action" to index))
                .await()
        } catch (error: FirebaseFunctionsException) {
            FirebaseDiagnostics.log("Functions", "submitOnlineMove", "callable", error,
                authReady = FirebaseAuth.getInstance().currentUser != null, region = "asia-southeast1")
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

    suspend fun fleetCells(id: String, uid: String): Set<Int> =
        (db.collection("onlineFleets").document(id).collection("players").document(uid)
            .get().await().get("cells") as? List<*>).orEmpty().map { (it as Number).toInt() }.toSet()

    suspend fun placeFleet(id: String, ships: Fleet) {
        require(ships.valid)
        call("placeOnlineFleet", mapOf("matchId" to id, "cells" to ships.ships.flatMap { listOf(it.first, it.second) }))
    }

    suspend fun leave(id: String, timeout: Boolean) {
        call("leaveOnlineMatch", mapOf("matchId" to id, "timeout" to timeout))
    }
}
