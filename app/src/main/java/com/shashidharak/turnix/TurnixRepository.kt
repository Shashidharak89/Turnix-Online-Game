package com.shashidharak.turnix

import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.tasks.await

sealed interface SearchResult {
    data object Idle : SearchResult
    data class Waiting(val expiresAt: Long, val game: GameKind) : SearchResult
    data class Matched(val id: String) : SearchResult
}

class TurnixRepository(private val db: FirebaseFirestore) {
    private fun user(uid: String) = db.collection("users").document(uid)
    private val serverTime get() = FieldValue.serverTimestamp()

    /** Returns the concrete cached/server snapshot so startup never relies on a later listener tick. */
    suspend fun ensureProfile(
        account: FirebaseUser,
        onCreating: () -> Unit = {},
    ): DocumentSnapshot {
        val ref = user(account.uid)
        val cached = try {
            withOperationDeadline(1_500, "Cached profile read") { ref.get(Source.CACHE).await() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        // An authorized cached profile is enough to open Home offline. The listener refreshes it later.
        if (cached?.exists() == true) return cached

        val serverResult = FirebaseAccess.requestResult(
            operation = "Profile server read",
            timeoutMillis = 7_000,
            maxAttempts = 2,
            retryIf = { error -> error is FirebaseFirestoreException && error.code in setOf(
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            ) },
        ) {
            ref.get(Source.SERVER).await()
        }
        val server = when (serverResult) {
            is FirebaseRequestResult.Success -> serverResult.value
            is FirebaseRequestResult.Failure -> throw serverResult.cause
        }
        if (server.exists()) return server

        onCreating()
        val identity = identity(FirebaseAccess.requireGoogleSession(account).claims)
        withOperationDeadline(8_000, "Profile creation") {
            db.runTransaction { tx ->
                val profile = tx.get(ref)
                if (!profile.exists()) {
                    tx.set(ref, identity + mapOf(
                        "uid" to account.uid, "role" to "user", "coins" to 0, "createdAt" to serverTime
                    ))
                }
            }.await()
        }
        val confirmed = withOperationDeadline(5_000, "Created profile confirmation") {
            ref.get(Source.SERVER).await()
        }
        if (!confirmed.exists()) {
            throw IllegalStateException("Turnix could not confirm the account profile after creation.")
        }
        return confirmed
    }

    suspend fun syncProfileIdentity(account: FirebaseUser) {
        val identity = identity(FirebaseAccess.requireGoogleSession(account).claims)
        val ref = user(account.uid)
        withOperationDeadline(12_000, "Profile identity sync") {
            db.runTransaction { tx ->
                val profile = tx.get(ref)
                if (profile.exists() && identity.any { (key, value) -> profile.get(key) != value }) tx.update(ref, identity)
            }.await()
        }
    }

    private fun identity(claims: Map<String, Any>): Map<String, Any> = mapOf(
        "displayName" to (claims["name"] as? String ?: "Player"),
        "email" to (claims["email"] as? String ?: ""),
        "photoUrl" to (claims["picture"] as? String ?: "")
    )

    private suspend fun call(name: String, data: Map<String, Any> = emptyMap()): Map<*, *> = try {
        FirebaseAccess.callable(name, data) as? Map<*, *> ?: error("Invalid server response.")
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

    suspend fun move(id: String, index: Int, revision: Int) {
        val sequence = revision.toLong() + 1
        val result = try {
            FirebaseAccess.callable("submitOnlineMove", mapOf("matchId" to id, "sequence" to sequence, "action" to index))
        } catch (error: FirebaseFunctionsException) {
            FirebaseDiagnostics.log("Functions", "submitOnlineMove", "callable", error,
                authReady = FirebaseAuth.getInstance().currentUser != null, region = "asia-southeast1")
            val message = when (error.code) {
                FirebaseFunctionsException.Code.UNAVAILABLE,
                FirebaseFunctionsException.Code.DEADLINE_EXCEEDED ->
                    "Could not confirm the move. Check your connection and try again."
                FirebaseFunctionsException.Code.UNAUTHENTICATED -> "Turnix could not verify this request. Your account remains signed in; check app verification and retry."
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
        val acceptedSequence = ((result as? Map<*, *>)?.get("sequence") as? Number)?.toLong()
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
