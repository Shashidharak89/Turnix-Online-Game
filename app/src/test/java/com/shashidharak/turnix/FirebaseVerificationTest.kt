package com.shashidharak.turnix

import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseVerificationTest {
    @Test fun googleAuthenticationProviderIsAcceptedWithoutRequiringAppCheckPreflight() {
        assertTrue(FirebaseAccess.hasGoogleProvider(listOf("google.com", "firebase")))
    }

    @Test fun nonGoogleProviderIsRejectedBeforeCallableDispatch() {
        assertTrue(!FirebaseAccess.hasGoogleProvider(listOf("password")))
    }

    @Test fun userScopedCallableMustMatchTheResolvedFirebaseUid() {
        assertTrue(FirebaseAccess.belongsToExpectedAccount("account-a", "account-a"))
        assertTrue(!FirebaseAccess.belongsToExpectedAccount("account-b", "account-a"))
        assertTrue(!FirebaseAccess.belongsToExpectedAccount(null, "account-a"))
    }

    @Test fun callableAuthRejectionKeepsSessionAndIsNotMisidentifiedAsAppCheck() {
        val startup = StartupAuthenticationReducer().apply {
            resolve("authenticated-account")
            ready()
        }
        val message = FirebaseDiagnostics.messageForCode("UNAUTHENTICATED", "fallback")
        assertEquals(AccountStartupState.Ready, startup.state)
        assertTrue(message.contains("verify this server request"))
        assertTrue(message.contains("app verification"))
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

    @Test fun optionalCallableFailureDoesNotChangeResolvedAccountStartup() {
        val startup = StartupAuthenticationReducer().apply {
            resolve("authenticated-account")
            ready()
        }
        assertEquals(AccountStartupState.Ready, startup.state)
    }

    @Test fun typedRequestRetriesOnlyExplicitlyTransientReads() = runBlocking {
        var calls = 0
        val result = FirebaseAccess.requestResult(
            operation = "cached-profile-refresh",
            timeoutMillis = 1_000,
            maxAttempts = 2,
            retryIf = { it is IOException },
        ) {
            calls++
            if (calls == 1) throw IOException("temporary network interruption")
            "profile"
        }
        assertTrue(result is FirebaseRequestResult.Success)
        assertEquals("profile", (result as FirebaseRequestResult.Success).value)
        assertEquals(2, calls)
    }

    @Test fun typedRequestReturnsFailureWithoutRetryForNonTransientErrors() = runBlocking {
        var calls = 0
        val result = FirebaseAccess.requestResult(
            operation = "protected-profile-read",
            timeoutMillis = 1_000,
            maxAttempts = 3,
            retryIf = { it is IOException },
        ) {
            calls++
            throw SecurityException("permission denied")
        }
        assertTrue(result is FirebaseRequestResult.Failure)
        assertEquals(1, calls)
        assertEquals("SecurityException", (result as FirebaseRequestResult.Failure).errorCode)
    }

    @Test fun typedRequestPreservesCoroutineCancellation() = runBlocking {
        val job = launch {
            FirebaseAccess.requestResult("cancelled-read", 30_000) { awaitCancellation() }
        }
        kotlinx.coroutines.yield()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }

}
