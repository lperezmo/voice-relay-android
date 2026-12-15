package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotStopsTest {

    @Test fun `Save is always a stop, and the only one when neither app answers`() {
        assertEquals(listOf(ScreenshotStop.SAVE), ScreenshotStops.available(tidyFiles = false, phoneRelay = false))
    }

    @Test fun `PC shows when Tidy Files answers and Claude when Phone Relay does`() {
        assertEquals(
            listOf(ScreenshotStop.SAVE, ScreenshotStop.PC),
            ScreenshotStops.available(tidyFiles = true, phoneRelay = false),
        )
        assertEquals(
            listOf(ScreenshotStop.SAVE, ScreenshotStop.CLAUDE),
            ScreenshotStops.available(tidyFiles = false, phoneRelay = true),
        )
        assertEquals(
            listOf(ScreenshotStop.SAVE, ScreenshotStop.PC, ScreenshotStop.CLAUDE),
            ScreenshotStops.available(tidyFiles = true, phoneRelay = true),
        )
    }

    @Test fun `Save hands the picture to no app`() {
        assertNull(ScreenshotStop.SAVE.pkg)
        assertNull(ScreenshotStop.SAVE.activity)
        assertEquals(ScreenshotFile.SAVED, ScreenshotStop.SAVE.done)
    }

    @Test fun `PC goes to Tidy Files' Send to Desktop and Claude to Phone Relay's Send to Claude`() {
        assertEquals("com.lperezmo.tidyfiles", ScreenshotStop.PC.pkg)
        assertEquals("com.lperezmo.tidyfiles.desktop.ShareToDesktopActivity", ScreenshotStop.PC.activity)
        assertEquals("com.lperezmo.phonerelay", ScreenshotStop.CLAUDE.pkg)
        assertEquals("com.lperezmo.phonerelay.ShareActivity", ScreenshotStop.CLAUDE.activity)
    }

    @Test fun `a stop that hands the picture on names its app, inside its own package`() {
        for (stop in listOf(ScreenshotStop.PC, ScreenshotStop.CLAUDE)) {
            assertNotNull(stop.app)
            assertTrue(stop.activity!!.startsWith(stop.pkg!! + "."))
            assertTrue(stop.done, stop.done.startsWith(ScreenshotFile.SAVED))
            assertTrue(stop.done, stop.done.endsWith(stop.app!!))
            assertTrue(stop.notPassed, stop.notPassed.startsWith(ScreenshotFile.SAVED))
            assertTrue(stop.notPassed, stop.notPassed.contains(stop.app!!))
        }
    }

    @Test fun `every set of stops fits the track`() {
        // the track is 262 dp wide and a stop is drawn 15 dp around its middle
        for (n in 1..ScreenshotStop.entries.size) {
            val stops = TrackStops.target(n)
            assertTrue(stops.xDp(0) >= 15f)
            assertTrue(stops.xDp(n - 1) <= VTrackView.W_DP - 15f)
        }
    }

    @Test fun `every stop has its own name for a screen reader`() {
        assertEquals(ScreenshotStop.entries.size, ScreenshotStop.entries.map { it.spoken }.toSet().size)
    }

    @Test fun `the labels are short enough to sit under their stops`() {
        for (stop in ScreenshotStop.entries) assertTrue(stop.label, stop.label.length <= 6)
    }
}
