package com.shashidharak.turnix

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GetTokenResult
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

internal enum class FirebaseGate { SIGN_IN_REQUIRED, TOKEN_UNAVAILABLE, GOOGLE_PROVIDER, APP_CHECK }

internal class FirebaseGateException(
    val gate: FirebaseGate,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Shared ordering contract; optional callable verification never changes the signed-in session. */
internal suspend fun verifyCallableGates(authenticate: suspend () -> Unit, attest: suspend () -> Unit) {
    authenticate()
    attest()
}

/** Bounded Firebase ID-token and App Check checks. A failure never signs out the Firebase user. */
internal object FirebaseAccess {
    private const val TOKEN_TIMEOUT_MS = 10_000L
    private const val REGION = "asia-southeast1"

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

    suspend fun requireAppCheckToken(operation: String = "callable") {
        try {
            // forceRefresh=false reuses a valid token and asks the installed provider to renew an
            // expired token. Avoid a second forced Play Integrity attestation on every failure.
            val token = withOperationDeadline(TOKEN_TIMEOUT_MS, "Firebase App Check token") {
                FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token
            }
            check(token.isNotBlank()) { "Firebase App Check returned an empty token." }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FirebaseDiagnostics.log("AppCheck", operation, "appCheckToken", error,
                authReady = FirebaseAuth.getInstance().currentUser != null,
                region = REGION, stage = "token_generation")
            throw FirebaseGateException(FirebaseGate.APP_CHECK,
                "Firebase App Check token generation failed for this installation.", error)
        }
    }

    suspend fun callable(name: String, data: Map<String, Any> = emptyMap()): Any? {
        var stage = "id_token_validation"
        try {
            verifyCallableGates(
                authenticate = { requireGoogleSession() },
                attest = {
                    stage = "app_check_token"
                    requireAppCheckToken(name)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (stage == "id_token_validation") {
                FirebaseDiagnostics.log("FirebaseAuth", name, "callable", error,
                    authReady = FirebaseAuth.getInstance().currentUser != null,
                    region = REGION, stage = stage)
            }
            throw error
        }
        try {
            return FirebaseFunctions.getInstance(REGION).getHttpsCallable(name)
                .withTimeout(30, TimeUnit.SECONDS).call(data).await().data
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FirebaseDiagnostics.log("CloudFunctions", name, "callable", error,
                authReady = FirebaseAuth.getInstance().currentUser != null,
                region = REGION, stage = "callable_response")
            throw error
        }
    }
}
