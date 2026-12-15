package com.lperezmo.voicerelay

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotFileTest {

    @Test fun `a Samsung phone saves next to its own screenshots`() {
        assertEquals("DCIM/Screenshots", ScreenshotFile.folder("samsung"))
        assertEquals("DCIM/Screenshots", ScreenshotFile.folder("Samsung"))
        assertEquals("DCIM/Screenshots", ScreenshotFile.folder(" SAMSUNG "))
    }

    @Test fun `any other phone saves to the usual screenshots folder`() {
        assertEquals("Pictures/Screenshots", ScreenshotFile.folder("Google"))
        assertEquals("Pictures/Screenshots", ScreenshotFile.folder(""))
        assertEquals("Pictures/Screenshots", ScreenshotFile.folder(null))
    }

    @Test fun `the file is named for the moment it was taken`() {
        assertEquals("Screenshot_20261215_073005.png", ScreenshotFile.name(LocalDateTime.of(2026, 12, 15, 7, 30, 5)))
        assertEquals("Screenshot_20270102_230000.png", ScreenshotFile.name(LocalDateTime.of(2027, 1, 2, 23, 0, 0)))
    }

    @Test fun `it is saved as a PNG`() {
        assertEquals("image/png", ScreenshotFile.MIME)
        assertTrue(ScreenshotFile.name(LocalDateTime.of(2026, 1, 1, 0, 0, 0)).endsWith(".png"))
    }
}
