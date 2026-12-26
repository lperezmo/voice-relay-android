package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun `the stops are Camera then Open, and Open alone for an older app without the camera screen`() {
        assertEquals(listOf(StuffStop.CAMERA, StuffStop.OPEN), Stuff.available(cameraAnswers = true, appOpens = true))
        assertEquals(listOf(StuffStop.OPEN), Stuff.available(cameraAnswers = false, appOpens = true))
        assertEquals(listOf(StuffStop.CAMERA), Stuff.available(cameraAnswers = true, appOpens = false))
        assertTrue(Stuff.available(cameraAnswers = false, appOpens = false).isEmpty())
    }

    @Test fun `a V on Camera opens the camera screen whenever there is one, locked or not`() {
        for (app in listOf(true, false)) for (locked in listOf(true, false)) {
            assertEquals(Stuff.Way.CAMERA, Stuff.way(StuffStop.CAMERA, cameraAnswers = true, appOpens = app, locked = locked))
        }
    }

    @Test fun `a V on Open opens the app itself, never the camera, and only unlocked`() {
        for (camera in listOf(true, false)) {
            assertEquals(Stuff.Way.APP, Stuff.way(StuffStop.OPEN, cameraAnswers = camera, appOpens = true, locked = false))
            assertEquals(Stuff.Way.UNLOCK_FIRST, Stuff.way(StuffStop.OPEN, cameraAnswers = camera, appOpens = true, locked = true))
        }
    }

    @Test fun `Camera picked after the camera screen went away falls back to the app, but only unlocked`() {
        assertEquals(Stuff.Way.APP, Stuff.way(StuffStop.CAMERA, cameraAnswers = false, appOpens = true, locked = false))
        assertEquals(Stuff.Way.UNLOCK_FIRST, Stuff.way(StuffStop.CAMERA, cameraAnswers = false, appOpens = true, locked = true))
    }

    @Test fun `with nothing to open it says so`() {
        for (locked in listOf(true, false)) {
            assertEquals(Stuff.Way.NOTHING, Stuff.way(StuffStop.CAMERA, cameraAnswers = false, appOpens = false, locked = locked))
            for (camera in listOf(true, false)) {
                assertEquals(Stuff.Way.NOTHING, Stuff.way(StuffStop.OPEN, cameraAnswers = camera, appOpens = false, locked = locked))
            }
        }
    }

    @Test fun `a second pick right after one that opened something does nothing`() {
        assertTrue(Stuff.pickCounts(now = 5000, openedAt = 0))
        assertFalse(Stuff.pickCounts(now = 5000, openedAt = 5000))
        assertFalse(Stuff.pickCounts(now = 5000 + Stuff.REOPEN_GUARD_MS - 1, openedAt = 5000))
        assertTrue(Stuff.pickCounts(now = 5000 + Stuff.REOPEN_GUARD_MS, openedAt = 5000))
        // A clock that started over never locks the pill.
        assertTrue(Stuff.pickCounts(now = 100, openedAt = 5000))
    }

    @Test fun `every set of stops fits the track`() {
        // the track is 262 dp wide and a stop is drawn 15 dp around its middle
        for (n in 1..StuffStop.entries.size) {
            val stops = TrackStops.target(n)
            assertTrue(stops.xDp(0) >= 15f)
            assertTrue(stops.xDp(n - 1) <= VTrackView.W_DP - 15f)
        }
    }

    @Test fun `a lone stop sits in the middle of the track and is the one a V picks wherever it is drawn`() {
        val stops = TrackStops.target(1)
        assertEquals(VTrackView.W_DP / 2f, stops.xDp(0))
        for (x in listOf(0f, 40f, 131f, 262f)) assertEquals(0, stops.at(x))
    }

    @Test fun `on a lone stop a tap picks nothing, a dip let go picks nothing, and only the whole V picks it`() {
        val stops = TrackStops.target(1)
        val g = VGesture(dip = 20f, rise = 16f, slop = 8f) { x -> stops.at(x) }
        g.down(131f, 24f, 0)
        assertEquals(VGesture.End.TAP, g.up())
        g.down(131f, 24f, 0)
        assertNull(g.move(131f, 50f))
        assertEquals(VGesture.End.CANCELLED, g.up())
        g.down(131f, 24f, 0)
        assertNull(g.move(131f, 50f))
        assertEquals(0, g.move(131f, 30f))
        assertEquals(VGesture.End.COMMITTED, g.up())
    }

    @Test fun `every stop has its own short label and its own name for a screen reader`() {
        assertEquals(listOf("Camera", "Open"), StuffStop.entries.map { it.label })
        for (stop in StuffStop.entries) assertTrue(stop.label, stop.label.length <= 6)
        assertEquals(StuffStop.entries.size, StuffStop.entries.map { it.spoken }.toSet().size)
        assertEquals("Open Where Is My Stuff's camera", StuffStop.CAMERA.spoken)
        assertEquals("Open Where Is My Stuff", StuffStop.OPEN.spoken)
    }

    @Test fun `the track tells a screen reader how to draw the V and names its stops`() {
        assertEquals(
            "Where Is My Stuff. Hold, dip down, slide to Camera or Open, then rise.",
            Stuff.trackDescription(listOf(StuffStop.CAMERA, StuffStop.OPEN)),
        )
        assertEquals("Open Where Is My Stuff. Hold, dip down, then rise.", Stuff.trackDescription(listOf(StuffStop.OPEN)))
    }

    @Test fun `it asks for the camera screen the way Where Is My Stuff names it`() {
        assertEquals("com.lperezmo.wims", Stuff.PKG)
        assertEquals("com.lperezmo.wims.action.CAPTURE", Stuff.CAPTURE_ACTION)
        assertEquals("com.lperezmo.wims.CaptureActivity", Stuff.CAPTURE_ACTIVITY)
    }

    @Test fun `the pill's word is short and its lines are plain`() {
        assertEquals("Stuff", Stuff.LABEL)
        assertTrue(Stuff.DESCRIPTION.contains("Where Is My Stuff"))
        // The pill only opens its track: it must not promise that a tap opens the camera.
        assertTrue(Stuff.DESCRIPTION.endsWith("Tap to open its track."))
        assertEquals("Where Is My Stuff did not open", Stuff.NOT_OPENED)
        assertEquals("Cancelled, nothing opened", Stuff.CANCELLED)
    }

    @Test fun `asked for on the lock screen, the app says to unlock first, and an older one why`() {
        assertEquals("Unlock the phone first to open Where Is My Stuff", Stuff.unlockFirst(cameraAnswers = true))
        val old = Stuff.unlockFirst(cameraAnswers = false)
        assertTrue(old, old.startsWith("Unlock the phone first"))
        assertTrue(old, old.contains("no lock screen camera yet"))
    }
}
