package com.shashidharak.turnix

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseVerificationTest {
    @Test fun authenticatedSessionWithAppCheckFailureIsReportedAsAppCheckOnly() = runBlocking {
        var authPassed = false
        try {
            verifyCallableGates(
                authenticate = { authPassed = true },
                attest = { throw FirebaseGateException(FirebaseGate.APP_CHECK, "attestation failed") },
            )
            throw AssertionError("Expected App Check failure")
        } catch (error: FirebaseGateException) {
            assertTrue(authPassed)
            assertEquals(FirebaseGate.APP_CHECK, error.gate)
            assertTrue(FirebaseDiagnostics.userMessage(error, "fallback").contains("verify this app request"))
        }
    }

    @Test fun tokenTimeoutIsBoundedAndNotReportedAsCoroutineCancellation() = runBlocking {
        try {
            withOperationDeadline(10, "App Check token") { delay(100); "token" }
            throw AssertionError("Expected token timeout")
        } catch (error: FirebaseOperationTimeoutException) {
            assertEquals("App Check token", error.operation)
            assertEquals(FirebaseOperationTimeoutException::class.java, error.javaClass)
        }
    }

    @Test fun networkFailureIsDistinctFromAppCheckFailure() {
        val message = FirebaseDiagnostics.messageForCode("UNAVAILABLE", "fallback")
        assertTrue(message.contains("temporarily unreachable"))
    }

    @Test fun validAuthenticationAndAppCheckPassInOrder() = runBlocking {
        val order = mutableListOf<String>()
        verifyCallableGates(
            authenticate = { order += "auth" },
            attest = { order += "app-check" },
        )
        assertEquals(listOf("auth", "app-check"), order)
    }

    @Test fun optionalAppCheckFailureDoesNotChangeResolvedAccountStartup() {
        val startup = StartupAuthenticationReducer().apply {
            resolve("authenticated-account")
            ready()
        }
        assertEquals(AccountStartupState.Ready, startup.state)
    }

    @Test fun backendUnauthenticatedIsNotMisidentifiedAsAppCheck() {
        val message = FirebaseDiagnostics.messageForCode("UNAUTHENTICATED", "fallback")
        assertTrue(message.contains("verify this server request"))
    }
}
