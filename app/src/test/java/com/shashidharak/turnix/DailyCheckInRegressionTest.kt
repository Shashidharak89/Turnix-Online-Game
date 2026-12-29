package com.shashidharak.turnix

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyCheckInRegressionTest {

    @Test
    fun parseDailyCheckInResponseHandlesFirstTimeAndAwardedState() {
        val raw = mapOf(
            "serverTime" to 1_798_390_000_000L,
            "today" to 20816L,
            "credited" to true,
            "awarded" to true,
            "amount" to 1L,
            "cycle" to 1,
            "day" to 20816L,
            "streak" to 1,
            "longest" to 1,
            "loginStreak" to 1,
            "longestLoginStreak" to 1,
        )
        val parsed = parseDailyCheckInResponse(raw, "claimDailyCheckIn")
        assertTrue(parsed.credited)
        assertTrue(parsed.awarded)
        assertEquals(1L, parsed.amount)
        assertEquals(1, parsed.cycle)
        assertEquals(20816L, parsed.day)
        assertEquals(1, parsed.streak)
        assertEquals(1, parsed.loginStreak)
    }

    @Test
    fun parseDailyCheckInResponseHandlesLegacyMissingOptionalFields() {
        val raw = mapOf(
            "serverTime" to 1_798_390_000_000L,
            "today" to 20816L,
            "credited" to false,
            "awarded" to false,
        )
        val parsed = parseDailyCheckInResponse(raw, "getDailyCheckIn")
        assertFalse(parsed.credited)
        assertFalse(parsed.awarded)
        assertEquals(-1L, parsed.day)
        assertEquals(0, parsed.streak)
        assertEquals(0, parsed.loginStreak)
    }

    @Test(expected = IllegalStateException::class)
    fun parseDailyCheckInResponseRejectsMissingServerTime() {
        parseDailyCheckInResponse(mapOf("today" to 20816L), "getDailyCheckIn")
    }

    @Test
    fun sevenDayRewardCycleMatchesSpecificationAndWraps() {
        val rewards = (1..7).map { Checkin.reward(Checkin.cycle(it)) }
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 10), rewards)
        assertEquals(1, Checkin.cycle(8))
        assertEquals(1, Checkin.reward(Checkin.cycle(8)))
    }

    @Test
    fun missedDayResetsStreakWhileConsecutiveDayContinues() {
        val checkin = Checkin(day = 100L, streak = 5, longest = 10)
        assertEquals(5, checkin.effective(101L))
        assertEquals(6, checkin.next(101L))
        assertEquals(0, checkin.effective(102L))
        assertEquals(1, checkin.next(102L))
    }

    @Test
    fun errorClassificationDistinguishesAppCheckTimeoutServerAndOffline() {
        assertTrue(FirebaseDiagnostics.isAppCheckFailure("FAILED_PRECONDITION", "Firebase App Check verification required"))
        assertTrue(FirebaseDiagnostics.isAppCheckFailure("UNAUTHENTICATED", "Invalid App Check token"))
        assertFalse(FirebaseDiagnostics.isAppCheckFailure("UNAUTHENTICATED", "User token expired"))

        val appCheckMsg = FirebaseDiagnostics.messageForCode("FAILED_PRECONDITION", "fallback", "Firebase App Check verification required")
        assertTrue(appCheckMsg.contains("App Check"))

        val timeoutMsg = FirebaseDiagnostics.messageForCode("DEADLINE_EXCEEDED", "fallback")
        assertTrue(timeoutMsg.contains("too long"))

        val serverMsg = FirebaseDiagnostics.messageForCode("INTERNAL", "fallback")
        assertTrue(serverMsg.contains("server error"))

        val unavailMsg = FirebaseDiagnostics.messageForCode("UNAVAILABLE", "fallback")
        assertTrue(unavailMsg.contains("temporarily unreachable"))
    }

    @Test
    fun callableTimeoutExceptionProducesClearRetryMessage() = runBlocking {
        val error = try {
            withOperationDeadline(10L, "getDailyCheckIn") {
                delay(100L)
                emptyMap<String, Any>()
            }
            throw AssertionError("Expected timeout")
        } catch (e: FirebaseOperationTimeoutException) {
            e
        }
        val message = FirebaseDiagnostics.userMessage(error, "fallback")
        assertTrue(message.contains("too long"))
    }

    @Test
    fun appCheckVerificationExceptionIsDistinctFromAuthFailure() {
        val error = FirebaseAppCheckVerificationException("App Check failed", IllegalStateException("403"))
        assertEquals("APP_CHECK_FAILED", FirebaseDiagnostics.errorCode(error))
        val msg = FirebaseDiagnostics.userMessage(error, "fallback")
        assertTrue(msg.contains("App Check") || msg.contains("Play Integrity"))
        assertFalse(msg.contains("Sign in with Google"))
    }

    @Test
    fun checkInUiStateModelsAllRequiredIndependentStates() {
        val states: List<DailyCheckInUiState> = listOf(
            DailyCheckInUiState.Loading,
            DailyCheckInUiState.ReadyToClaim,
            DailyCheckInUiState.AlreadyClaimed,
            DailyCheckInUiState.Claiming,
            DailyCheckInUiState.ClaimedSuccess(amount = 10L, cycle = 7),
            DailyCheckInUiState.Error(message = "Failed", errorCode = "INTERNAL", isOffline = false, canRetryClaim = true),
        )
        assertEquals(6, states.size)
        val err = states.last() as DailyCheckInUiState.Error
        assertFalse(err.isOffline)
        assertTrue(err.canRetryClaim)
    }
}
