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

    @Test fun `the tab is amber while a failed dictation waits for a retry`() {
        val ring = ButtonRing()
        ring.dictation(ButtonRing.Dictation.FAILED, 0)
        ring.tuckedAway()
        assertEquals(ButtonRing.AMBER, Tuck.edgeColor(ring.look(1_000)))
        ring.dictation(ButtonRing.Dictation.IDLE, 2_000)
        assertEquals(Tuck.SAGE, Tuck.edgeColor(ring.look(3_000)))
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

    @Test fun `a shove toward the edge slides the rail that far, never past its travel or back past rest`() {
        assertEquals(30f, Tuck.shoveShift(dx = 30f, onRight = true, travel = 90f))
        assertEquals(30f, Tuck.shoveShift(dx = -30f, onRight = false, travel = 90f))
        assertEquals("inward does not pull it out further", 0f, Tuck.shoveShift(dx = -30f, onRight = true, travel = 90f))
        assertEquals(90f, Tuck.shoveShift(dx = 500f, onRight = true, travel = 90f))
    }

    @Test fun `a pull out keeps the grip's bar under the finger`() {
        assertEquals("finger at the edge: still all the way in", 90f, Tuck.drawerShift(gripFromEdge = 90f, fingerFromEdge = 0f, travel = 90f))
        assertEquals(50f, Tuck.drawerShift(gripFromEdge = 90f, fingerFromEdge = 40f, travel = 90f))
        assertEquals("past the bar's resting place: at rest", 0f, Tuck.drawerShift(gripFromEdge = 90f, fingerFromEdge = 200f, travel = 90f))
    }

    @Test fun `on release a fling decides, else whichever side of halfway it is on`() {
        assertTrue(Tuck.tucksOnRelease(shift = 10f, travel = 90f, velocity = 800f, fling = 700f))
        assertFalse(Tuck.tucksOnRelease(shift = 80f, travel = 90f, velocity = -800f, fling = 700f))
        assertTrue(Tuck.tucksOnRelease(shift = 45f, travel = 90f, velocity = 0f, fling = 700f))
        assertFalse(Tuck.tucksOnRelease(shift = 44f, travel = 90f, velocity = 300f, fling = 700f))
        assertFalse("nothing to slide: stays open", Tuck.tucksOnRelease(shift = 0f, travel = 0f, velocity = 0f, fling = 700f))
    }

    @Test fun `the tick comes once each way across halfway`() {
        assertTrue(Tuck.crossedSettle(from = 40f, to = 50f, travel = 90f))
        assertTrue(Tuck.crossedSettle(from = 50f, to = 40f, travel = 90f))
        assertFalse(Tuck.crossedSettle(from = 50f, to = 60f, travel = 90f))
        assertFalse(Tuck.crossedSettle(from = 0f, to = 10f, travel = 0f))
    }

    @Test fun `the rail fades as it goes in and settles faster from close by`() {
        assertEquals(1f, Tuck.slideAlpha(0f, 90f), 0.001f)
        assertEquals(1f - Tuck.SLIDE_FADE, Tuck.slideAlpha(90f, 90f), 0.001f)
        assertEquals(1f, Tuck.slideAlpha(10f, 0f), 0.001f)
        assertEquals(Tuck.SETTLE_MS, Tuck.settleMs(90f, 90f))
        assertEquals(Tuck.SETTLE_MS / 2, Tuck.settleMs(45f, 90f))
        assertEquals(Tuck.SETTLE_MIN_MS, Tuck.settleMs(1f, 90f))
    }
}
