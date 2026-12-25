package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StuffTest {

    private fun shows(
        enabled: Boolean = true, installed: Boolean = true, hidden: Boolean = false, tucked: Boolean = false,
        popups: Boolean = false, locked: Boolean? = false,
    ) = Stuff.shows(enabled, installed, hidden, tucked, popups, locked)

    @Test fun `it shows with the open cluster, locked or not, but not while an unlock is still settling`() {
        assertTrue(shows(locked = false))
        assertTrue(shows(locked = true))
        assertFalse(shows(locked = null))
    }

    @Test fun `it never shows turned off or without Where Is My Stuff`() {
        for (locked in listOf(true, false)) {
            assertFalse(shows(enabled = false, locked = locked))
            assertFalse(shows(installed = false, locked = locked))
        }
    }

    @Test fun `it goes when the cluster tucks away, is hidden or opens a popup`() {
        for (locked in listOf(true, false)) {
            assertFalse(shows(tucked = true, locked = locked))
            assertFalse(shows(hidden = true, locked = locked))
            assertFalse(shows(popups = true, locked = locked))
        }
    }

    @Test fun `it shows exactly where the Print pill does`() {
        val flags = listOf(true, false)
        for (enabled in flags) for (installed in flags) for (hidden in flags) for (tucked in flags) for (popups in flags) {
            for (locked in listOf(true, false, null)) {
                assertEquals(
                    PrintPill.shows(enabled, installed, hidden, tucked, popups, locked),
                    Stuff.shows(enabled, installed, hidden, tucked, popups, locked),
                )
            }
        }
    }

    @Test fun `a tap opens the camera screen whenever there is one, locked or not`() {
        for (app in listOf(true, false)) for (locked in listOf(true, false)) {
            assertEquals(Stuff.Way.CAMERA, Stuff.way(cameraAnswers = true, appOpens = app, locked = locked))
        }
    }

    @Test fun `an older app without the camera screen is opened itself, but only unlocked`() {
        assertEquals(Stuff.Way.APP, Stuff.way(cameraAnswers = false, appOpens = true, locked = false))
        assertEquals(Stuff.Way.UNLOCK_FIRST, Stuff.way(cameraAnswers = false, appOpens = true, locked = true))
    }

    @Test fun `with nothing to open it says so`() {
        assertEquals(Stuff.Way.NOTHING, Stuff.way(cameraAnswers = false, appOpens = false, locked = false))
        assertEquals(Stuff.Way.NOTHING, Stuff.way(cameraAnswers = false, appOpens = false, locked = true))
    }

    @Test fun `a second tap right after one that opened something does nothing`() {
        assertTrue(Stuff.tapCounts(now = 5000, openedAt = 0))
        assertFalse(Stuff.tapCounts(now = 5000, openedAt = 5000))
        assertFalse(Stuff.tapCounts(now = 5000 + Stuff.REOPEN_GUARD_MS - 1, openedAt = 5000))
        assertTrue(Stuff.tapCounts(now = 5000 + Stuff.REOPEN_GUARD_MS, openedAt = 5000))
        // A clock that started over never locks the pill.
        assertTrue(Stuff.tapCounts(now = 100, openedAt = 5000))
    }

    @Test fun `it asks for the camera screen the way Where Is My Stuff names it`() {
        assertEquals("com.lperezmo.wims", Stuff.PKG)
        assertEquals("com.lperezmo.wims.action.CAPTURE", Stuff.CAPTURE_ACTION)
        assertEquals("com.lperezmo.wims.CaptureActivity", Stuff.CAPTURE_ACTIVITY)
    }

    @Test fun `the pill's word is short and its lines are plain`() {
        assertEquals("Stuff", Stuff.LABEL)
        assertTrue(Stuff.DESCRIPTION.contains("Where Is My Stuff"))
        assertTrue(Stuff.UNLOCK_FIRST.startsWith("Unlock the phone first"))
        assertEquals("Where Is My Stuff did not open", Stuff.NOT_OPENED)
    }
}
