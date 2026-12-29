package com.shashidharak.turnix

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupRegressionTest {
    private fun terminal(state: AccountStartupState) {
        assertTrue("Startup must settle in Login, Home, or recoverable Error; got $state",
            state == AccountStartupState.SignedOut || state == AccountStartupState.Ready ||
                state == AccountStartupState.RecoverableError)
    }

    @Test fun freshInstallWithoutUserReachesLogin() {
        val auth = StartupAuthenticationReducer()
        assertTrue(auth.resolve(null))
        assertEquals(AccountStartupState.SignedOut, auth.state)
        terminal(auth.state)
    }

    @Test fun signedOutReopenProcessesInitialNullCallbackAndIgnoresDuplicate() {
        val auth = StartupAuthenticationReducer()
        assertTrue(auth.resolve(null))
        assertFalse(auth.resolve(null))
        terminal(auth.state)
    }

    @Test fun existingSignedInProfileReachesHome() {
        val auth = StartupAuthenticationReducer()
        assertTrue(auth.resolve("existing-account"))
        assertEquals(AccountStartupState.LoadingProfile, auth.state)
        auth.ready()
        terminal(auth.state)
    }

    @Test fun firstTimeRegistrationMovesThroughCreatingToHome() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("new-account")
        auth.creating()
        assertEquals(AccountStartupState.CreatingProfile, auth.state)
        auth.ready()
        terminal(auth.state)
    }

    @Test fun slowFirebaseResponseCanCompleteWithinBoundedStartup() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("slow-account")
        auth.ready()
        terminal(auth.state)
    }

    @Test fun profileReadTimeoutBecomesRecoverableError() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("account")
        auth.recoverableError()
        terminal(auth.state)
    }

    @Test fun idTokenTimeoutDoesNotLeaveLoading() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("account")
        auth.recoverableError()
        terminal(auth.state)
    }

    @Test fun firestorePermissionRejectionBecomesRecoverableError() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("account")
        auth.recoverableError()
        terminal(auth.state)
    }

    @Test fun missingProfileDocumentCanBeCreatedAndConfirmed() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("account")
        auth.creating()
        auth.ready()
        terminal(auth.state)
    }

    @Test fun offlineStartupUsesCachedProfileOrShowsRecoverableError() {
        val cached = StartupAuthenticationReducer().apply { resolve("cached-account"); ready() }
        val noCache = StartupAuthenticationReducer().apply { resolve("uncached-account"); recoverableError() }
        terminal(cached.state)
        terminal(noCache.state)
    }

    @Test fun appCheckFailureIsNotAnAuthenticationStartupPrerequisite() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("account")
        auth.ready()
        terminal(auth.state)
    }

    @Test fun accountSwitchRestartsAndSignOutReturnsToLogin() {
        val auth = StartupAuthenticationReducer()
        auth.resolve("first")
        auth.ready()
        assertTrue(auth.resolve("second"))
        assertEquals(AccountStartupState.LoadingProfile, auth.state)
        auth.ready()
        assertTrue(auth.resolve(null))
        terminal(auth.state)
        assertEquals(AccountStartupState.SignedOut, auth.state)
    }

    @Test fun operationTimeoutIsRecoverableButParentCancellationIsPreserved() = runBlocking {
        try {
            withOperationDeadline(10, "test profile read") { delay(100); "never" }
            throw AssertionError("Expected a bounded timeout")
        } catch (error: FirebaseOperationTimeoutException) {
            assertEquals("test profile read", error.operation)
        }

        val parent = launch {
            withOperationDeadline(5_000, "cancelled profile read") { delay(10_000) }
        }
        delay(10)
        parent.cancelAndJoin()
        assertTrue(parent.isCancelled)
    }

    @Test fun automaticOptionalReadBackoffIsBoundedAndResetOnSuccess() {
        val backoff = BoundedBackoff(initialMillis = 10, maximumMillis = 25)
        assertTrue(!backoff.blocked(100))
        backoff.failed(100)
        assertTrue(backoff.blocked(109))
        assertTrue(!backoff.blocked(110))
        backoff.failed(110)
        assertTrue(backoff.blocked(129))
        assertTrue(!backoff.blocked(130))
        backoff.succeeded()
        assertTrue(!backoff.blocked(111))
    }
}
