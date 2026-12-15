package com.lperezmo.voicerelay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotPillTest {

    private fun shows(
        enabled: Boolean = true, hidden: Boolean = false, tucked: Boolean = false, popups: Boolean = false,
    ) = ScreenshotPill.shows(enabled, hidden, tucked, popups)

    @Test fun `it shows with the open cluster, like the Settings pill`() {
        assertTrue(shows())
    }

    @Test fun `it goes when the cluster tucks away, is hidden or opens a popup`() {
        assertFalse(shows(tucked = true))
        assertFalse(shows(hidden = true))
        assertFalse(shows(popups = true))
    }

    @Test fun `it stays off when turned off in Settings`() {
        assertFalse(shows(enabled = false))
    }
}
