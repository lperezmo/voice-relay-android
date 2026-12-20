package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.lperezmo.voicerelay.glyph.LockedCanvas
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

    // --- the track's stops ---

    @Test fun `Date is always offered, Snap only with a key, the camera allowed and a camera`() {
        assertEquals(listOf(PrintStop.DATE, PrintStop.SNAP), PrintStops.available(anthropicKey = true, cameraAllowed = true, hasCamera = true))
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

    @Test fun `the stops read Date and Snap, and a one-stop track sits in the middle`() {
        assertEquals(listOf("Date", "Snap"), PrintStop.entries.map { it.label })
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
