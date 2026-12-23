package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.lperezmo.voicerelay.glyph.LockedCanvas
import org.junit.Test

class PrintPillTest {

    private fun shows(
        enabled: Boolean = true, installed: Boolean = true, hidden: Boolean = false, tucked: Boolean = false,
        popups: Boolean = false, locked: Boolean? = true,
    ) = PrintPill.shows(enabled, installed, hidden, tucked, popups, locked)

    @Test fun `it shows on the lock screen with the open cluster`() {
        assertTrue(shows())
    }

    @Test fun `it shows unlocked too, but not while an unlock is still settling`() {
        assertTrue(shows(locked = false))
        assertFalse(shows(locked = null))
        assertFalse(shows(locked = false, tucked = true))
        assertFalse(shows(locked = false, hidden = true))
        assertFalse(shows(locked = false, popups = true))
        assertFalse(shows(locked = false, enabled = false))
        assertFalse(shows(locked = false, installed = false))
    }

    @Test fun `the lock reads locked, unlocked, or in between just after an unlock`() {
        assertEquals(true, PrintPill.lock(keyguardLocked = true, unlockSeen = false))
        assertEquals(null, PrintPill.lock(keyguardLocked = true, unlockSeen = true))
        assertEquals(false, PrintPill.lock(keyguardLocked = false, unlockSeen = false))
        assertEquals(false, PrintPill.lock(keyguardLocked = false, unlockSeen = true))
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

    // --- the track's stops ---

    @Test fun `Date is always offered, Snap and Many only with a key, the camera allowed and a camera`() {
        assertEquals(listOf(PrintStop.DATE, PrintStop.SNAP, PrintStop.MANY), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = true))
        assertEquals(listOf(PrintStop.DATE), PrintStops.available(anthropicKey = false, cameraAllowed = true, hasCamera = true))
        assertEquals(listOf(PrintStop.DATE), PrintStops.available(anthropicKey = true, cameraAllowed = false, hasCamera = true))
        assertEquals(listOf(PrintStop.DATE), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = false))
        assertEquals(listOf(PrintStop.DATE), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = true, snapsLeft = false))
    }

    @Test fun `photos sent to Claude are capped until an unlock, printed or not`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        repeat(PrintGate.MAX_SNAPS) {
            assertTrue(gate.snapsLeft())
            gate.countSnap()
        }
        assertFalse(gate.snapsLeft())
        allowance.onUnlock()
        assertTrue(gate.snapsLeft())
        gate.countSnap()
        assertTrue(gate.snapsLeft())
    }

    @Test fun `with the lock screen's labels used up only Many is left, which prints after an unlock`() {
        assertEquals(listOf(PrintStop.MANY), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = true, spent = true))
        assertEquals(emptyList<PrintStop>(), PrintStops.available(anthropicKey = false, cameraAllowed = true, hasCamera = true, spent = true))
        assertEquals(emptyList<PrintStop>(), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = true, snapsLeft = false, spent = true))
    }

    @Test fun `three stops fit the track, spread evenly, and a screen reader hears them all`() {
        val three = TrackStops.target(3)
        assertEquals(3, three.count)
        assertEquals(31f, three.xDp(0), 0f)
        assertEquals(131f, three.xDp(1), 0f)
        assertEquals(231f, three.xDp(2), 0f)
        assertEquals(0, three.at(0f))
        assertEquals(1, three.at(131f))
        assertEquals(2, three.at(262f))
        assertEquals(
            "Print a label. Hold, dip down, slide to Date, Snap or Many, then rise.",
            PrintStops.trackDescription(PrintStop.entries),
        )
        assertEquals("Print a label. Hold, dip down, slide to Date or Snap, then rise.", PrintStops.trackDescription(listOf(PrintStop.DATE, PrintStop.SNAP)))
        assertEquals("Print a date label. Hold, dip down, then rise.", PrintStops.trackDescription(listOf(PrintStop.DATE)))
    }

    @Test fun `the stops read Date, Snap and Many, and a one-stop track sits in the middle`() {
        assertEquals(listOf("Date", "Snap", "Many"), PrintStop.entries.map { it.label })
        val one = TrackStops.target(1)
        assertEquals(1, one.count)
        assertEquals(0, one.at(0f))
        assertEquals(0, one.at(262f))
    }

    // --- prints counted against the lock screen's allowance ---

    private fun go(gate: PrintGate, now: Long): PrintGate.Start.Go {
        val start = gate.start(now)
        assertTrue(start.toString(), start is PrintGate.Start.Go)
        return start as PrintGate.Start.Go
    }

    @Test fun `each print counts against the shared allowance until it is spent`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        for (left in 4 downTo 0) {
            val g = go(gate, 1_000L)
            assertEquals(left, g.remaining)
            gate.finish(g.ticket, went = true)
        }
        assertTrue(gate.spent)
        val refused = gate.start(2_000L)
        assertEquals(PrintGate.Start.Refuse(LockedCanvas.capMessage()), refused)
    }

    @Test fun `a print that does not go out is given back, from either stop`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val g = go(gate, 1_000L)
        assertEquals(1, allowance.used)
        gate.finish(g.ticket, went = false)
        assertEquals(0, allowance.used)
        assertFalse(gate.spent)
    }

    @Test fun `a print kept for the printer or still printing stays counted`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val g = go(gate, 1_000L)
        gate.finish(g.ticket, went = LabelOutcome.Held(auto = true, reason = "Printer not found").went)
        val k = go(gate, 1_500L)
        gate.finish(k.ticket, went = LabelOutcome.Held(auto = false, reason = "The printer's lid is open").went)
        assertEquals(2, allowance.used)
        val h = go(gate, 2_000L)
        gate.finish(h.ticket, went = LabelOutcome.Pending.went)
        assertEquals(3, allowance.used)
    }

    @Test fun `one print at a time, and a second finish changes nothing`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val g = go(gate, 1_000L)
        assertTrue(gate.busy(1_500L))
        assertEquals(PrintGate.Start.Busy, gate.start(1_500L))
        assertEquals(1, allowance.used)
        gate.finish(g.ticket, went = false)
        gate.finish(g.ticket, went = false)
        assertEquals(0, allowance.used)
        assertFalse(gate.busy(1_600L))
    }

    @Test fun `a print that never ends stops holding up the next one, and its late end is ignored`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val stale = go(gate, 1_000L)
        val later = 1_000L + PrintGate.STALE_MS
        assertFalse(gate.busy(later))
        val next = go(gate, later)
        assertEquals(2, allowance.used)
        gate.finish(stale.ticket, went = false)
        assertEquals(2, allowance.used)
        assertTrue(gate.busy(later + 1))
        gate.finish(next.ticket, went = false)
        assertEquals(1, allowance.used)
    }

    @Test fun `a print that fails after an unlock gives nothing back from the next locked count`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val g = go(gate, 1_000L)
        allowance.onUnlock()
        // Locked again, and the canvas prints one meanwhile.
        allowance.onMatch(enabled = true, locked = true, action = com.lperezmo.voicerelay.glyph.Action.PrintDateLabel)
        assertEquals(1, allowance.used)
        gate.finish(g.ticket, went = false)
        assertEquals(1, allowance.used)
        assertFalse(gate.busy(1_001L))
    }

// --- Snap keeps shooting: each shot counts ---

    private fun openSnap(gate: PrintGate, now: Long): Int {
        val start = gate.openSnap(now)
        assertTrue(start.toString(), start is PrintGate.Start.Go)
        return (start as PrintGate.Start.Go).ticket
    }

    private fun shot(gate: PrintGate, ticket: Int, now: Long): PrintGate.Shot.Go {
        val s = gate.shoot(ticket, now)
        assertTrue(s.toString(), s is PrintGate.Shot.Go)
        return s as PrintGate.Shot.Go
    }

    @Test fun `opening the viewfinder counts nothing, and each shot counts one label and one photo`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        assertEquals(0, allowance.used)
        assertEquals(LockedCanvas.MAX_PRINTS, gate.shotsLeft())
        val first = shot(gate, t, 1_100L)
        assertEquals(4, first.remaining)
        val second = shot(gate, t, 1_200L)
        assertEquals(3, second.remaining)
        assertEquals(2, allowance.used)
        assertEquals(3, gate.shotsLeft())
    }

    @Test fun `once the labels are used up the shutter is refused with Unlock to print more`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        repeat(LockedCanvas.MAX_PRINTS) { shot(gate, t, 1_000L + it) }
        assertEquals(0, gate.shotsLeft())
        assertEquals(PrintGate.Shot.Refuse(PrintStops.UNLOCK_FOR_MORE), gate.shoot(t, 2_000L))
        assertTrue(gate.spent)
    }

    @Test fun `a shot that printed nothing gives its label back, but its photo stays counted`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        // Ten photos of nothing: every label comes back, and then the photos run out.
        repeat(PrintGate.MAX_SNAPS) {
            val s = shot(gate, t, 1_000L + it)
            gate.shotEnded(s, went = false, photoSent = true, now = 1_000L + it)
        }
        assertEquals(0, allowance.used)
        assertFalse(gate.snapsLeft())
        assertEquals(0, gate.shotsLeft())
        assertEquals(PrintGate.Shot.Refuse(PrintStops.UNLOCK_FOR_MORE), gate.shoot(t, 3_000L))
    }

    @Test fun `a photo that did not come out gives back its label and its photo`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        val s = shot(gate, t, 1_100L)
        gate.shotEnded(s, went = false, photoSent = false, now = 1_200L)
        assertEquals(0, allowance.used)
        assertEquals(LockedCanvas.MAX_PRINTS, gate.shotsLeft())
        repeat(PrintGate.MAX_SNAPS) { gate.countSnap() }
        assertFalse(gate.snapsLeft())
    }

    @Test fun `a label kept or printed stays counted`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        gate.shotEnded(shot(gate, t, 1_100L), went = LabelOutcome.Printed.went, photoSent = true, now = 1_200L)
        gate.shotEnded(shot(gate, t, 1_300L), went = LabelOutcome.Held(true, "Printer not found").went, photoSent = true, now = 1_400L)
        assertEquals(2, allowance.used)
    }

    @Test fun `the gate is busy while the viewfinder is open and while its labels are on their way`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        assertTrue(gate.busy(1_500L))
        assertEquals(PrintGate.Start.Busy, gate.start(1_500L))
        assertEquals(PrintGate.Start.Busy, gate.openSnap(1_500L))
        val s = shot(gate, t, 2_000L)
        gate.closeSnap(t, 2_100L)
        assertTrue(gate.busy(2_200L))
        gate.shotEnded(s, went = true, photoSent = true, now = 2_300L)
        assertFalse(gate.busy(2_400L))
        assertTrue(gate.start(2_500L) is PrintGate.Start.Go)
    }

    @Test fun `a closed or unknown viewfinder takes no shot, and a Date finish does not close Snap`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        assertEquals(PrintGate.Shot.Refuse(PrintStops.SNAP_CLOSED), gate.shoot(t + 1, 1_100L))
        gate.finish(t, went = false)
        assertTrue(gate.shoot(t, 1_200L) is PrintGate.Shot.Go)
        gate.closeSnap(t, 1_300L)
        assertEquals(PrintGate.Shot.Refuse(PrintStops.SNAP_CLOSED), gate.shoot(t, 1_400L))
        assertEquals(1, allowance.used)
    }

    @Test fun `a viewfinder left without a word stops holding up the next print after a while`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        shot(gate, t, 2_000L)
        assertTrue(gate.busy(2_000L + PrintGate.STALE_MS - 1))
        assertFalse(gate.busy(2_000L + PrintGate.STALE_MS))
    }

    @Test fun `Snap does not open with no labels or no photos left`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        repeat(PrintGate.MAX_SNAPS) { gate.countSnap() }
        assertEquals(PrintGate.Start.Refuse(PrintStops.UNLOCK_FOR_MORE), gate.openSnap(1_000L))
        allowance.onUnlock()
        repeat(LockedCanvas.MAX_PRINTS) { allowance.onMatch(true, true, com.lperezmo.voicerelay.glyph.Action.PrintDateLabel) }
        assertEquals(PrintGate.Start.Refuse(LockedCanvas.capMessage()), gate.openSnap(2_000L))
    }

    @Test fun `a shot whose label fails after an unlock gives nothing back from the new count`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        val s = shot(gate, t, 1_100L)
        allowance.onUnlock()
        allowance.onMatch(true, true, com.lperezmo.voicerelay.glyph.Action.PrintDateLabel)
        gate.shotEnded(s, went = false, photoSent = true, now = 1_200L)
        assertEquals(1, allowance.used)
    }

    @Test fun `a shot given up on as stale changes nothing when it ends late, and ends only once`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = openSnap(gate, 1_000L)
        val old = shot(gate, t, 1_100L)
        gate.closeSnap(t, 1_200L)
        val later = 1_200L + PrintGate.STALE_MS
        val t2 = openSnap(gate, later)
        val fresh = shot(gate, t2, later + 1)
        gate.closeSnap(t2, later + 2)
        gate.shotEnded(old, went = false, photoSent = true, now = later + 3)
        assertEquals(2, allowance.used)
        assertTrue(gate.busy(later + 4))
        gate.shotEnded(fresh, went = false, photoSent = true, now = later + 5)
        gate.shotEnded(fresh, went = false, photoSent = true, now = later + 6)
        assertEquals(1, allowance.used)
        assertFalse(gate.busy(later + 7))
    }

    @Test fun `the viewfinder's counter`() {
        assertEquals("3 sent", PrintStops.sent(3))
    }

    // --- unlocked: nothing is counted ---

    @Test fun `unlocked, dates print past the lock screen's limit and count nothing`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        repeat(LockedCanvas.MAX_PRINTS * 2) {
            val start = gate.start(1_000L, locked = false) as PrintGate.Start.Go
            assertEquals(null, start.remaining)
            assertEquals(PrintGate.Start.Busy, gate.start(1_001L, locked = false))
            gate.finish(start.ticket, went = true)
        }
        assertEquals(0, allowance.used)
        assertFalse(gate.spent)
    }

    @Test fun `unlocked, Snap keeps shooting past both limits`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = (gate.openSnap(1_000L, locked = false) as PrintGate.Start.Go).ticket
        repeat(PrintGate.MAX_SNAPS * 2) {
            val s = gate.shoot(t, 1_100L, locked = false) as PrintGate.Shot.Go
            assertEquals(null, s.remaining)
            gate.shotEnded(s, went = true, photoSent = true, now = 1_200L)
        }
        assertEquals(0, allowance.used)
        assertTrue(gate.snapsLeft())
    }

    @Test fun `a print made unlocked that fails once the phone is locked gives nothing back`() {
        val allowance = LockedCanvas()
        val gate = PrintGate(allowance)
        val t = (gate.openSnap(1_000L, locked = false) as PrintGate.Start.Go).ticket
        val free = gate.shoot(t, 1_100L, locked = false) as PrintGate.Shot.Go
        // The phone locks with the viewfinder open: the next shot counts.
        shot(gate, t, 1_200L)
        assertEquals(1, allowance.used)
        gate.shotEnded(free, went = false, photoSent = false, now = 1_300L)
        assertEquals(1, allowance.used)
        assertEquals(LockedCanvas.MAX_PRINTS - 1, gate.shotsLeft())

        val other = LockedCanvas()
        val dates = PrintGate(other)
        val date = dates.start(1_000L, locked = false) as PrintGate.Start.Go
        other.onMatch(enabled = true, locked = true, action = com.lperezmo.voicerelay.glyph.Action.PrintDateLabel)
        dates.finish(date.ticket, went = false)
        assertEquals(1, other.used)
    }

    @Test fun `a viewfinder opened unlocked runs into the lock screen's label limit once the phone locks`() {
        val gate = PrintGate(LockedCanvas())
        val t = (gate.openSnap(1_000L, locked = false) as PrintGate.Start.Go).ticket
        repeat(7) { gate.shotEnded(gate.shoot(t, 1_100L, locked = false) as PrintGate.Shot.Go, went = true, photoSent = true, now = 1_100L) }
        repeat(LockedCanvas.MAX_PRINTS) { gate.shotEnded(shot(gate, t, 1_200L), went = true, photoSent = true, now = 1_200L) }
        assertEquals(PrintGate.Shot.Refuse(PrintStops.UNLOCK_FOR_MORE), gate.shoot(t, 1_300L))
    }

    @Test fun `and into its photo limit, which a failed unlocked photo does not stretch`() {
        val gate = PrintGate(LockedCanvas())
        val t = (gate.openSnap(1_000L, locked = false) as PrintGate.Start.Go).ticket
        val free = gate.shoot(t, 1_100L, locked = false) as PrintGate.Shot.Go
        // No dish in any of them: each gives its label back, never its photo.
        repeat(PrintGate.MAX_SNAPS) { gate.shotEnded(shot(gate, t, 1_200L), went = false, photoSent = true, now = 1_200L) }
        gate.shotEnded(free, went = false, photoSent = false, now = 1_250L)
        assertFalse(gate.snapsLeft())
        assertEquals(PrintGate.Shot.Refuse(PrintStops.UNLOCK_FOR_MORE), gate.shoot(t, 1_300L))
    }

    @Test fun `an unlock lets Snap open again after the lock screen's labels ran out`() {
        val gate = PrintGate(LockedCanvas())
        repeat(LockedCanvas.MAX_PRINTS) { gate.finish(go(gate, 1_000L).ticket, went = true) }
        assertTrue(gate.openSnap(2_000L) is PrintGate.Start.Refuse)
        assertTrue(gate.openSnap(2_000L, locked = false) is PrintGate.Start.Go)
        assertFalse(gate.spent)
    }

    @Test fun `unlocked, the line does not talk of unlocking`() {
        assertEquals("Printed a date label", PrintStops.result(LabelOutcome.Printed, null, null))
        assertEquals("Sent “Pad Thai”, still printing", PrintStops.result(LabelOutcome.Pending, "Pad Thai", null))
        assertEquals(
            "Printer off: the label prints once it is on",
            PrintStops.result(LabelOutcome.Held(auto = true, reason = "Printer not found"), null, null),
        )
    }

    // --- what the line beside the button says ---

    @Test fun `the line says what printed and how many are left, or why not`() {
        assertEquals("Printed a date label. 4 more before you must unlock", PrintStops.result(LabelOutcome.Printed, null, 4))
        assertEquals("Printed “Pad Thai”. Unlock to print more", PrintStops.result(LabelOutcome.Printed, "Pad Thai", 0))
        assertEquals(
            "Printer off: the label prints once it is on. 2 more before you must unlock",
            PrintStops.result(LabelOutcome.Held(auto = true, reason = "Printer not found"), null, 2),
        )
        assertEquals(
            "Printer off: “Pad Thai” prints once it is on. 2 more before you must unlock",
            PrintStops.result(LabelOutcome.Held(auto = true, reason = "Printer not found"), "Pad Thai", 2),
        )
        assertEquals(
            "Roll ran out: “Pad Thai” is kept, tap Retry in Fridge Labels. 2 more before you must unlock",
            PrintStops.result(LabelOutcome.Held(auto = false, reason = "Roll ran out"), "Pad Thai", 2),
        )
        assertEquals(
            "The printer's lid is open: the label is kept, tap Retry in Fridge Labels. Unlock to print more",
            PrintStops.result(LabelOutcome.Held(auto = false, reason = "The printer's lid is open"), null, 0),
        )
        assertEquals("Sent a date label, still printing. 1 more before you must unlock", PrintStops.result(LabelOutcome.Pending, null, 1))
        assertEquals("Not printed: Busy", PrintStops.result(LabelOutcome.Failed("Busy"), "Pad Thai", 3))
    }

    @Test fun `a naming failure gives the reason, short, and says nothing printed`() {
        assertEquals("Could not name the dish (timeout). Nothing printed", PrintStops.namingFailed("timeout"))
        assertEquals("Could not name the dish. Nothing printed", PrintStops.namingFailed(" "))
        assertTrue(PrintStops.namingFailed("x".repeat(200)).length < 110)
    }
}
