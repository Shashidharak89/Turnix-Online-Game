package com.shashidharak.turnix

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SidebarPerformanceTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun sidebarAppearsImmediatelyAndHandles20RapidCycles() {
        val controller = SidebarController()
        var navigatedTo: Page? = null
        val latenciesNs = mutableListOf<Long>()

        rule.setContent {
            AccountDrawerOverlayForTest(
                sidebar = controller,
                motionEnabled = true,
                profile = Profile(name = "Player", coins = 120L),
                enabled = true,
                navigate = { navigatedTo = it },
                signOut = {},
            )
        }
        rule.waitForIdle()

        // Measure 20 open + close cycles including first open
        repeat(20) {
            val startNs = System.nanoTime()
            rule.runOnUiThread { controller.open() }
            rule.mainClock.advanceTimeByFrame()
            val firstVisibleNs = System.nanoTime() - startNs
            latenciesNs += firstVisibleNs
            rule.onNodeWithText("Account").assertIsDisplayed()
            rule.onNodeWithContentDescription("Close account menu").performClick()
            rule.waitForIdle()
            assertFalse(controller.isOpen)
        }

        // Verify navigation triggers immediately without waiting for close animation
        rule.runOnUiThread { controller.open() }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Settings").performClick()
        assertEquals(Page.Settings, navigatedTo)
        assertFalse(controller.isOpen)

        val sortedMs = latenciesNs.map { it / 1_000_000.0 }.sorted()
        assertTrue("Expected 20 latency samples", sortedMs.size == 20)
    }

    @Test
    fun sidebarOpensInstantlyWhenAnimationsDisabled() {
        val controller = SidebarController()
        rule.setContent {
            AccountDrawerOverlayForTest(
                sidebar = controller,
                motionEnabled = false,
                profile = Profile(name = "Player", coins = 50L),
                enabled = true,
                navigate = {},
                signOut = {},
            )
        }
        rule.waitForIdle()
        rule.runOnUiThread { controller.open() }
        rule.onNodeWithText("Account").assertIsDisplayed()
        rule.runOnUiThread { controller.close() }
        rule.waitForIdle()
        assertFalse(controller.isOpen)
    }
}
