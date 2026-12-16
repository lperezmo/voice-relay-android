package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintPillTest {

    private fun shows(
        enabled: Boolean = true, installed: Boolean = true, hidden: Boolean = false, tucked: Boolean = false,
        popups: Boolean = false, locked: Boolean = true,
    ) = PrintPill.shows(enabled, installed, hidden, tucked, popups, locked)

    @Test fun `it shows on the lock screen with the open cluster`() {
        assertTrue(shows())
    }

    @Test fun `it never shows while the phone is unlocked`() {
        assertFalse(shows(locked = false))
    }

    @Test fun `it goes when the cluster tucks away, is hidden or opens a popup`() {
        assertFalse(shows(tucked = true))
        assertFalse(shows(hidden = true))
        assertFalse(shows(popups = true))
    }

    @Test fun `it stays off when turned off in Settings or without Fridge Labels`() {
        assertFalse(shows(enabled = false))
        assertFalse(shows(installed = false))
    }

    @Test fun `the drain runs for two seconds after a print, then the pill takes taps again`() {
        val at = 10_000L
        assertEquals(1f, PrintPill.drainLeft(at, at), 0f)
        assertEquals(0.5f, PrintPill.drainLeft(at + 1000, at), 1e-4f)
        assertTrue(PrintPill.drainLeft(at + PrintPill.LOCKOUT_MS - 1, at) > 0f)
        assertEquals(0f, PrintPill.drainLeft(at + PrintPill.LOCKOUT_MS, at), 0f)
        assertEquals(2000L, PrintPill.LOCKOUT_MS)
    }

    @Test fun `with no print yet, or a clock that went back, there is no drain`() {
        assertEquals(0f, PrintPill.drainLeft(5_000L, 0L), 0f)
        assertEquals(0f, PrintPill.drainLeft(5_000L, 6_000L), 0f)
    }
}
