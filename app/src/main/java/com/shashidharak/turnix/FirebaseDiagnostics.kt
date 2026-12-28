package com.shashidharak.turnix

import android.util.Log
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

    private fun rootCause(error: Throwable): Throwable {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        return causes.firstOrNull {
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
    ) {
        val cause = (error as? Throwable)?.let(::rootCause) ?: error
        val code = when (cause) {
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
        Log.w(TAG, "service=$service operation=$operation resource=$resource$location authReady=$authReady code=$code message=$safe")
    }

    fun userMessage(error: Throwable, fallback: String): String {
        val cause = rootCause(error)
        val code = when (cause) {
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            is FirebaseAuthException -> cause.errorCode
            else -> ""
        }
        val detail = cause.message.orEmpty()
        if (code == "UNAUTHENTICATED" &&
            (detail.contains("app check", ignoreCase = true) || detail.contains("attestation", ignoreCase = true))) {
            return "Turnix could not verify this app. Install a Play-recognized release or use an authorized test build."
        }
        return when (code) {
            "UNAUTHENTICATED", "ERROR_USER_NOT_FOUND", "ERROR_INVALID_USER_TOKEN" ->
                "Your sign-in session expired. Sign in again and retry."
            "PERMISSION_DENIED" ->
                "Turnix could not authorize this request. Confirm you are signed in with Google and retry."
            "UNAVAILABLE", "DEADLINE_EXCEEDED", "INTERNAL" ->
                "Turnix is temporarily unreachable. Check your connection and retry."
            "RESOURCE_EXHAUSTED" -> "Turnix is receiving too many requests. Wait a moment and retry."
            "FAILED_PRECONDITION" -> "This action is not available in the current game or account state."
            else -> fallback
        }
    }
}
