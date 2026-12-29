package com.shashidharak.turnix

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull

/** States exposed by the account bootstrap flow. Optional features start after Ready. */
internal enum class AccountStartupState {
    ResolvingAuthentication,
    SignedOut,
    LoadingProfile,
    CreatingProfile,
    Ready,
    RecoverableError,
}

internal class FirebaseOperationTimeoutException(
    val operation: String,
) : Exception("$operation timed out.")

private data class Completed<T>(val value: T)

/** Converts only this operation's timeout into an error; parent/lifecycle cancellation still propagates. */
internal suspend fun <T> withOperationDeadline(
    timeoutMillis: Long,
    operation: String,
    block: suspend () -> T,
): T {
    val result = withTimeoutOrNull(timeoutMillis) { Completed(block()) }
    return result?.value ?: throw FirebaseOperationTimeoutException(operation)
}

internal object TurnixStartupLog {
    fun phase(phase: String, elapsedMillis: Long, outcome: String, errorCode: String? = null) {
        val code = errorCode?.let { " code=$it" }.orEmpty()
        val message = "phase=$phase elapsedMs=$elapsedMillis outcome=$outcome$code"
        if (outcome == "error") Log.w("TurnixStartup", message)
        else Log.i("TurnixStartup", message)
    }
}

/** Exponential, bounded delay for automatic optional reads; explicit user retries bypass it. */
internal class BoundedBackoff(
    private val initialMillis: Long = 15_000,
    private val maximumMillis: Long = 5 * 60_000,
) {
    private var delayMillis = initialMillis
    private var nextAllowedAt = 0L

    fun blocked(nowElapsed: Long): Boolean = nowElapsed < nextAllowedAt
    fun failed(nowElapsed: Long) {
        nextAllowedAt = nowElapsed + delayMillis
        delayMillis = (delayMillis * 2).coerceAtMost(maximumMillis)
    }
    fun succeeded() {
        nextAllowedAt = 0L
        delayMillis = initialMillis
    }
}

/** Small deterministic reducer used by the ViewModel and startup regression tests. */
internal class StartupAuthenticationReducer {
    private var initialized = false
    private var lastUid: String? = null
    val hasResolvedAuthentication: Boolean get() = initialized
    var state: AccountStartupState = AccountStartupState.ResolvingAuthentication
        private set

    /** Returns true for the first callback (including null) and for real identity changes only. */
    fun resolve(uid: String?): Boolean {
        if (initialized && uid == lastUid) return false
        initialized = true
        lastUid = uid
        state = if (uid == null) AccountStartupState.SignedOut else AccountStartupState.LoadingProfile
        return true
    }

    fun creating() { state = AccountStartupState.CreatingProfile }
    fun ready() { state = AccountStartupState.Ready }
    fun recoverableError() { state = AccountStartupState.RecoverableError }
    fun retry(uid: String?) {
        initialized = true
        lastUid = uid
        state = if (uid == null) AccountStartupState.SignedOut else AccountStartupState.LoadingProfile
    }
}
