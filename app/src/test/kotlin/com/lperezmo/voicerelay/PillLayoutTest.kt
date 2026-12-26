package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PillLayoutTest {

    // The service's button: a 44 dp circle in a 56 dp ring window, 8 dp from the edge.
    // At 1x the ring is 56 px and the button sits 6 px inside it.
    private val layout = PillLayout(dp = 1f, ringDp = 56, buttonDp = 44, marginDp = 8)

    // The views' own sizes at 1x: volume pill 60 x 44, track 262 x 76, Glyph pill 60 x 44.
    private fun volume(x: Int, y: Int) = layout.volumePill(x, y, 60, 44)
    private fun track(x: Int, y: Int, screenW: Int = 400) = layout.track(x, y, 262, 76, screenW)
    private fun glyph(x: Int, y: Int, screenH: Int = 2000) = layout.glyphPill(x, y, 60, 44, screenH)

    @Test fun `the volume pill is centered over the button, a gap above it`() {
        // Button top 506, pill bottom 498, the touch area reaches 4 px further down.
        assertEquals(PillLayout.Spot(298, 458), volume(300, 500))
    }

    @Test fun `the volume pill never goes above the screen`() {
        assertEquals(0, volume(300, 10).y)
    }

    @Test fun `the Glyph pill is centered under the button, a gap below it`() {
        // Button bottom 550, pill top 558, the touch area reaches 4 px further up.
        assertEquals(PillLayout.Spot(298, 554), glyph(300, 500))
    }

    @Test fun `the Glyph pill never goes below the screen`() {
        assertEquals(600 - 44, glyph(300, 560, screenH = 600).y)
    }

    @Test fun `on the right the track ends at the button's outer edge`() {
        // Button right edge 350; pill top 478, then a 12 px gap.
        assertEquals(PillLayout.Spot(350 - 262, 390), track(300, 500))
    }

    @Test fun `on the left the track starts at the button's outer edge`() {
        assertEquals(PillLayout.Spot(8 + 6, 390), track(8, 500))
    }

    @Test fun `the track stays a margin inside the screen`() {
        // A narrow screen: the right-side track would start at -112.
        assertEquals(8, track(100, 500, screenW = 200).x)
        assertEquals(8, track(300, 20).y)
    }

    @Test fun `the brightness pill sits a row over the volume pill, the two windows meeting`() {
        // Volume under brightness: its pill is drawn 478 to 498, its 28 px window 4 px past each end.
        val vol = layout.volumePill(300, 500, 60, 28)
        assertEquals(PillLayout.Spot(298, 474), vol)
        // Brightness: drawn 450 to 470, 8 px over the volume pill, its 44 px window ending 4 px under that.
        val bright = layout.brightnessPill(300, 500, 60, 44, volumeShown = true)
        assertEquals(PillLayout.Spot(298, 430), bright)
        assertEquals(vol.y, bright.y + 44)
    }

    @Test fun `with the volume pill off the brightness pill takes its place`() {
        assertEquals(volume(300, 500), layout.brightnessPill(300, 500, 60, 44, volumeShown = false))
    }

    @Test fun `the brightness track opens a row higher, over the brightness pill`() {
        // Brightness pill top 450, then a 12 px gap.
        assertEquals(PillLayout.Spot(350 - 262, 362), layout.track(300, 500, 262, 76, 400, row = 1))
        assertEquals(track(300, 500), layout.track(300, 500, 262, 76, 400, row = 0))
    }

    @Test fun `the brightness pill adds a row to the room above and to what the Hide pill clears`() {
        assertEquals(42 + 28, layout.above(volumeShown = true, brightnessShown = true))
        assertEquals(42, layout.above(volumeShown = false, brightnessShown = true))
        assertEquals(layout.drawnAbove(volumeShown = true) + 28, layout.drawnAbove(volumeShown = true, brightnessShown = true))
        assertEquals(layout.drawnAbove(volumeShown = true), layout.drawnAbove(volumeShown = false, brightnessShown = true))
    }

    @Test fun `only a shown pill takes room above or below the button`() {
        assertEquals(42, layout.above(volumeShown = true))
        assertEquals(42, layout.below(glyphShown = true))
        assertEquals(0, layout.above(volumeShown = false))
        assertEquals(0, layout.below(glyphShown = false))
    }

    @Test fun `sizes scale with the density and round down like the views do`() {
        val l = PillLayout(dp = 2.75f, ringDp = 56, buttonDp = 44, marginDp = 8)
        // ring 154, button 121, inset 16; (44 - 4 + 8) * 2.75 = 132.
        assertEquals(132 - 16, l.above(volumeShown = true))
        // Width 165 (60 dp), height 121: button top 1016, gap 22, pad 11.
        assertEquals(PillLayout.Spot(1000 + (154 - 165) / 2, 1016 - 22 + 11 - 121), l.volumePill(1000, 1000, 165, 121))
    }

    // --- Timer pill ---

    // A 400 x 800 screen. Docked right the ring window is at x 336 (8 from the edge), docked left at 8.
    private val screenW = 400
    private val screenH = 800
    private val right = 336
    private val left = 8
    // The timer pill's touch window at 1x: 44 x 60.
    private val timerW = PillLayout.TIMER_W_DP
    private val timerH = PillLayout.TIMER_H_DP

    private fun timer(x: Int, y: Int, w: Int = screenW, h: Int = screenH) = layout.timerPill(x, y, timerW, timerH, w, h)
    private fun stub(x: Int, y: Int, w: Int = screenW, h: Int = screenH) = layout.timerStubCentre(x, y, w, h)

    /** Button heights to try on a [h] px screen: as high and as low as [BubbleBounds] lets it go with every pill, and the middle. */
    private fun heights(w: Int = screenW, h: Int = screenH): List<Int> {
        val bounds = BubbleBounds(0, 0, w, h, 56, layout.above(true, true), layout.below(true, true))
        return listOf(bounds.clampY(0), h / 2 - 28, bounds.clampY(h))
    }

    /** Screens to try: a phone, a narrow phone and a phone on its side, with the button docked on each edge. */
    private val screens = listOf(400 to 800, 320 to 640, 800 to 360)
    private fun docks(w: Int) = listOf(8, w - 64)

    @Test fun `the timer pill's touch window sits beside the button, toward the middle, level with it`() {
        // Docked right: the button is 342..386, so the 44 px window ends on its left edge, 2 px taller than the ring.
        assertEquals(PillLayout.Spot(342 - 44, 398), timer(right, 400))
        // Docked left: the button is 14..58, so the window starts on its right edge.
        assertEquals(PillLayout.Spot(58, 398), timer(left, 400))
    }

    @Test fun `the tab sits 6 px from the button, its middle 38 px from the button's`() {
        // Button middle (364, 428): the 20 px tab is 364 - 22 - 6 - 10.
        assertEquals(PillLayout.Spot(364 - 38, 428), stub(right, 400))
        assertEquals(PillLayout.Spot(36 + 38, 428), stub(left, 400))
        assertEquals(16f, layout.timerStubInset())
    }

    @Test fun `the tab is 20 x 52 and its touch window is at least 44 each way`() {
        assertEquals(20f, PillLayout.TIMER_STUB_W_DP, 0f)
        assertEquals(52f, PillLayout.TIMER_TAB_H_DP, 0f)
        assertTrue(timerW >= 44 && timerH >= 44)
    }

    @Test fun `the tab stays inside its touch window, however long its countdown`() {
        for (x in listOf(left, right)) {
            val window = timer(x, 400)
            val c = stub(x, 400)
            val halfW = PillLayout.TIMER_STUB_W_DP / 2
            assertTrue(c.x - halfW >= window.x && c.x + halfW <= window.x + timerW)
            // However long the countdown, the tab is at most this tall.
            val tallest = PillLayout.timerTabHeightDp(contentDp = 1000f)
            assertTrue(c.y - tallest / 2 >= window.y)
            assertTrue(c.y + tallest / 2 <= window.y + timerH)
            // It stays within the button's ring window's height (56), so it never reaches the volume or Glyph pill.
            assertTrue(tallest <= 56f)
        }
    }

    @Test fun `the tab is always 52 tall, a little taller only when its countdown does not fit, up to a cap`() {
        // Idle ("Timer" after the dot) and short countdowns: the full tab.
        assertEquals(PillLayout.TIMER_TAB_H_DP, PillLayout.timerTabHeightDp(contentDp = 0f), 0f)
        assertEquals(PillLayout.TIMER_TAB_H_DP, PillLayout.timerTabHeightDp(contentDp = 38f), 0f)
        assertEquals(55f, PillLayout.timerTabHeightDp(contentDp = 55f - 2 * PillLayout.TIMER_END_PAD_DP), 1e-4f)
        assertEquals(PillLayout.TIMER_STUB_MAX_H_DP, PillLayout.timerTabHeightDp(contentDp = 80f), 0f)
    }

    @Test fun `the timer pill stays on screen and level with the button everywhere it can go`() {
        for ((w, h) in screens) for (x in docks(w)) for (y in heights(w, h)) {
            val where = "screen $w x $h, x $x, y $y"
            val t = timer(x, y, w, h)
            assertTrue(where, t.x >= 0 && t.x + timerW <= w)
            assertTrue(where, t.y >= 0 && t.y + timerH <= h)
            assertEquals(where, y + 28, stub(x, y, w, h).y)
            // Toward the middle, never over the button's middle.
            val buttonCx = x + 28
            assertTrue(where, if (x > w / 2) t.x + timerW <= buttonCx - 22 else t.x >= buttonCx + 22)
        }
    }

    @Test fun `the timer pill's room above, below and beside the button`() {
        // Its 60 px window is 2 px taller than the ring window at each end; the volume and Glyph pills reach further.
        assertEquals(2, layout.above(volumeShown = false, timerShown = true))
        assertEquals(2, layout.below(glyphShown = false, timerShown = true))
        assertEquals(42, layout.above(volumeShown = true, timerShown = true))
        assertEquals(42, layout.below(glyphShown = true, timerShown = true))
        // Messages beside the button start past the window: 44 px, less the 6 px it shares with the ring window.
        assertEquals(38, layout.beside(timerShown = true))
        assertEquals(0, layout.beside(timerShown = false))
    }

    // The timer panel is 262 px wide: the running timers over the 76 px track.
    private val panelW = 262

    @Test fun `the timer panel sits toward the middle with its bottom on the button's top`() {
        // Docked right, 262 x 120: 38 px left of the ring window, its bottom 2 px over it, where the timer pill's window starts.
        assertEquals(PillLayout.Spot(336 - 38 - 262, 400 - 2 - 120), layout.timerPanel(right, 400, panelW, 120, screenW, screenH))
        assertEquals(PillLayout.Spot(8 + 56 + 38, 400 - 2 - 120), layout.timerPanel(left, 400, panelW, 120, screenW, screenH))
    }

    @Test fun `the timer panel goes under the button when there is no room above it`() {
        assertEquals(40 + 56 + 2, layout.timerPanel(right, 40, panelW, 120, screenW, screenH).y)
        assertEquals(40 + 56 + 2, layout.timerPanel(left, 40, panelW, 120, screenW, screenH).y)
    }

    @Test fun `near the bottom of the screen the timer panel opens above the button`() {
        val y = 800 - 56 - 60
        for (x in listOf(left, right)) assertEquals(y - 2 - 200, layout.timerPanel(x, y, panelW, 200, screenW, screenH).y)
    }

    /** True when the two boxes do not overlap. */
    private fun apart(ax: Int, ay: Int, aw: Int, ah: Int, bx: Int, by: Int, bw: Int, bh: Int) =
        ax + aw <= bx || ax >= bx + bw || ay + ah <= by || ay >= by + bh

    @Test fun `the timer panel stays on screen and never covers the button or the other pills`() {
        // Phones at least 360 px wide: the panel is 262 px and needs room beside the button.
        // Panel heights: "No timers running." over the track, two timers, and a tall list.
        for ((w, h) in listOf(400 to 800, 360 to 640, 800 to 360)) for (x in docks(w)) for (y in heights(w, h)) {
            for (panelH in listOf(140, 240, 400)) {
                val spot = layout.timerPanel(x, y, panelW, panelH, w, h)
                val where = "screen $w x $h, x $x, y $y, panel $panelH"
                assertTrue(where, spot.x >= 0 && spot.x + panelW <= w)
                // The button is the 44 px in the middle of the ring window; the panel is all to one side of it.
                assertTrue(where, spot.x + panelW <= x + 6 || spot.x >= x + 50)
                if (panelH + 32 <= h) assertTrue(where, spot.y >= 0 && spot.y + panelH <= h)
                // Opening toward the middle of the screen, it leaves the volume pill above the button and the Glyph pill below alone.
                val v = volume(x, y)
                val g = glyph(x, y, h)
                assertTrue(where, apart(spot.x, spot.y, panelW, panelH, v.x, v.y, 60, 44))
                assertTrue(where, apart(spot.x, spot.y, panelW, panelH, g.x, g.y, 60, 44))
                // The panel leaves the timer pill's window alone, whenever it fits over or under the button.
                if (y - 2 - panelH >= 16 || y + 58 + panelH <= h - 16) {
                    val t = timer(x, y, w, h)
                    assertTrue(where, apart(spot.x, spot.y, panelW, panelH, t.x, t.y, timerW, timerH))
                }
            }
        }
    }


    @Test fun `the edge tab is flush with the edge the button is docked to, level with it`() {
        // Docked right on a 400 px screen: ring window at 336, its margin ends at the edge.
        assertEquals(PillLayout.Spot(370, 500), layout.edgeTab(336, 500, 30, 56, 400))
        assertEquals(PillLayout.Spot(386, 500), layout.edgeTab(336, 500, 14, 56, 400))
        // Docked left: the ring window sits a margin in.
        assertEquals(PillLayout.Spot(0, 500), layout.edgeTab(8, 500, 30, 56, 400))
        // A taller or shorter window stays centred on the button.
        assertEquals(506, layout.edgeTab(8, 500, 30, 44, 400).y)
    }

    @Test fun `the Hide pill sits centred over the volume pill, a group gap above it, or over the button with no pill`() {
        val gap = PillLayout.GROUP_GAP_DP
        val body = PillLayout.HIDE_PILL_H_DP.toInt()
        // What is drawn over the button: the volume pill, else the button itself, a little inside its window.
        val overPill = layout.drawnAbove(volumeShown = true)
        val overButton = layout.drawnAbove(volumeShown = false)
        assertTrue(overButton <= 0)
        assertTrue(overPill > overButton)
        // A 64 x 36 window around the 20 px pill: the drawn pill ends a gap above what is under it.
        val spot = layout.hidePill(336, 500, 64, 36, overPill)
        assertEquals(336 + (56 - 64) / 2, spot.x)
        assertEquals(500 - overPill - gap, spot.y + (36 + body) / 2)
        assertEquals(500 - spot.y, layout.hideAbove(overPill, 36))
        // Never off the top of the screen.
        assertEquals(0, layout.hidePill(336, 10, 64, 36, overPill).y)
    }

    // A link pill's window at 1x: 96 x 36 around the 88 x 20 drawn pill.
    private val linkW = 96
    private val linkH = 36
    private val body = PillLayout.LINK_PILL_H_DP.toInt()

    @Test fun `the link pills start a group gap under the Glyph pill, or under the button with no pill`() {
        val underGlyph = layout.drawnBelow(glyphShown = true)
        val underButton = layout.drawnBelow(glyphShown = false)
        assertTrue(underButton <= 0)
        assertTrue(underGlyph > underButton)
        // The Glyph pill's drawn pill ends at 558 + 20 = 578; the first link pill starts 20 px later.
        assertEquals(578, 556 + underGlyph)
        val first = layout.linkPill(336, 500, linkW, linkH, layout.linkTop(underGlyph, 0), 400, 2000)
        assertEquals(578 + PillLayout.GROUP_GAP_DP, first.y + (linkH - body) / 2)
        // With no Glyph pill, the drawn pill starts a group gap under the button (bottom 550).
        val alone = layout.linkPill(336, 500, linkW, linkH, layout.linkTop(underButton, 0), 400, 2000)
        assertEquals(550 + PillLayout.GROUP_GAP_DP, alone.y + (linkH - body) / 2)
        assertEquals(first.y + linkH - 556, layout.linkBelow(layout.linkTop(underGlyph, 0), linkH))
    }

    @Test fun `each link pill sits a gap under the one before it`() {
        val underGlyph = layout.drawnBelow(glyphShown = true)
        val tops = (0..2).map { layout.linkPill(336, 500, linkW, linkH, layout.linkTop(underGlyph, it), 400, 2000).y + (linkH - body) / 2 }
        assertEquals(tops[0] + body + PillLayout.LINK_GAP_DP, tops[1])
        assertEquals(tops[1] + body + PillLayout.LINK_GAP_DP, tops[2])
    }

    @Test fun `the link pills end where the ring window ends, on the side the button is docked to`() {
        val top = layout.linkTop(layout.drawnBelow(glyphShown = true), 0)
        val drawnW = PillLayout.LINK_PILL_W_DP.toInt()
        // Docked right on a 400 px screen: the ring window ends at 392, 8 px from the edge.
        val right = layout.linkPill(336, 500, linkW, linkH, top, 400, 2000)
        assertEquals(336 + 56, right.x + (linkW + drawnW) / 2)
        // Docked left: the ring window starts at 8.
        val left = layout.linkPill(8, 500, linkW, linkH, top, 400, 2000)
        assertEquals(8, left.x + (linkW - drawnW) / 2)
        // Wider than the button's column, so they reach toward the middle of the screen.
        assertTrue(drawnW > 56)
    }

    @Test fun `the link pills stay on the screen`() {
        // Settings, Screenshot, Print, Stuff and the target: the fifth is the last.
        val top = layout.linkTop(layout.drawnBelow(glyphShown = true), 4)
        assertEquals(600 - linkH, layout.linkPill(300, 560, linkW, linkH, top, 400, 600).y)
        assertEquals(0, layout.linkPill(0, 300, linkW, linkH, top, 400, 600).x)
        assertEquals(400 - linkW, layout.linkPill(400 - 40, 300, linkW, linkH, top, 400, 600).x)
        // With their room in the button's bounds, the lowest the button goes still leaves the last pill on screen.
        for ((w, h) in screens) {
            val below = maxOf(layout.below(true, true), layout.linkBelow(top, linkH))
            val bounds = BubbleBounds(0, 0, w, h, 56, layout.above(true, true), below)
            val lowest = bounds.clampY(h)
            val spot = layout.linkPill(8, lowest, linkW, linkH, top, w, h)
            assertEquals(lowest + 56 + layout.linkBelow(top, linkH) - linkH, spot.y)
            assertTrue(spot.y + linkH <= h)
        }
    }

    // The Print pill's window at 1x: 64 x 36 around the 56 x 20 drawn pill.
    private val printW = 64
    private val printH = 36

    @Test fun `the Print pill sits centred a gap under the Glyph pill, clear of its drawn pill`() {
        val underGlyph = layout.drawnBelow(glyphShown = true)
        val spot = layout.printPill(336, 500, printW, printH, underGlyph, 400, 2000)
        val printBody = PillLayout.PRINT_PILL_H_DP.toInt()
        // Centred on the button's column like the Glyph pill.
        assertEquals(336 + (56 - printW) / 2, spot.x)
        assertEquals(336 + 28, spot.x + printW / 2)
        // The Glyph pill's drawn pill ends at 578; the Print pill starts a gap later.
        assertEquals(578 + PillLayout.PILL_GAP_DP, spot.y + (printH - printBody) / 2)
        // Its window starts no higher than where the Glyph pill's drawn pill ends, so a tap on the Glyph pill stays the Glyph pill's.
        assertTrue(spot.y >= 578)
        assertEquals(spot.y + printH - 556, layout.printBelow(underGlyph, printH))
        // With no Glyph pill its window starts right at the ring window's bottom, never inside it,
        // so it takes no taps meant for the button.
        val alone = layout.printPill(336, 500, printW, printH, layout.drawnBelow(glyphShown = false), 400, 2000)
        assertEquals(556, alone.y)
        assertEquals(printH, layout.printBelow(layout.drawnBelow(glyphShown = false), printH))
    }

    @Test fun `the Print pill stays on the screen`() {
        val under = layout.drawnBelow(glyphShown = true)
        assertEquals(600 - printH, layout.printPill(300, 560, printW, printH, under, 400, 600).y)
        assertEquals(0, layout.printPill(0, 300, printW, printH, under, 400, 600).x)
        assertEquals(400 - printW, layout.printPill(400 - 56, 300, printW, printH, under, 400, 600).x)
    }

    @Test fun `the Stuff pill sits a gap under the Print pill on the lock screen, clear of its drawn pill`() {
        val printBody = PillLayout.PRINT_PILL_H_DP.toInt()
        for (glyph in listOf(true, false)) {
            val under = layout.drawnBelow(glyphShown = glyph)
            for (x in listOf(8, 336)) {
                val print = layout.printPill(x, 500, printW, printH, under, 400, 2000)
                val printBottom = print.y + (printH + printBody) / 2
                // What it sits under is where the Print pill's drawn pill ends.
                assertEquals(printBottom, 556 + layout.printDrawnBelow(under, printH))
                val stuff = layout.printPill(x, 500, printW, printH, layout.stuffUnder(under, printH, printShown = true), 400, 2000)
                // Centred on the button's column like the Print pill, on either side of the screen.
                assertEquals(print.x, stuff.x)
                assertEquals(printBottom + PillLayout.PILL_GAP_DP, stuff.y + (printH - printBody) / 2)
                // Its window starts no higher than where the Print pill's drawn pill ends, so a tap on Print stays Print's.
                assertTrue(stuff.y >= printBottom)
                assertEquals(stuff.y + printH - 556, layout.printBelow(layout.stuffUnder(under, printH, printShown = true), printH))
            }
        }
    }

    @Test fun `with no Print pill the Stuff pill takes its place on the lock screen`() {
        for (glyph in listOf(true, false)) {
            val under = layout.drawnBelow(glyphShown = glyph)
            assertEquals(under, layout.stuffUnder(under, printH, printShown = false))
            assertEquals(
                layout.printPill(336, 500, printW, printH, under, 400, 2000),
                layout.printPill(336, 500, printW, printH, layout.stuffUnder(under, printH, printShown = false), 400, 2000),
            )
        }
    }

    @Test fun `unlocked, the Stuff pill is the link pill a gap under Print, and the target one under that`() {
        val underGlyph = layout.drawnBelow(glyphShown = true)
        for (x in listOf(8, 336)) {
            // Settings, Screenshot, Print, Stuff, the target.
            val spots = (0..4).map { layout.linkPill(x, 500, linkW, linkH, layout.linkTop(underGlyph, it), 400, 2000) }
            val tops = spots.map { it.y + (linkH - body) / 2 }
            assertEquals(tops[2] + body + PillLayout.LINK_GAP_DP, tops[3])
            assertEquals(tops[3] + body + PillLayout.LINK_GAP_DP, tops[4])
            // One column: every link pill shares the same sides.
            assertEquals(1, spots.map { it.x }.toSet().size)
        }
    }

    @Test fun `with its room in the button's bounds the Stuff pill stays on the screen, locked or not`() {
        // Stuff as the fourth link pill, and under the Glyph and Print pills when locked, with the room it asks for.
        val under = layout.drawnBelow(glyphShown = true)
        val linkTop = layout.linkTop(under, 3)
        val locked = layout.stuffUnder(under, printH, printShown = true)
        val room = maxOf(layout.printBelow(locked, printH), layout.linkBelow(linkTop, printH))
        for ((w, h) in screens) {
            val below = maxOf(layout.below(true, true), room)
            val lowest = BubbleBounds(0, 0, w, h, 56, layout.above(true, true), below).clampY(h)
            for (x in docks(w)) {
                val onLock = layout.printPill(x, lowest, printW, printH, locked, w, h)
                assertEquals(lowest + 56 + layout.printBelow(locked, printH) - printH, onLock.y)
                assertTrue(onLock.y + printH <= h)
                assertTrue(onLock.x >= 0 && onLock.x + printW <= w)
                val open = layout.linkPill(x, lowest, linkW, printH, linkTop, w, h)
                assertEquals(lowest + 56 + layout.linkBelow(linkTop, printH) - printH, open.y)
                assertTrue(open.y + printH <= h)
                assertTrue(open.x >= 0 && open.x + linkW <= w)
            }
        }
    }

    @Test fun `every pill is 20 tall, and the pills over and under the button are as wide as its ring window`() {
        assertEquals(20f, PillSkin.PILL_H_DP, 0f)
        for (h in listOf(PillLayout.HIDE_PILL_H_DP, PillLayout.PRINT_PILL_H_DP, PillLayout.LINK_PILL_H_DP, GlyphPillView.PILL_H_DP, VolumePillView.PILL_H_DP)) {
            assertEquals(PillSkin.PILL_H_DP, h, 0f)
        }
        for (w in listOf(PillLayout.HIDE_PILL_W_DP, PillLayout.PRINT_PILL_W_DP, GlyphPillView.PILL_W_DP, VolumePillView.PILL_W_DP)) {
            assertEquals(56f, w, 0f)
        }
    }

    @Test fun `the grip's bar sits past the timer tab, or in its place without the timer`() {
        // Docked right: the button runs 342 to 386; docked left: 14 to 58.
        assertEquals(304, layout.gripBarX(336, 400, timerShown = true))
        assertEquals(328, layout.gripBarX(336, 400, timerShown = false))
        assertEquals(96, layout.gripBarX(8, 400, timerShown = true))
        assertEquals(72, layout.gripBarX(8, 400, timerShown = false))
    }

    @Test fun `the rail slides from the edge to the grip's bar`() {
        assertEquals(96, layout.gripFromEdge(336, 400, timerShown = true))
        assertEquals(72, layout.gripFromEdge(336, 400, timerShown = false))
        assertEquals(96, layout.gripFromEdge(8, 400, timerShown = true))
        assertEquals(72, layout.gripFromEdge(8, 400, timerShown = false))
    }

    @Test fun `the grip's window reaches toward the middle and stays level with the button`() {
        val w = PillLayout.GRIP_W_DP
        val h = PillLayout.GRIP_H_DP
        assertEquals(PillLayout.Spot(288, 100), layout.grip(336, 100, w, h, 400, timerShown = true))
        assertEquals("alone it ends where the ring window starts", PillLayout.Spot(312, 100), layout.grip(336, 100, w, h, 400, timerShown = false))
        assertEquals(PillLayout.Spot(88, 100), layout.grip(8, 100, w, h, 400, timerShown = true))
        // Docked right, the timer tab is drawn from 316 to 336, and the grip's window ends at 312.
        val tabOuter = 342 - (PillLayout.TIMER_STUB_GAP_DP + PillLayout.TIMER_STUB_W_DP).toInt()
        assertTrue("the grip stays off the timer tab", 288 + w <= tabOuter - 4)
        assertEquals(PillLayout.Spot(64, 100), layout.grip(8, 100, w, h, 400, timerShown = false))
    }
}
