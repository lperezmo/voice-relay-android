package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapImageTest {

    @Test fun `a photo shrinks to 1024 px on its long edge, keeping its shape`() {
        assertEquals(1024 to 768, SnapImage.fit(1600, 1200))
        assertEquals(768 to 1024, SnapImage.fit(1200, 1600))
        assertEquals(1024 to 576, SnapImage.fit(4000, 2250))
    }

    @Test fun `a small photo is never grown`() {
        assertEquals(800 to 600, SnapImage.fit(800, 600))
        assertEquals(1024 to 1024, SnapImage.fit(1024, 1024))
    }

    @Test fun `a very thin photo keeps at least one pixel`() {
        assertEquals(1024 to 1, SnapImage.fit(10_000, 2))
    }
}
