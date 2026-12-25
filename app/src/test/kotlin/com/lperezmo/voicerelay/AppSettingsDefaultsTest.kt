package com.lperezmo.voicerelay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsDefaultsTest {

    @Test fun `the built-in canvas is on by default`() {
        // the Glyph app is being retired: a fresh install gets Voice Relay's own canvas
        assertTrue(AppSettings.DEFAULT_GLYPH_BUILT_IN)
    }

    @Test fun `ask the page stays off by default`() {
        // it sends the circled screen to Anthropic, so it is only ever turned on by hand
        assertFalse(AppSettings.DEFAULT_ASK_PAGE)
    }

    @Test fun `recent dictations are not kept by default`() {
        // the app stores no dictated text unless asked to
        assertFalse(AppSettings.DEFAULT_KEEP_RECENT)
    }

    @Test fun `timers by voice use Sonnet by default`() {
        // Luis picked Sonnet over Opus: the answer is spoken, so it should come quickly
        org.junit.Assert.assertEquals("claude-sonnet-5-6", AppSettings.DEFAULT_TIMER_MODEL)
    }

    @Test fun `dim when idle stays off by default`() {
        // the look is always on; only the fading is a choice
        assertFalse(AppSettings.DEFAULT_DIM_WHEN_IDLE)
    }

    @Test fun `rename timers stays off by default`() {
        // like the other extras, the pencil and microphone are only shown once turned on
        assertFalse(AppSettings.DEFAULT_TIMER_RENAME)
    }

    @Test fun `power button stops the ring is on by default`() {
        // an exception to off by default: Luis asked for the power button to stop a ringing timer,
        // and it only does anything while one rings
        assertTrue(AppSettings.DEFAULT_POWER_BUTTON_STOPS_RING)
    }

    @Test fun `the rotate dot stays off by default`() {
        // like the other extras, it only shows once turned on in Settings
        assertFalse(AppSettings.DEFAULT_ROTATE_DOT)
    }


    @Test fun `tuck away and the mic on the timer track are on by default`() {
        // Luis asked for both on from the start: he looked for the track's microphone twice while it was off
        assertTrue(AppSettings.DEFAULT_TUCK_AWAY)
        assertTrue(AppSettings.DEFAULT_TIMER_SAY_STOP)
    }

    @Test fun `the Settings pill is on by default, like the Hide pill`() {
        // Luis asked for it from the start, so the app is one tap away without the launcher
        assertTrue(AppSettings.DEFAULT_SETTINGS_PILL)
    }

    @Test fun `the Screenshot pill is on by default`() {
        // Luis asked for the button: it is there after the update, with nothing to turn on first
        assertTrue(AppSettings.DEFAULT_SCREENSHOT_PILL)
    }

    @Test fun `the Print pill on the lock screen is on by default`() {
        // Luis asked for a one-tap date label on the lock screen; it shows only where Fridge Labels is installed
        assertTrue(AppSettings.DEFAULT_PRINT_PILL)
    }

    @Test fun `the Stuff pill is on by default`() {
        // Luis asked for it under the Print pill; it shows only where Where Is My Stuff is installed
        assertTrue(AppSettings.DEFAULT_STUFF_PILL)
    }
}
