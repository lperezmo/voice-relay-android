package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPressTest {

    /** Wall clock for the timers. */
    private val wall = 10_000_000L
    /** Elapsed realtime for the screen. */
    private val t0 = 500_000L
    private val timeout = 30_000L

    /** When each timer's ring started; a timer not in it is not sounding. */
    private val rangAt = mutableMapOf<Int, Long>()
    private fun ringing(id: Int, endedAgo: Long = 5_000) =
        TimerEntry(id, "Timer $id", wall - endedAgo, rung = true).also { rangAt[id] = it.endsAt }
    private fun running(id: Int) = TimerEntry(id, "Timer $id", wall + 60_000)

    @Test fun `ringing with the screen held on, a power press stops it`() {
        val p = PowerPress()
        val stop = p.screenOff(t0, wall, listOf(ringing(1)), timeout, heldFor = 120_000, ringsSince = rangAt::get)
        assertEquals(listOf(1), stop.map { it.id })
    }

    @Test fun `ringing with the screen on and not held, a press soon after waking stops it`() {
        val p = PowerPress()
        p.screenOn(t0, locked = false)
        val stop = p.screenOff(t0 + 8_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get)
        assertEquals(listOf(1), stop.map { it.id })
    }

    @Test fun `ringing and the screen times out, it keeps ringing`() {
        val p = PowerPress()
        p.screenOn(t0, locked = false)
        // The screen went off right at the timeout: that is the timeout, not a press.
        assertTrue(p.screenOff(t0 + timeout, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `close to the timeout is not taken for a press`() {
        val p = PowerPress()
        p.screenOn(t0, locked = false)
        assertTrue(p.screenOff(t0 + timeout - 2_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `the screen was already on when watching started, so a screen-off is not trusted`() {
        val p = PowerPress()
        p.reset()
        assertTrue(p.screenOff(t0 + 1_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `a hold that only just started does not count by itself`() {
        // The screen may have timed out just before the hold took hold.
        val p = PowerPress()
        assertTrue(p.screenOff(t0, wall, listOf(ringing(1)), timeout, heldFor = 500, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `ring starts with the screen off, the first press wakes it and the second stops it`() {
        val p = PowerPress()
        p.reset()
        // The ring does not wake the screen; the first press does, and the screen coming on stops nothing.
        p.screenOn(t0, locked = true)
        // Held since the ring started, a minute ago.
        val stop = p.screenOff(t0 + 20_000, wall, listOf(ringing(1)), timeout, heldFor = 80_000, ringsSince = rangAt::get)
        assertEquals(listOf(1), stop.map { it.id })
    }

    @Test fun `on the lock screen without a hold, only a quick second press counts`() {
        val quick = PowerPress().apply { screenOn(t0, locked = true) }
        assertEquals(1, quick.screenOff(t0 + 3_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).size)
        // The lock screen goes dark on its own after about ten seconds, well before the setting.
        val slow = PowerPress().apply { screenOn(t0, locked = true) }
        assertTrue(slow.screenOff(t0 + 10_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `unlocking counts as the screen being in use`() {
        val p = PowerPress()
        p.screenOn(t0, locked = true)
        p.unlocked(t0 + 6_000)
        assertEquals(1, p.screenOff(t0 + 20_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).size)
    }

    @Test fun `each screen-off needs its own wake`() {
        val p = PowerPress()
        p.screenOn(t0, locked = false)
        p.screenOff(t0 + 1_000, wall, emptyList(), timeout, heldFor = null, ringsSince = rangAt::get)
        assertTrue(p.screenOff(t0 + 2_000, wall, listOf(ringing(1)), timeout, heldFor = null, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `nothing ringing, nothing stops`() {
        val p = PowerPress()
        assertTrue(p.screenOff(t0, wall, emptyList(), timeout, heldFor = 120_000, ringsSince = rangAt::get).isEmpty())
        assertTrue(p.screenOff(t0, wall, listOf(running(1)), timeout, heldFor = 120_000, ringsSince = rangAt::get).isEmpty())
    }

    @Test fun `several ringing, all of them stop`() {
        val p = PowerPress()
        val stop = p.screenOff(t0, wall, listOf(ringing(1), ringing(2, endedAgo = 60_000)), timeout, heldFor = 120_000, ringsSince = rangAt::get)
        assertEquals(setOf(1, 2), stop.map { it.id }.toSet())
    }

    @Test fun `a running timer next to a ringing one is left alone`() {
        val p = PowerPress()
        val stop = p.screenOff(t0, wall, listOf(running(1), ringing(2)), timeout, heldFor = 120_000, ringsSince = rangAt::get)
        assertEquals(listOf(2), stop.map { it.id })
    }

    @Test fun `a timer that went quiet on its own, or was swiped away, is left alone`() {
        val p = PowerPress()
        val quiet = ringing(1, endedAgo = TimerText.RING_MS + 1_000)
        val swiped = ringing(2)
        val stop = p.screenOff(t0, wall, listOf(quiet, swiped, ringing(3)), timeout, heldFor = 120_000) { if (it == 2) null else rangAt[it] }
        assertEquals(listOf(3), stop.map { it.id })
    }

    @Test fun `a timer that rang late counts from its ring, not from its end`() {
        val p = PowerPress()
        val late = TimerEntry(1, "Timer 1", wall - 35 * 60_000L, rung = true)
        rangAt[1] = wall - 60_000
        assertEquals(listOf(1), p.screenOff(t0, wall, listOf(late), timeout, heldFor = 120_000, ringsSince = rangAt::get).map { it.id })
    }

    @Test fun `an unreadable screen timeout falls back to the shortest one`() {
        assertTrue(PowerPress.isPress(sinceAwake = 11_000, locked = false, screenTimeoutMs = -1, heldFor = null))
        assertFalse(PowerPress.isPress(sinceAwake = 13_000, locked = false, screenTimeoutMs = -1, heldFor = null))
    }
}
