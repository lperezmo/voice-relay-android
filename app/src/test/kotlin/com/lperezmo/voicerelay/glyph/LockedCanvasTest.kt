package com.lperezmo.voicerelay.glyph

import com.lperezmo.voicerelay.glyph.LockedCanvas.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedCanvasTest {

    /** One of every action, and two of the kinds that carry something. */
    private val everyAction = listOf(
        Action.Nothing,
        Action.OpenApp("com.android.settings", "Settings"),
        Action.OpenApp("com.lperezmo.fridgelabels", "Fridge Labels"),
        Action.Url("https://example.com"),
        Action.Url("tel:911"),
        Action.RelayClipboard,
        Action.WakeToggle,
        Action.PrintDateLabel,
        Action.Ask,
        Action.RotateFlip,
        Action.RotateAuto,
    )

    /**
     * What a locked phone may run, written out again here. There is no `else`, so a new action
     * does not compile until someone decides, on purpose, what it does on the lock screen.
     */
    private fun mayRunLocked(action: Action): Boolean = when (action) {
        Action.PrintDateLabel -> true
        Action.Nothing, is Action.OpenApp, is Action.Url, Action.RelayClipboard, Action.WakeToggle,
        Action.Ask, Action.RotateFlip, Action.RotateAuto -> false
    }

    @Test fun `drawing on the lock screen is off by default`() {
        assertFalse(LockedCanvas.DEFAULT_ENABLED)
    }

    @Test fun `the only thing a locked phone may run is a date label`() {
        for (a in everyAction) assertEquals(a.toString(), mayRunLocked(a), LockedCanvas.allowed(a))
        assertEquals(listOf<Action>(Action.PrintDateLabel), everyAction.filter { LockedCanvas.allowed(it) })
    }

    @Test fun `an unlocked phone runs every shape as before and counts nothing`() {
        val canvas = LockedCanvas()
        for (enabled in listOf(false, true)) for (a in everyAction) {
            assertEquals(Decision.Unlocked, canvas.onMatch(enabled, locked = false, action = a))
        }
        assertEquals(0, canvas.used)
    }

    @Test fun `locked, a date label prints and says how many are left`() {
        val canvas = LockedCanvas()
        assertEquals(Decision.Run(4), canvas.onMatch(enabled = true, locked = true, action = Action.PrintDateLabel))
        assertEquals(1, canvas.used)
    }

    @Test fun `locked, every other shape is refused and nothing is counted`() {
        val canvas = LockedCanvas()
        for (a in everyAction.filterNot { it == Action.PrintDateLabel }) {
            assertEquals(a.toString(), Decision.Refuse("Unlock to do that"), canvas.onMatch(enabled = true, locked = true, action = a))
        }
        assertEquals(0, canvas.used)
    }

    @Test fun `locked with the setting off, nothing runs, not even a label`() {
        val canvas = LockedCanvas()
        for (a in everyAction) {
            assertEquals(a.toString(), Decision.Refuse(LockedCanvas.UNLOCK_FIRST), canvas.onMatch(enabled = false, locked = true, action = a))
        }
        assertEquals(0, canvas.used)
    }

    @Test fun `five labels print while locked, then it asks for an unlock`() {
        val canvas = LockedCanvas()
        repeat(5) { i ->
            assertEquals(Decision.Run(4 - i), canvas.onMatch(true, true, Action.PrintDateLabel))
        }
        val full = Decision.Refuse("Unlock your phone to print more labels (5 printed while locked)")
        repeat(3) { assertEquals(full, canvas.onMatch(true, true, Action.PrintDateLabel)) }
        assertEquals(5, canvas.used)
        // the other shapes still get the same answer as before the cap
        assertEquals(Decision.Refuse(LockedCanvas.UNLOCK_FIRST), canvas.onMatch(true, true, Action.WakeToggle))
    }

    @Test fun `unlocking starts the count over`() {
        val canvas = LockedCanvas()
        repeat(5) { canvas.onMatch(true, true, Action.PrintDateLabel) }
        canvas.onUnlock()
        assertEquals(0, canvas.used)
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
    }

    @Test fun `a drawing on an unlocked phone starts the count over too`() {
        // in case the unlock itself went unnoticed (the floating button's service was off)
        val canvas = LockedCanvas()
        repeat(5) { canvas.onMatch(true, true, Action.PrintDateLabel) }
        assertEquals(Decision.Unlocked, canvas.onMatch(true, false, Action.Nothing))
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
    }

    @Test fun `refused shapes do not use up labels`() {
        val canvas = LockedCanvas()
        repeat(20) { canvas.onMatch(true, true, Action.OpenApp("com.android.settings", "Settings")) }
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
    }

    @Test fun `a label that could not print is given back`() {
        val canvas = LockedCanvas()
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
        canvas.refund()
        assertEquals(0, canvas.used)
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
        // giving back more than was taken does not go below zero
        canvas.refund()
        canvas.refund()
        assertEquals(0, canvas.used)
    }

    @Test fun `a give-back from before an unlock leaves the new count alone`() {
        val canvas = LockedCanvas()
        canvas.onMatch(true, true, Action.PrintDateLabel)
        val counted = canvas.epoch
        canvas.onUnlock()
        assertEquals(Decision.Run(4), canvas.onMatch(true, true, Action.PrintDateLabel))
        canvas.refund(counted)
        assertEquals(1, canvas.used)
        canvas.refund(canvas.epoch)
        assertEquals(0, canvas.used)
    }

    @Test fun `seen unlocked, the count starts over in a new epoch`() {
        val canvas = LockedCanvas()
        val before = canvas.epoch
        assertEquals(Decision.Unlocked, canvas.onMatch(true, false, Action.PrintDateLabel))
        assertTrue(canvas.epoch != before)
    }

    @Test fun `the cap can be set`() {
        val canvas = LockedCanvas(maxPrints = 1)
        assertEquals(Decision.Run(0), canvas.onMatch(true, true, Action.PrintDateLabel))
        assertEquals(
            Decision.Refuse("Unlock your phone to print more labels (1 printed while locked)"),
            canvas.onMatch(true, true, Action.PrintDateLabel),
        )
    }

    @Test fun `not knowing whether the phone is locked counts as locked`() {
        assertTrue(LockedCanvas.locked(keyguardLocked = null))
        assertTrue(LockedCanvas.locked(keyguardLocked = true))
        assertFalse(LockedCanvas.locked(keyguardLocked = false))
    }

    @Test fun `the Quick Settings tile never opens the canvas over the lock screen`() {
        // it asks for the unlock first, and the lock screen may still be leaving as the canvas opens
        for (keyguard in listOf(true, false, null)) {
            assertFalse(LockedCanvas.showOverLockScreen(enabled = true, keyguardLocked = keyguard, fromTile = true))
        }
    }

    @Test fun `the canvas shows over the lock screen only with the setting on and the phone locked`() {
        assertTrue(LockedCanvas.showOverLockScreen(enabled = true, keyguardLocked = true))
        // not knowing counts as locked: the canvas then opens in locked mode, where only labels print
        assertTrue(LockedCanvas.showOverLockScreen(enabled = true, keyguardLocked = null))
        assertFalse(LockedCanvas.showOverLockScreen(enabled = true, keyguardLocked = false))
        for (keyguard in listOf(true, false, null)) {
            assertFalse(LockedCanvas.showOverLockScreen(enabled = false, keyguardLocked = keyguard))
        }
    }

    @Test fun `the canvas says what it printed and how many are left`() {
        assertEquals("Printing a date label. 4 more before you must unlock", LockedCanvas.printed(4))
        assertEquals("Printing a date label. 1 more before you must unlock", LockedCanvas.printed(1))
        assertEquals("Printing a date label. Unlock to print more", LockedCanvas.printed(0))
    }

    @Test fun `the setting says in one line that it only prints labels`() {
        assertEquals("Draw on the lock screen", LockedCanvas.SETTING)
        assertEquals(
            "While the phone is locked, a shape can only print a date label: 5 at most until you unlock.",
            LockedCanvas.SETTING_NOTE,
        )
    }

    @Test fun `the count the app shares starts at nothing used`() {
        // the real one: only read here, so tests cannot leave it counted
        assertEquals(LockedCanvas.MAX_PRINTS, LockedCanvas.shared.maxPrints)
        assertEquals(5, LockedCanvas.MAX_PRINTS)
    }
}
