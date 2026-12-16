package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.Hold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class RotateDialTest {

    // The service's button at 1x: a 44 dp circle in a 56 dp ring window.
    private val dial = RotateDial(dp = 1f, ringDp = 56, buttonDp = 44)
    private val none = RotateDial.Shown(volume = false, glyph = false, timer = false)
    private val glyphOnly = RotateDial.Shown(volume = false, glyph = true, timer = false)
    private val volumeOnly = RotateDial.Shown(volume = true, glyph = false, timer = false)
    private val all = RotateDial.Shown(volume = true, glyph = true, timer = true)
    private val eps = 0.01f

    private fun assertBox(left: Float, top: Float, right: Float, bottom: Float, box: RotateDial.Box) {
        assertEquals(left, box.left, eps)
        assertEquals(top, box.top, eps)
        assertEquals(right, box.right, eps)
        assertEquals(bottom, box.bottom, eps)
    }

    // --- The arc's radius ---

    @Test fun `the brightness pill a row over the volume pill pushes the arc out to its corner`() {
        // Drawn 56 x 20, 8 dp over the volume pill, which is 8 dp over the button: its top corner is (28, -78).
        val both = volumeOnly.copy(brightness = true)
        assertEquals(hypot(28f, 78f) + 10f, dial.radius(both), eps)
        // Alone it takes the volume pill's place.
        assertEquals(dial.radius(volumeOnly), dial.radius(none.copy(brightness = true)), eps)
    }

    @Test fun `with no pills the arc clears the button's window by 10 dp`() {
        assertEquals(28f + 10f, dial.radius(none), eps)
    }

    @Test fun `the arc clears the Glyph pill's outer corner by 10 dp`() {
        // The drawn Glyph pill is 56 x 20, 8 dp under the button: its corner is (28, 50).
        assertEquals(hypot(28f, 50f) + 10f, dial.radius(glyphOnly), eps)
    }

    @Test fun `with every pill the arc clears the timer tab's corner too`() {
        // The tab is 20 wide, 6 dp from the button, at most 56 tall: its outer corner is (-48, 28).
        // The Glyph and volume pills' corners are further out, so they set the radius.
        assertTrue(dial.radius(all) >= hypot(48f, 28f) + 10f)
        assertEquals(hypot(28f, 50f) + 10f, dial.radius(all), eps)
    }

    @Test fun `fewer pills make an arc no bigger`() {
        assertTrue(dial.radius(none) < dial.radius(volumeOnly))
        assertTrue(dial.radius(volumeOnly) <= dial.radius(glyphOnly))
        assertTrue(dial.radius(glyphOnly) <= dial.radius(all))
    }

    @Test fun `the radius scales with the density`() {
        val big = RotateDial(dp = 2.75f, ringDp = 56, buttonDp = 44)
        assertEquals(dial.radius(all) * 2.75f, big.radius(all), 0.05f)
    }

    // --- Along the arc ---

    @Test fun `on the right edge the arc runs from the bottom through the left to the top`() {
        val r = 10f
        dial.point(0f, r, onRight = true).let { assertEquals(0f, it.x, eps); assertEquals(10f, it.y, eps) }
        dial.point(0.5f, r, onRight = true).let { assertEquals(-10f, it.x, eps); assertEquals(0f, it.y, eps) }
        dial.point(1f, r, onRight = true).let { assertEquals(0f, it.x, eps); assertEquals(-10f, it.y, eps) }
    }

    @Test fun `on the left edge the arc is mirrored, around the right side`() {
        val r = 10f
        dial.point(0f, r, onRight = false).let { assertEquals(0f, it.x, eps); assertEquals(10f, it.y, eps) }
        dial.point(0.5f, r, onRight = false).let { assertEquals(10f, it.x, eps); assertEquals(0f, it.y, eps) }
        dial.point(1f, r, onRight = false).let { assertEquals(0f, it.x, eps); assertEquals(-10f, it.y, eps) }
    }

    @Test fun `a finger's angle becomes a place on the arc`() {
        assertEquals(0f, dial.tFrom(0f, 50f, onRight = true), eps)
        assertEquals(0.5f, dial.tFrom(-50f, 0f, onRight = true), eps)
        assertEquals(1f, dial.tFrom(0f, -50f, onRight = true), eps)
        assertEquals(0.25f, dial.tFrom(-50f, 50f, onRight = true), eps)
        assertEquals(0.5f, dial.tFrom(50f, 0f, onRight = false), eps)
    }

    @Test fun `on the outer side the finger goes to the nearer end`() {
        assertEquals(1f, dial.tFrom(50f, -1f, onRight = true), eps)
        assertEquals(0f, dial.tFrom(50f, 1f, onRight = true), eps)
        assertEquals(1f, dial.tFrom(-50f, -1f, onRight = false), eps)
        assertEquals(0f, dial.tFrom(-50f, 1f, onRight = false), eps)
    }

    @Test fun `a finger and the point it maps to agree`() {
        for (t in listOf(0f, 0.2f, 0.5f, 0.8f, 1f)) for (right in listOf(true, false)) {
            val p = dial.point(t, 60f, right)
            assertEquals(t, dial.tFrom(p.x, p.y, right), eps)
        }
    }

    // --- Stops and the pull toward them ---

    @Test fun `the stops are Auto at the bottom, Upright halfway, Sideways at the top`() {
        assertEquals(0f, RotateStop.AUTO.t)
        assertEquals(0.5f, RotateStop.UPRIGHT.t)
        assertEquals(1f, RotateStop.SIDEWAYS.t)
    }

    @Test fun `the dot rests on the stop for what is held`() {
        assertEquals(RotateStop.AUTO, RotateStop.of(null))
        assertEquals(RotateStop.UPRIGHT, RotateStop.of(Hold.UPRIGHT))
        assertEquals(RotateStop.SIDEWAYS, RotateStop.of(Hold.SIDEWAYS))
        for (s in RotateStop.entries) assertEquals(s, RotateStop.of(s.hold))
    }

    @Test fun `letting go picks the nearest stop`() {
        assertEquals(RotateStop.AUTO, RotateStop.nearest(0.24f))
        assertEquals(RotateStop.UPRIGHT, RotateStop.nearest(0.26f))
        assertEquals(RotateStop.UPRIGHT, RotateStop.nearest(0.74f))
        assertEquals(RotateStop.SIDEWAYS, RotateStop.nearest(0.8f))
    }

    @Test fun `near a stop the dot is pulled toward it`() {
        assertEquals(0.5f, RotateDial.magnet(0.5f), eps)
        assertEquals(0.475f, RotateDial.magnet(0.45f), 0.001f)
        assertEquals(0.525f, RotateDial.magnet(0.55f), 0.001f)
        assertEquals(0.3f, RotateDial.magnet(0.3f), eps)
        // No jump where the pull starts.
        assertEquals(0.4f, RotateDial.magnet(0.4f + 1e-4f), 0.001f)
    }

    @Test fun `the zone is only right at a stop`() {
        assertEquals(RotateStop.UPRIGHT, RotateDial.zone(0.47f))
        assertEquals(RotateStop.AUTO, RotateDial.zone(0.02f))
        assertNull(RotateDial.zone(0.3f))
        assertNull(RotateDial.zone(0.9f))
    }

    @Test fun `the snap settles on its stop`() {
        var t = 0.3f
        var v = 0f
        var frames = 0
        while (!RotateDial.settled(t, v, 0.5f) && frames < 300) {
            val (nt, nv) = RotateDial.springStep(t, v, 0.5f, 1f / 60f)
            t = nt
            v = nv
            frames++
        }
        assertTrue("settled in $frames frames", frames < 120)
        assertEquals(0.5f, t, 0.005f)
    }

    // --- The dot's touch window ---

    @Test fun `at Auto the touch window sits under the Glyph pill, not on it`() {
        // The dot is at 67.3; a square around it would cover the pill's bottom, which ends at 50.
        assertBox(-22f, 50f, 22f, 94f, dial.touchBox(RotateStop.AUTO, glyphOnly, onRight = true))
    }

    @Test fun `with no pills the touch window clears the button's window`() {
        assertBox(-22f, 28f, 22f, 72f, dial.touchBox(RotateStop.AUTO, none, onRight = true))
    }

    @Test fun `at Upright the touch window sits past the timer tab`() {
        assertBox(-92f, -22f, -48f, 22f, dial.touchBox(RotateStop.UPRIGHT, all, onRight = true))
        assertBox(48f, -22f, 92f, 22f, dial.touchBox(RotateStop.UPRIGHT, all, onRight = false))
    }

    @Test fun `at Sideways the touch window sits over the volume pill`() {
        assertBox(-22f, -94f, 22f, -50f, dial.touchBox(RotateStop.SIDEWAYS, volumeOnly, onRight = false))
    }

    @Test fun `the dot is always inside its touch window, which is 44 dp square`() {
        for (shown in listOf(none, glyphOnly, volumeOnly, all)) for (stop in RotateStop.entries) for (right in listOf(true, false)) {
            val box = dial.touchBox(stop, shown, right)
            val p = dial.point(stop.t, dial.radius(shown), right)
            assertEquals(44f, box.width, eps)
            assertEquals(44f, box.height, eps)
            assertTrue("$stop $shown $right", p.x - 5f >= box.left && p.x + 5f <= box.right)
            assertTrue("$stop $shown $right", p.y - 5f >= box.top && p.y + 5f <= box.bottom)
        }
    }

    @Test fun `the touch window never covers a drawn pill or the button`() {
        for (shown in listOf(none, glyphOnly, volumeOnly, all)) for (stop in RotateStop.entries) {
            val box = dial.touchBox(stop, shown, onRight = true)
            for (o in dial.obstacles(shown)) assertFalse("$stop $shown $o", box.overlapsX(o) && box.overlapsY(o))
        }
    }

    @Test fun `the dot's reach above and below is its top and bottom windows`() {
        assertEquals(94f, dial.reachAbove(all), eps)
        assertEquals(72f, dial.reachBelow(none), eps)
    }
}

class RotateDotGestureTest {

    private val dial = RotateDial(dp = 1f, ringDp = 56, buttonDp = 44)
    private fun gesture(onRight: Boolean = true) = RotateDotGesture(dial, 1f, onRight)

    private fun armed(onRight: Boolean = true) = gesture(onRight).apply {
        down(0f, 62f, 0, RotateStop.AUTO)
        assertTrue(tick(RotateDial.HOLD_MS))
    }

    @Test fun `holding still for the hold time arms it`() {
        val g = gesture()
        g.down(0f, 62f, 1000, RotateStop.AUTO)
        assertFalse(g.tick(1399))
        assertEquals(0.5f, g.progress(1200), 0.01f)
        assertTrue(g.tick(1400))
        assertEquals(RotateDotGesture.Phase.ARMED, g.phase)
        // Only once.
        assertFalse(g.tick(1500))
    }

    @Test fun `moving more than the slop before it arms cancels`() {
        val g = gesture()
        g.down(0f, 62f, 0, RotateStop.AUTO)
        assertEquals(RotateDotGesture.Event.CANCELLED, g.move(11f, 62f, 100))
        assertEquals(RotateDotGesture.Phase.IDLE, g.phase)
        assertFalse(g.tick(500))
        assertNull(g.up(600))
    }

    @Test fun `a small wobble while holding is fine`() {
        val g = gesture()
        g.down(0f, 62f, 0, RotateStop.AUTO)
        assertEquals(RotateDotGesture.Event.NONE, g.move(6f, 66f, 100))
        assertEquals(RotateDotGesture.Event.ARMED, g.move(6f, 66f, 420))
    }

    @Test fun `letting go before it arms changes nothing`() {
        val g = gesture()
        g.down(0f, 62f, 0, RotateStop.AUTO)
        assertNull(g.up(200))
    }

    @Test fun `once armed, sliding to the inner side lands on Upright with a tick`() {
        val g = armed()
        assertEquals(RotateDotGesture.Event.ZONE, g.move(-60f, 0f, 500))
        assertEquals(0.5f, g.t, 0.01f)
        assertEquals(RotateDotGesture.Event.MOVED, g.move(-60f, -2f, 520))
        assertEquals(RotateStop.UPRIGHT, g.up(600))
    }

    @Test fun `once armed, sliding to the top lands on Sideways`() {
        val g = armed()
        g.move(-40f, 40f, 450)
        g.move(-40f, -40f, 480)
        g.move(0f, -60f, 500)
        assertEquals(RotateStop.SIDEWAYS, g.up(600))
    }

    @Test fun `between stops it snaps to the nearer one`() {
        val g = armed()
        // About a third of the way: closer to Upright than to Auto.
        g.move(-55f, 30f, 500)
        assertEquals(RotateStop.UPRIGHT, g.up(600))
    }

    @Test fun `on the left edge the inner side is to the right`() {
        val g = armed(onRight = false)
        g.move(60f, 0f, 500)
        assertEquals(RotateStop.UPRIGHT, g.up(600))
    }

    @Test fun `moves right at the button's middle are ignored`() {
        val g = armed()
        assertEquals(RotateDotGesture.Event.NONE, g.move(3f, -4f, 500))
        assertEquals(0f, g.t, 0.001f)
    }

    @Test fun `armed without moving keeps the stop it rested on`() {
        val g = gesture()
        g.down(-60f, 0f, 0, RotateStop.UPRIGHT)
        g.tick(400)
        assertEquals(RotateStop.UPRIGHT, g.up(900))
    }
}
