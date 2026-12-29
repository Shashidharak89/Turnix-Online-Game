package com.shashidharak.turnix

import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.database.DatabaseError
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException

/** Structured, privacy-safe Firebase failure diagnostics. Never pass a user ID or token here. */
internal object FirebaseDiagnostics {
    private const val TAG = "TurnixFirebase"
    private val email = Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE)
    private val jwt = Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}(?:\\.[A-Za-z0-9_-]+)?\\b")
    private val apiKey = Regex("\\bAIza[A-Za-z0-9_-]{20,}\\b")
    private val longHex = Regex("\\b[0-9a-fA-F]{24,}\\b")
    private val bearer = Regex("(?i)Bearer\\s+\\S+")

    fun info(service: String, operation: String, stage: String, region: String? = null) {
        val project = runCatching { FirebaseApp.getInstance().options.projectId }.getOrNull() ?: "unavailable"
        val variant = if (BuildConfig.DEBUG) "debug" else "release"
        val location = region?.let { " region=$it" }.orEmpty()
        Log.i(TAG, "service=$service operation=$operation project=$project variant=$variant$location stage=$stage")
    }

    private fun rootCause(error: Throwable): Throwable {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        return causes.firstOrNull { it is FirebaseAppCheckVerificationException }
            ?: causes.firstOrNull { it is FirebaseGateException }
            ?: causes.firstOrNull {
                it is FirebaseFirestoreException || it is FirebaseFunctionsException || it is FirebaseAuthException
            } ?: causes.lastOrNull() ?: error
    }

    internal fun errorCode(error: Any): String {
        val cause = (error as? Throwable)?.let(::rootCause) ?: error
        return when (cause) {
            is FirebaseAppCheckVerificationException -> "APP_CHECK_FAILED"
            is FirebaseGateException -> cause.gate.name
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            is FirebaseAuthException -> cause.errorCode
            is DatabaseError -> cause.code.toString()
            else -> cause.javaClass.simpleName
        }
    }

    fun log(
        service: String,
        operation: String,
        resource: String,
        error: Any,
        authReady: Boolean,
        region: String? = null,
        stage: String? = null,
    ) {
        val cause = (error as? Throwable)?.let(::rootCause) ?: error
        val code = errorCode(cause)
        val raw = when (cause) {
            is DatabaseError -> cause.message
            is Throwable -> cause.message.orEmpty()
            else -> ""
        }
        val safe = raw.replace(bearer, "Bearer [redacted]")
            .replace(jwt, "[redacted-token]")
            .replace(apiKey, "[redacted-key]")
            .replace(email, "[redacted-email]")
            .replace(longHex, "[redacted-id]")
            .replace(Regex("\\s+"), " ")
            .take(240)
        val location = region?.let { " region=$it" }.orEmpty()
        val verificationStage = stage?.let { " stage=$it" }.orEmpty()
        val project = runCatching { FirebaseApp.getInstance().options.projectId }.getOrNull() ?: "unavailable"
        val variant = if (BuildConfig.DEBUG) "debug" else "release"
        Log.w(TAG, "service=$service operation=$operation resource=$resource project=$project variant=$variant$location$verificationStage authReady=$authReady code=$code message=$safe")
    }

    fun userMessage(error: Throwable, fallback: String): String {
        val cause = rootCause(error)
        if (cause is FirebaseAppCheckVerificationException) {
            return if (BuildConfig.DEBUG) {
                "App Check debug token is not authorized in Firebase Console for this debug build. Register the device debug token in Firebase App Check and retry."
            } else {
                "App verification (Play Integrity) failed for this build. Install Turnix from Google Play testing and retry."
            }
        }
        if (cause is FirebaseGateException) return when (cause.gate) {
            FirebaseGate.SIGN_IN_REQUIRED -> "Sign in with Google to continue."
            FirebaseGate.TOKEN_UNAVAILABLE -> "Turnix could not verify your sign-in right now. Your account remains signed in; check your connection and retry."
            FirebaseGate.GOOGLE_PROVIDER -> "This account is not using Google sign-in. Choose a Google account and retry."
        }
        if (cause is FirebaseOperationTimeoutException) {
            return "The server took too long to respond. Tap Retry to try again."
        }
        val code = when (cause) {
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            is FirebaseAuthException -> cause.errorCode
            else -> ""
        }
        return messageForCode(code, fallback, cause.message)
    }

    internal fun isAppCheckFailure(code: String, message: String?): Boolean {
        val normalized = message.orEmpty().lowercase()
        return (code == "FAILED_PRECONDITION" || code == "UNAUTHENTICATED") &&
            (normalized.contains("app check") || normalized.contains("appcheck"))
    }

    internal fun messageForCode(code: String, fallback: String, rawMessage: String? = null): String {
        if (isAppCheckFailure(code, rawMessage)) {
            return "App verification (App Check) rejected this request. Make sure you are using an authorized Turnix build and retry."
        }
        return when (code) {
            "ERROR_USER_NOT_FOUND", "ERROR_INVALID_USER_TOKEN", "ERROR_USER_TOKEN_EXPIRED" ->
                "Your sign-in session expired. Sign in again and retry."
            "UNAUTHENTICATED" -> "Turnix could not verify this server request. Your account remains signed in; check Google sign-in and app verification, then retry."
            "PERMISSION_DENIED" ->
                "Turnix denied access to this data. Confirm you are signed in with the correct Google account and retry."
            "DEADLINE_EXCEEDED" ->
                "The server took too long to respond. Tap Retry to try again."
            "INTERNAL" ->
                "Turnix hit a temporary server error. Tap Retry to try again."
            "UNAVAILABLE" ->
                "Turnix is temporarily unreachable. Check your connection and retry."
            "RESOURCE_EXHAUSTED" -> "Turnix is receiving too many requests. Wait a moment and retry."
            "FAILED_PRECONDITION" -> "This action is not available in the current game or account state."
            else -> fallback
        }
    }
}
