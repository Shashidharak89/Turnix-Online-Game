package com.shashidharak.turnix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionSessionStateTest {

    @Test
    fun coldLaunchLogoPlaysOnlyOnce() {
        val session = MotionSessionState()
        assertFalse(session.coldLaunchLogoPlayed)
        session.markColdLaunchLogoPlayed()
        assertTrue(session.coldLaunchLogoPlayed)
    }

    @Test
    fun pageVisitIncrementsOnlyWhenLeavingAndReturning() {
        val session = MotionSessionState()
        assertEquals(1, session.onPageChanged(Page.Login))
        // Repeated recompositions on the same page do not increment visit count.
        assertEquals(1, session.onPageChanged(Page.Login))
        assertEquals(1, session.visitCount(Page.Login))

        assertEquals(1, session.onPageChanged(Page.Home))
        assertEquals(1, session.onPageChanged(Page.Coins))
        assertEquals(1, session.onPageChanged(Page.Coins))

        // Leaving and revisiting increments visit count so entrance animation replays once.
        assertEquals(2, session.onPageChanged(Page.Home))
        assertEquals(2, session.onPageChanged(Page.Coins))
    }

    @Test
    fun oneShotEventsAreDeduplicated() {
        val session = MotionSessionState()
        assertTrue(session.consumeEvent("ttt_win_match1"))
        assertFalse(session.consumeEvent("ttt_win_match1"))
        assertTrue(session.hasPlayed("ttt_win_match1"))
        assertTrue(session.consumeEvent("ttt_win_match2"))
    }

    @Test
    fun settledSnapshotEventsDoNotAnimate() {
        val session = MotionSessionState()
        session.markSettled("history_old_1")
        assertTrue(session.hasPlayed("history_old_1"))
        assertFalse(session.consumeEvent("history_old_1"))
    }

    @Test
    fun playbackModesHaveExpectedValues() {
        val modes = PlaybackMode.entries
        assertTrue(PlaybackMode.STATIC in modes)
        assertTrue(PlaybackMode.ONCE_PER_VISIT in modes)
        assertTrue(PlaybackMode.ON_EVENT in modes)
        assertTrue(PlaybackMode.CONTINUOUS_WHILE_ACTIVE in modes)
    }
}
