package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTabsTest {

    @Test fun `the tabs run Home, Dictation, Voice, Buttons`() {
        assertEquals(listOf("Home", "Dictation", "Voice", "Buttons"), Tab.entries.map { it.label })
    }

    @Test fun `a saved tab comes back`() {
        for (tab in Tab.entries) assertEquals(tab, Tab.restore(tab.name))
    }

    @Test fun `nothing saved or an old tab name opens Home`() {
        assertEquals(Tab.HOME, Tab.restore(null))
        assertEquals(Tab.HOME, Tab.restore("SETTINGS"))
        assertEquals(Tab.HOME, Tab.restore("Voice"))
    }

    @Test fun `detail page keys are distinct`() {
        val keys = listOf(Details.TIMER, Details.GLYPH, Details.VOLUME, Details.BRIGHTNESS, Details.ARROWS, Details.OTHER_APPS)
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun `a restored scroll is applied once, at the first layout`() {
        val scroll = RestoredScroll()
        scroll.restore(480)
        assertTrue(scroll.isWaiting)
        assertEquals(480, scroll.take())
        assertFalse(scroll.isWaiting)
        assertNull(scroll.take())
    }

    @Test fun `a tab that was never shown keeps its place through a second save`() {
        // Scrolled to 480, saved, restored while another tab is shown: the view is still at 0.
        val scroll = RestoredScroll()
        scroll.restore(480)
        assertEquals(480, scroll.toSave(current = 0))
        // The next restore reads that back, and it is still waiting when the tab is opened at last.
        val next = RestoredScroll()
        next.restore(scroll.toSave(current = 0))
        assertEquals(480, next.take())
    }

    @Test fun `once applied, the view's own offset is what gets saved`() {
        val scroll = RestoredScroll()
        scroll.restore(480)
        scroll.take()
        assertEquals(120, scroll.toSave(current = 120))
        assertEquals(0, scroll.toSave(current = 0))
    }

    @Test fun `the top needs no restoring`() {
        val scroll = RestoredScroll()
        scroll.restore(0)
        assertFalse(scroll.isWaiting)
        assertEquals(35, scroll.toSave(current = 35))
        assertNull(scroll.take())
    }

    @Test fun `a jump elsewhere drops the saved place`() {
        val scroll = RestoredScroll()
        scroll.restore(480)
        scroll.drop()
        assertFalse(scroll.isWaiting)
        assertNull(scroll.take())
        assertEquals(0, scroll.toSave(current = 0))
    }

    @Test fun `each key has a title and a short name`() {
        assertEquals("OpenAI API key", ApiKey.OPENAI.title)
        assertEquals("Anthropic", ApiKey.ANTHROPIC.short)
    }
}
