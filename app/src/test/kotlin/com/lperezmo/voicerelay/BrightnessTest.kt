package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessTest {

    @Test fun `the stops sit on Android's slider curve, not halfway up the numbers`() {
        assertEquals(1, BrightnessMath.rawFor(BrightnessStop.MIN))
        assertEquals(6, BrightnessMath.rawFor(BrightnessStop.LOW))
        assertEquals(22, BrightnessMath.rawFor(BrightnessStop.MED))
        assertEquals(255, BrightnessMath.rawFor(BrightnessStop.FULL))
        assertNull(BrightnessMath.rawFor(BrightnessStop.AUTO))
    }

    @Test fun `the slider reads back where the stops put it`() {
        assertEquals(0f, BrightnessMath.sliderFor(1), 0.001f)
        assertEquals(0.5f, BrightnessMath.sliderFor(22), 0.01f)
        assertEquals(1f, BrightnessMath.sliderFor(255), 0.001f)
        // Out-of-range numbers stay on the slider.
        assertEquals(0f, BrightnessMath.sliderFor(0), 0.001f)
        assertEquals(1f, BrightnessMath.sliderFor(300), 0.001f)
    }

    @Test fun `every slider position round-trips within a step`() {
        for (raw in BrightnessMath.RAW_MIN..BrightnessMath.RAW_MAX) {
            val back = BrightnessMath.rawFor(BrightnessMath.sliderFor(raw))
            assertTrue("raw $raw came back as $back", kotlin.math.abs(back - raw) <= 1)
        }
    }

    @Test fun `each stop reads back as itself`() {
        for (stop in listOf(BrightnessStop.MIN, BrightnessStop.LOW, BrightnessStop.MED, BrightnessStop.FULL)) {
            assertEquals(stop, BrightnessMath.classify(BrightnessMath.rawFor(stop)!!, adaptive = false).stop)
        }
    }

    @Test fun `adaptive brightness is Auto whatever the level`() {
        assertEquals(BrightnessStop.AUTO, BrightnessMath.classify(1, adaptive = true).stop)
        assertEquals(BrightnessStop.AUTO, BrightnessMath.classify(128, adaptive = true).stop)
    }

    @Test fun `a phone whose floor is a step or two up still reads as the lowest stop`() {
        assertEquals(BrightnessStop.MIN, BrightnessMath.classify(3, adaptive = false).stop)
        assertNull(BrightnessMath.classify(4, adaptive = false).stop)
    }

    @Test fun `a level set by hand shows its place on the slider`() {
        val level = BrightnessMath.classify(40, adaptive = false)
        assertNull(level.stop)
        assertEquals("64%", level.short)
        assertEquals(BrightnessLevel.COLOR_BY_HAND, level.color)
    }

    @Test fun `the lowest stop under DND takes the DND colour, and only then`() {
        val dnd = BrightnessMath.classify(1, adaptive = false, dndOn = true)
        assertEquals(BrightnessStop.MIN, dnd.stop)
        assertTrue(dnd.dnd)
        assertEquals(VolumePreset.DND.color, dnd.color)
        assertEquals("Min", dnd.short)
        assertFalse(BrightnessMath.classify(22, adaptive = false, dndOn = true).dnd)
        assertFalse(BrightnessMath.classify(1, adaptive = false, dndOn = false).dnd)
    }

    @Test fun `the track has a stop for every level, on the timer track's spacing`() {
        assertEquals(BrightnessStop.entries.size, TrackStops.TIMER.count)
        assertEquals(listOf("Min", "Low", "Med", "Full", "Auto"), BrightnessStop.entries.map { it.short })
    }
}
