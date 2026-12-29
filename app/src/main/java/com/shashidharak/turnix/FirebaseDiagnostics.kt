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
        return causes.firstOrNull { it is FirebaseGateException } ?: causes.firstOrNull {
            it is FirebaseFirestoreException || it is FirebaseFunctionsException || it is FirebaseAuthException
        } ?: causes.lastOrNull() ?: error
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
        val code = when (cause) {
            is FirebaseGateException -> cause.gate.name
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            is FirebaseAuthException -> cause.errorCode
            is DatabaseError -> cause.code.toString()
            is Throwable -> cause.javaClass.simpleName
            else -> cause.javaClass.simpleName
        }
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
        if (cause is FirebaseGateException) return when (cause.gate) {
            FirebaseGate.SIGN_IN_REQUIRED -> "Sign in with Google to continue."
            FirebaseGate.TOKEN_UNAVAILABLE -> "Turnix could not verify your sign-in right now. Your account remains signed in; check your connection and retry."
            FirebaseGate.GOOGLE_PROVIDER -> "This account is not using Google sign-in. Choose a Google account and retry."
            FirebaseGate.APP_CHECK -> "Turnix could not verify this app request. Your account remains signed in; retry from an authorized build."
        }
        val code = when (cause) {
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            is FirebaseAuthException -> cause.errorCode
            else -> ""
        }
        return messageForCode(code, fallback)
    }

    internal fun messageForCode(code: String, fallback: String): String = when (code) {
            "ERROR_USER_NOT_FOUND", "ERROR_INVALID_USER_TOKEN", "ERROR_USER_TOKEN_EXPIRED" ->
                "Your sign-in session expired. Sign in again and retry."
            "UNAUTHENTICATED" -> "Turnix could not verify this server request. Your account remains signed in; check Google sign-in and app verification, then retry."
            "PERMISSION_DENIED" ->
                "Turnix denied access to this data. Confirm you are signed in with the correct Google account and retry."
            "UNAVAILABLE", "DEADLINE_EXCEEDED", "INTERNAL" ->
                "Turnix is temporarily unreachable. Check your connection and retry."
            "RESOURCE_EXHAUSTED" -> "Turnix is receiving too many requests. Wait a moment and retry."
            "FAILED_PRECONDITION" -> "This action is not available in the current game or account state."
            else -> fallback
        }
}
