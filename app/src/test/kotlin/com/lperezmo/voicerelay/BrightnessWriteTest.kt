package com.lperezmo.voicerelay

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BrightnessWriteTest {
    private val manual = Settings.System.SCREEN_BRIGHTNESS_MODE to Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
    private val automatic = Settings.System.SCREEN_BRIGHTNESS_MODE to Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    private val lowest = Settings.System.SCREEN_BRIGHTNESS to BrightnessMath.RAW_MIN
    private val writes = mutableListOf<Pair<String, Int>>()

    private fun apply(stop: BrightnessStop, allowed: Boolean = true, accept: (String) -> Boolean = { true }): String? =
        BrightnessController.write(allowed, BrightnessMath.rawFor(stop)) { name, value ->
            writes.add(name to value)
            accept(name)
        }

    @Test fun `no permission means no write and a grant hint`() {
        val error = apply(BrightnessStop.MIN, allowed = false)
        assertEquals(BrightnessController.GRANT, error)
        assertEquals(emptyList<Pair<String, Int>>(), writes)
        assertEquals(", screen not dimmed: allow Modify system settings", BrightnessController.dimNote(error))
    }

    @Test fun `auto only writes the mode and checks its result`() {
        assertNotNull(apply(BrightnessStop.AUTO) { false })
        assertNull(apply(BrightnessStop.AUTO))
        assertEquals(listOf(automatic, automatic), writes)
    }

    @Test fun `a rejected manual mode stops before writing the level`() {
        val error = apply(BrightnessStop.MED) { false }
        assertNotNull(error)
        assertEquals(listOf(manual), writes)
    }

    @Test fun `a rejected level after successful manual mode is not a successful dim`() {
        val error = apply(BrightnessStop.MIN) { it != Settings.System.SCREEN_BRIGHTNESS }
        assertNotNull(error)
        assertEquals(listOf(manual, lowest), writes)
        assertEquals(", couldn't set screen to lowest", BrightnessController.dimNote(error))
    }

    @Test fun `two accepted writes in order report success`() {
        val error = apply(BrightnessStop.MIN)
        assertNull(error)
        assertEquals(listOf(manual, lowest), writes)
        assertEquals(", screen at lowest", BrightnessController.dimNote(error))
    }

    @Test fun `exception on either write is a failure`() {
        assertNotNull(apply(BrightnessStop.AUTO) { throw SecurityException() })
        assertNotNull(apply(BrightnessStop.FULL) { throw IllegalArgumentException() })
        assertNotNull(apply(BrightnessStop.MIN) {
            if (it == Settings.System.SCREEN_BRIGHTNESS) throw SecurityException()
            true
        })
        assertEquals(listOf(automatic, manual, manual, lowest), writes)
    }
}
