package com.lperezmo.voicerelay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPillTest {

    private fun shows(
        enabled: Boolean = true, hidden: Boolean = false, tucked: Boolean = false,
        popups: Boolean = false, locked: Boolean = false,
    ) = SettingsPill.shows(enabled, hidden, tucked, popups, locked)

    @Test fun `it shows with the open cluster, like the Hide pill`() {
        assertTrue(shows())
    }

    @Test fun `it goes when the cluster tucks away, is hidden or opens a popup`() {
        assertFalse(shows(tucked = true))
        assertFalse(shows(hidden = true))
        assertFalse(shows(popups = true))
    }

    @Test fun `it never shows while the phone is locked`() {
        // opening the app there would only wait behind the lock screen
        assertFalse(shows(locked = true))
    }

    @Test fun `it stays off when turned off in Settings`() {
        assertFalse(shows(enabled = false))
    }
}
