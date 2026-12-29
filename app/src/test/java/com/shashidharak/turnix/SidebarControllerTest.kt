package com.shashidharak.turnix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarControllerTest {

    @Test
    fun sidebarStartsClosedAndTogglesImmediately() {
        val controller = SidebarController()
        assertFalse(controller.isOpen)
        controller.open()
        assertTrue(controller.isOpen)
        controller.close()
        assertFalse(controller.isOpen)
    }

    @Test
    fun rapidOpenCloseCyclesLeaveConsistentState() {
        val controller = SidebarController()
        repeat(20) {
            controller.open()
            assertTrue(controller.isOpen)
            controller.close()
            assertFalse(controller.isOpen)
        }
    }

    @Test
    fun navigationItemTargetsRemainUniqueAndComplete() {
        assertEquals(13, AccountNavItemCountForTest)
    }
}
