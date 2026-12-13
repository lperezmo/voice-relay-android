package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.ButtonRing.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TuckTest {

    @Test fun `a pull goes toward the middle of the screen from either edge`() {
        assertTrue(Tuck.isPull(dx = -20f, dy = 3f, onRight = true, min = 12f))
        assertTrue(Tuck.isPull(dx = 20f, dy = -3f, onRight = false, min = 12f))
        assertFalse(Tuck.isPull(dx = 20f, dy = 0f, onRight = true, min = 12f))
        assertFalse(Tuck.isPull(dx = -20f, dy = 0f, onRight = false, min = 12f))
    }

    @Test fun `a short pull or one that goes more up than in does nothing`() {
        assertFalse(Tuck.isPull(dx = -11f, dy = 0f, onRight = true, min = 12f))
        assertFalse(Tuck.isPull(dx = -15f, dy = 40f, onRight = true, min = 12f))
        assertTrue(Tuck.isPull(dx = -15f, dy = 15f, onRight = true, min = 12f))
    }

    @Test fun `a push is the same stroke toward the edge`() {
        assertTrue(Tuck.isPush(dx = 25f, dy = 4f, onRight = true, min = 20f))
        assertTrue(Tuck.isPush(dx = -25f, dy = 4f, onRight = false, min = 20f))
        assertFalse(Tuck.isPush(dx = -25f, dy = 0f, onRight = true, min = 20f))
        assertFalse(Tuck.isPush(dx = 19f, dy = 0f, onRight = true, min = 20f))
        // Dragging the button up or down the edge moves it; it does not tuck it away.
        assertFalse(Tuck.isPush(dx = 25f, dy = 120f, onRight = true, min = 20f))
    }

    @Test fun `the tab is sage at rest and takes the ring's colour while something is going on`() {
        val ring = ButtonRing()
        assertEquals(Tuck.SAGE, Tuck.edgeColor(ring.look(0)))
        ring.voice(Voice.LISTENING, 0)
        assertEquals(ButtonRing.BLUE, Tuck.edgeColor(ring.look(1_000)))
        ring.voice(Voice.THINKING, 2_000)
        assertEquals(ButtonRing.CLAY, Tuck.edgeColor(ring.look(3_000)))
        ring.voiceDone(4_000)
        assertEquals(Tuck.SAGE, Tuck.edgeColor(ring.look(5_000)))
    }

    @Test fun `a running timer leaves the tab sage and gives it the gold line`() {
        val ring = ButtonRing()
        ring.timers(0.4f, done = false, now = 0)
        val look = ring.look(10_000)
        assertEquals(Tuck.SAGE, Tuck.edgeColor(look))
        assertEquals(0.4f, look.gold)
    }

    @Test fun `the Hide pill is the way to tuck away unless the strip was chosen`() {
        assertEquals(Tuck.Hide.PILL, Tuck.Hide.from(null))
        assertEquals(Tuck.Hide.PILL, Tuck.Hide.from("something else"))
        assertEquals(Tuck.Hide.EDGE, Tuck.Hide.from(Tuck.Hide.EDGE.key))
        assertEquals(Tuck.Hide.PILL, Tuck.Hide.from(Tuck.Hide.PILL.key))
    }

    @Test fun `a drag up or down slides the tab, a pull inward does not`() {
        assertTrue(Tuck.isSlide(dx = 0f, dy = 30f, onRight = true, min = 8f))
        assertTrue(Tuck.isSlide(dx = -5f, dy = -30f, onRight = true, min = 8f))
        assertTrue("toward the edge still slides", Tuck.isSlide(dx = 10f, dy = 12f, onRight = true, min = 8f))
        assertFalse("too short", Tuck.isSlide(dx = 0f, dy = 7f, onRight = true, min = 8f))
        assertFalse("more inward than down: a pull", Tuck.isSlide(dx = -20f, dy = 10f, onRight = true, min = 8f))
        assertFalse(Tuck.isSlide(dx = 20f, dy = 10f, onRight = false, min = 8f))
        // never both at once
        assertFalse(Tuck.isPull(dx = -15f, dy = 40f, onRight = true, min = 12f))
    }

    @Test fun `on the lock screen or with the screen off the cluster stays out`() {
        assertTrue(Tuck.heldOut(interactive = true, keyguardLocked = true))
        assertTrue("screen off, lock not in yet", Tuck.heldOut(interactive = false, keyguardLocked = false))
        assertTrue(Tuck.heldOut(interactive = false, keyguardLocked = true))
        assertFalse("unlocked and in use: tuck away as usual", Tuck.heldOut(interactive = true, keyguardLocked = false))
    }
}
