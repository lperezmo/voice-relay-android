package com.lperezmo.voicerelay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumePresetsTest {

    private val s25 = intArrayOf(15, 15, 15, 15)
    private val normal = VolumePreset.Ringer.NORMAL

    @Test fun `percentages land on whole steps, and above zero never rounds to off`() {
        assertArrayEquals(intArrayOf(6, 6, 6, 1), VolumeMath.levelsFor(VolumePreset.MEDIUM, s25))
        assertArrayEquals(intArrayOf(15, 15, 15, 3), VolumeMath.levelsFor(VolumePreset.LOUD, s25))
        assertEquals(1, VolumeMath.steps(1, 7))
        assertEquals(0, VolumeMath.steps(0, 15))
    }

    @Test fun `a stream the phone lacks is skipped, not zeroed`() {
        val noNotifications = intArrayOf(15, -1, 15, 15)
        assertEquals(-1, VolumeMath.levelsFor(VolumePreset.LOUD, noNotifications)[1])
        val levels = intArrayOf(6, -1, 6, 1)
        assertEquals(PillState.MEDIUM, VolumeMath.classify(levels, noNotifications, false, normal))
    }

    @Test fun `each preset reads back as itself`() {
        val zero = IntArray(4)
        assertEquals(PillState.DND, VolumeMath.classify(zero, s25, true, VolumePreset.Ringer.SILENT))
        assertEquals(PillState.MUTE, VolumeMath.classify(zero, s25, false, VolumePreset.Ringer.VIBRATE))
        assertEquals(PillState.MEDIUM, VolumeMath.classify(intArrayOf(6, 6, 6, 1), s25, false, normal))
        assertEquals(PillState.LOUD, VolumeMath.classify(intArrayOf(15, 15, 15, 3), s25, false, normal))
    }

    @Test fun `the DND hour ending leaves silent, not mute`() {
        assertEquals(PillState.SILENT, VolumeMath.classify(IntArray(4), s25, false, VolumePreset.Ringer.SILENT))
    }

    @Test fun `changing media keeps the preset`() {
        assertEquals(PillState.MEDIUM, VolumeMath.classify(intArrayOf(6, 6, 6, 9), s25, false, normal))
        assertEquals(PillState.MEDIUM, VolumeMath.classify(intArrayOf(6, 6, 6, 0), s25, false, normal))
        assertEquals(PillState.LOUD, VolumeMath.classify(intArrayOf(15, 15, 15, 1), s25, false, normal))
    }

    @Test fun `silent only needs media at 0, since a silent ringer mutes the rest`() {
        val silent = VolumePreset.Ringer.SILENT
        assertEquals(PillState.SILENT, VolumeMath.classify(intArrayOf(6, 6, 6, 0), s25, false, silent))
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(0, 0, 0, 1), s25, false, silent))
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(6, 6, 6, 0), s25, true, silent))
        // Turning a video up on a silent phone is not Medium or Loud.
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(6, 6, 6, 1), s25, false, silent))
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(15, 15, 15, 1), s25, false, silent))
    }

    @Test fun `silent goes through normal and leaves the ringtone alone, so it never lands on vibrate`() {
        assertEquals(
            listOf(VolumePreset.SILENT, VolumePreset.MEDIUM, VolumePreset.LOUD),
            VolumePreset.entries.filter { VolumeMath.startsFromNormal(it) },
        )
        assertEquals(listOf(false, false, false, true), (0..3).map { VolumeMath.setsStream(VolumePreset.SILENT, it) })
        for (p in VolumePreset.entries - VolumePreset.SILENT) assert((0..3).all { VolumeMath.setsStream(p, it) })
    }

    @Test fun `mute and DND need media at 0 too`() {
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(0, 0, 0, 7), s25, false, VolumePreset.Ringer.VIBRATE))
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(0, 0, 0, 7), s25, true, VolumePreset.Ringer.SILENT))
    }

    @Test fun `a hand-changed volume, or someone else's DND, is custom`() {
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(6, 6, 8, 1), s25, false, normal))
        assertEquals(PillState.CUSTOM, VolumeMath.classify(intArrayOf(15, 15, 15, 3), s25, true, normal))
    }

    // --- The V ---

    /** Stops every 60 px from x = 40, as on the track at 1 px per dp. */
    private fun gesture() = VGesture(dip = 20f, rise = 16f, slop = 8f) { x ->
        ((x - 40f) / 60f).let { Math.round(it) }.coerceIn(0, 3)
    }

    @Test fun `a V from DND to LOUD applies LOUD once`() {
        val g = gesture()
        g.down(40f, 24f, current = 0)
        assertNull(g.move(100f, 50f))
        assertNull(g.move(160f, 70f))
        assertEquals(3, g.move(220f, 50f))
        assertNull(g.move(220f, 20f))
        assertEquals(VGesture.End.COMMITTED, g.up())
    }

    @Test fun `dip and rise in place re-applies the current preset`() {
        val g = gesture()
        g.down(160f, 24f, current = 2)
        assertNull(g.move(160f, 50f))
        assertEquals(2, g.move(160f, 30f))
    }

    @Test fun `a tap applies nothing`() {
        val g = gesture()
        g.down(100f, 24f, current = 1)
        assertNull(g.move(102f, 26f))
        assertEquals(VGesture.End.TAP, g.up())
    }

    @Test fun `a sideways swipe with no dip applies nothing`() {
        val g = gesture()
        g.down(40f, 24f, current = 0)
        for (x in 40..220 step 10) assertNull(g.move(x.toFloat(), 30f))
        assertEquals(VGesture.End.CANCELLED, g.up())
    }

    @Test fun `dipping and letting go cancels`() {
        val g = gesture()
        g.down(100f, 24f, current = 1)
        assertNull(g.move(220f, 60f))
        assertNull(g.move(220f, 50f))
        assertEquals(VGesture.End.CANCELLED, g.up())
    }

    @Test fun `the rise counts from the lowest point, not from the dip`() {
        val g = gesture()
        g.down(100f, 20f, current = 1)
        assertNull(g.move(100f, 45f))
        assertNull(g.move(100f, 70f))
        // 15 px back up from 70 is short of the rise, though it is well above the dip.
        assertNull(g.move(100f, 55f))
        assertEquals(1, g.move(100f, 53f))
    }

    @Test fun `the volume pill's bars read without colour`() {
        assertEquals(0, PillState.DND.bars)
        assertEquals(0, PillState.SILENT.bars)
        assertEquals(1, PillState.MUTE.bars)
        assertEquals(2, PillState.MEDIUM.bars)
        assertEquals(PillState.BARS, PillState.LOUD.bars)
        for (s in PillState.entries) assert(s.bars in 0..PillState.BARS)
    }

    // --- Track stops ---

    @Test fun `the volume track has a stop per preset, centred, with silent between DND and mute`() {
        val v = TrackStops.VOLUME
        assertEquals(VolumePreset.entries.size, v.count)
        assertEquals(listOf(35f, 83f, 131f, 179f, 227f), (0 until v.count).map { v.xDp(it) })
        assertEquals(listOf("DND", "Sil", "Mute", "Med", "Loud"), VolumePreset.entries.map { it.short })
        for (p in VolumePreset.entries) assertEquals(p.ordinal, v.at(v.xDp(p.ordinal)))
    }

    @Test fun `the timer track's five stops are centred on the 262 dp track`() {
        val t = TrackStops.TIMER
        assertEquals(5, t.count)
        assertEquals(listOf(35f, 83f, 131f, 179f, 227f), (0 until t.count).map { t.xDp(it) })
        assertEquals(262f - t.xDp(t.count - 1), t.xDp(0), 0f)
    }

    @Test fun `the stop under the finger is the nearest one, and the end stops past the ends`() {
        val t = TrackStops.TIMER
        assertEquals(0, t.at(-50f))
        assertEquals(0, t.at(35f))
        assertEquals(0, t.at(58f))
        assertEquals(1, t.at(60f))
        assertEquals(3, t.at(179f))
        assertEquals(4, t.at(204f))
        assertEquals(4, t.at(400f))
    }

    @Test fun `the rail's ticks land on every stop`() {
        for (stops in listOf(TrackStops.VOLUME, TrackStops.TIMER)) {
            val perStop = stops.stepDp / stops.railStepDp
            assertEquals(Math.round(perStop).toFloat(), perStop, 1e-4f)
        }
    }

    @Test fun `a V on the timer track from the first stop to the third picks 15 minutes`() {
        val t = TrackStops.TIMER
        val g = VGesture(dip = 20f, rise = 16f, slop = 8f) { x -> t.at(x) }
        g.down(35f, 20f, 0)
        assertNull(g.move(35f, 45f))
        assertNull(g.move(131f, 50f))
        assertEquals(2, g.move(131f, 30f))
        assertEquals(VGesture.End.COMMITTED, g.up())
        assertEquals(15, TimerText.TRACK_MINUTES[2])
    }

    @Test fun `a tap or a press and release on the timer track starts nothing`() {
        val g = VGesture(dip = 20f, rise = 16f, slop = 8f) { x -> TrackStops.TIMER.at(x) }
        g.down(83f, 20f, 0)
        assertEquals(VGesture.End.TAP, g.up())
        g.down(83f, 20f, 0)
        assertNull(g.move(83f, 30f))
        assertEquals(VGesture.End.CANCELLED, g.up())
    }
}
