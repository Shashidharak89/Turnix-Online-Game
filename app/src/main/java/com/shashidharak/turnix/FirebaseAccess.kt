package com.shashidharak.turnix

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GetTokenResult
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

internal class FirebaseAppCheckVerificationException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal enum class FirebaseGate { SIGN_IN_REQUIRED, TOKEN_UNAVAILABLE, GOOGLE_PROVIDER }

internal class FirebaseGateException(
    val gate: FirebaseGate,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal sealed interface FirebaseRequestResult<out T> {
    data class Success<T>(val value: T) : FirebaseRequestResult<T>
    data class Failure(
        val operation: String,
        val errorCode: String,
        val cause: Throwable,
        val retryable: Boolean,
    ) : FirebaseRequestResult<Nothing>
}

/** Shared ordering contract; optional callable verification never changes the signed-in session. */
/** Bounded profile ID-token checks; callable Auth and App Check tokens are SDK-managed. */
internal object FirebaseAccess {
    private const val TOKEN_TIMEOUT_MS = 10_000L
    private const val REGION = "asia-southeast1"

    internal fun hasGoogleProvider(providerIds: Iterable<String>): Boolean = providerIds.any { it == "google.com" }
    internal fun belongsToExpectedAccount(currentUid: String?, expectedUid: String?): Boolean =
        currentUid != null && (expectedUid == null || currentUid == expectedUid)

    internal fun hasNetworkConnection(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching true
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** Bounded request helper. Retries are opt-in and must be restricted to idempotent reads. */
    internal suspend fun <T> requestResult(
        operation: String,
        timeoutMillis: Long,
        maxAttempts: Int = 1,
        retryIf: (Throwable) -> Boolean = { false },
        request: suspend () -> T,
    ): FirebaseRequestResult<T> {
        require(maxAttempts in 1..3)
        var attempt = 0
        while (true) {
            try {
                return FirebaseRequestResult.Success(
                    withOperationDeadline(timeoutMillis, operation, request)
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                attempt++
                val retryable = retryIf(error)
                if (retryable && attempt < maxAttempts) {
                    delay((200L shl (attempt - 1)).coerceAtMost(1_000L))
                    continue
                }
                return FirebaseRequestResult.Failure(
                    operation, FirebaseDiagnostics.errorCode(error), error, retryable,
                )
            }
        }
    }

    suspend fun requireGoogleSession(user: FirebaseUser = FirebaseAuth.getInstance().currentUser
        ?: throw FirebaseGateException(FirebaseGate.SIGN_IN_REQUIRED, "Firebase sign-in is required.")): GetTokenResult {
        var result = try {
            withOperationDeadline(TOKEN_TIMEOUT_MS, "Firebase ID token") { user.getIdToken(false).await() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error is FirebaseAuthException && error.errorCode in setOf(
                    "ERROR_INVALID_USER_TOKEN", "ERROR_USER_TOKEN_EXPIRED")) {
                try {
                    withOperationDeadline(TOKEN_TIMEOUT_MS, "Firebase ID token refresh") { user.getIdToken(true).await() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (refreshError: Exception) {
                    throw FirebaseGateException(FirebaseGate.TOKEN_UNAVAILABLE,
                        "Firebase could not refresh the sign-in token.", refreshError)
                }
            } else {
                throw FirebaseGateException(FirebaseGate.TOKEN_UNAVAILABLE,
                    "Firebase sign-in could not be verified right now.", error)
            }
        }
        var token = result.token
        if (token.isNullOrBlank()) {
            val refreshed = try {
                withOperationDeadline(TOKEN_TIMEOUT_MS, "Firebase ID token refresh") { user.getIdToken(true).await() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                throw FirebaseGateException(FirebaseGate.TOKEN_UNAVAILABLE,
                    "Firebase did not provide an ID token.", error)
            }
            result = refreshed
            token = refreshed.token
        }
        if (token.isNullOrBlank()) {
            throw FirebaseGateException(FirebaseGate.TOKEN_UNAVAILABLE, "Firebase did not provide an ID token.")
        }
        val firebaseClaims = result.claims["firebase"] as? Map<*, *>
        val provider = firebaseClaims?.get("sign_in_provider") as? String
        if (provider != "google.com") {
            throw FirebaseGateException(FirebaseGate.GOOGLE_PROVIDER,
                "This Firebase session is not signed in with Google.")
        }
        return result
    }

    suspend fun callable(
        name: String,
        data: Map<String, Any> = emptyMap(),
        expectedUid: String? = null,
        retrySafe: Boolean = false,
        timeoutMillis: Long = 30_000L,
    ): Any? {
        val callable = FirebaseFunctions.getInstance(REGION).getHttpsCallable(name)
            .withTimeout(timeoutMillis.coerceAtLeast(5_000L), TimeUnit.MILLISECONDS)
        val attempts = if (retrySafe) 2 else 1
        val deadlineMs = timeoutMillis.coerceAtLeast(5_000L) + 2_000L
        repeat(attempts) { index ->
            val user = FirebaseAuth.getInstance().currentUser
            if (user == null) throw FirebaseGateException(
                FirebaseGate.SIGN_IN_REQUIRED, "Firebase sign-in is required.")
            if (!belongsToExpectedAccount(user.uid, expectedUid)) throw FirebaseGateException(
                FirebaseGate.SIGN_IN_REQUIRED, "The signed-in account changed before this request.")
            if (!hasGoogleProvider(user.providerData.map { it.providerId })) throw FirebaseGateException(
                FirebaseGate.GOOGLE_PROVIDER, "Google sign-in is required.")
            try {
                val response = withOperationDeadline(deadlineMs, name) {
                    callable.call(data).await().data
                }
                if (!belongsToExpectedAccount(FirebaseAuth.getInstance().currentUser?.uid, expectedUid)) {
                    throw FirebaseGateException(FirebaseGate.SIGN_IN_REQUIRED,
                        "The signed-in account changed while this request was running.")
                }
                return response
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error is FirebaseFunctionsException && error.code == FirebaseFunctionsException.Code.UNAUTHENTICATED) {
                    val appCheckDiagnosis = diagnoseAppCheckAvailability()
                    if (appCheckDiagnosis != null) {
                        FirebaseDiagnostics.log("AppCheck", name, "token_check", appCheckDiagnosis,
                            authReady = FirebaseAuth.getInstance().currentUser != null,
                            region = REGION, stage = "post_401_app_check_probe")
                        throw FirebaseAppCheckVerificationException(
                            "Firebase App Check verification failed (${appCheckDiagnosis.javaClass.simpleName}).",
                            appCheckDiagnosis,
                        )
                    }
                }
                FirebaseDiagnostics.log("CloudFunctions", name, "callable", error,
                    authReady = FirebaseAuth.getInstance().currentUser != null,
                    region = REGION, stage = "sdk_managed_auth_app_check_callable_response")
                val retryable = error is FirebaseFunctionsException &&
                    error.code in setOf(
                        FirebaseFunctionsException.Code.UNAVAILABLE,
                        FirebaseFunctionsException.Code.DEADLINE_EXCEEDED,
                    )
                if (!retrySafe || !retryable || index == attempts - 1) throw error
                delay(250L)
            }
        }
        error("Callable retry loop ended without a response.")
    }

    /**
     * Best-effort post-401 diagnostic probe. Never logs the token value and never blocks or
     * bypasses callable execution. Returns the failure throwable if App Check cannot mint a token.
     */
    private suspend fun diagnoseAppCheckAvailability(): Throwable? = try {
        val result = withOperationDeadline(5_000L, "App Check diagnostic probe") {
            FirebaseAppCheck.getInstance().getAppCheckToken(false).await()
        }
        if (result.token.isBlank()) IllegalStateException("App Check returned an empty token.") else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        error
    }
}
