package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.ButtonsText.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ButtonsTextTest {

    private fun timer(
        pillOn: Boolean = true, voiceOn: Boolean = false, rename: Boolean = false, sayStop: Boolean = false,
        powerButton: Boolean = true, canNotify: Boolean = true, exactAlarms: Boolean = true,
    ) = ButtonsText.timerSummary(pillOn, voiceOn, rename, sayStop, powerButton, canNotify, exactAlarms)

    @Test fun `show the floating buttons follows the service`() {
        assertEquals("The accessibility service is off. Tap to turn it on.", ButtonsText.showButtons(false, false))
        assertEquals("Hidden. Tap to bring back the mic and its pills.", ButtonsText.showButtons(true, true))
        assertEquals("The mic and its pills, like the Quick Settings tile.", ButtonsText.showButtons(true, false))
    }

    @Test fun `dim when idle keeps its off text`() {
        assertEquals("Fades 3 seconds after you last touch them. Not while locked.", ButtonsText.dim(true))
        assertEquals("Off. The button and its pills always show in full.", ButtonsText.dim(false))
    }

    @Test fun `tuck choice maps both ways`() {
        for (hide in Tuck.Hide.entries) assertEquals(hide, ButtonsText.tuckHide(ButtonsText.tuckIndex(hide)))
        assertEquals(0, ButtonsText.tuckIndex(Tuck.Hide.PILL))
        assertEquals(1, ButtonsText.tuckIndex(Tuck.Hide.EDGE))
        assertEquals(ButtonsText.TUCK_CHOICES.size, Tuck.Hide.entries.size)
    }

    @Test fun `the tuck note ends with how to open the tab`() {
        for (hide in Tuck.Hide.entries) assertTrue(ButtonsText.tuckNote(hide).endsWith(" Pull the tab inward to open."))
        assertTrue(ButtonsText.tuckNote(Tuck.Hide.PILL).startsWith("A small Hide pill"))
        assertTrue(ButtonsText.tuckNote(Tuck.Hide.EDGE).startsWith("Tap the slim strip"))
    }

    @Test fun `pills have a short line on the tab and the full one on their page`() {
        assertEquals("See what is running, add a minute, stop one, or start one with a V.", ButtonsText.timerPill(true))
        assertTrue(ButtonsText.timerPill(true, full = true).startsWith("The small upright tab"))
        assertEquals("Tap the pill above the mic, then draw a V on its track.", ButtonsText.volumePill(true))
        assertTrue(ButtonsText.volumePill(true, full = true).contains("rise to apply."))
        assertTrue(ButtonsText.volumePill(true, full = true).endsWith("puts the screen at its lowest."))
        assertEquals("A draggable pad that sends arrow keys.", ButtonsText.arrowPad(true))
        assertTrue(ButtonsText.arrowPad(true, full = true).endsWith("drag the ring to move it."))
    }

    @Test fun `a pill that is off says so the same on the tab and its page`() {
        for (off in listOf(
            ButtonsText.timerPill(false) to ButtonsText.timerPill(false, full = true),
            ButtonsText.volumePill(false) to ButtonsText.volumePill(false, full = true),
            ButtonsText.arrowPad(false) to ButtonsText.arrowPad(false, full = true),
        )) {
            assertEquals(off.first, off.second)
            assertTrue(off.first, off.first.startsWith("Off."))
        }
        assertTrue(ButtonsText.settingsPill(false).startsWith("Off."))
        assertTrue(ButtonsText.screenshotPill(false).startsWith("Off."))
        assertTrue(ButtonsText.printPill(false, installed = true).startsWith("Off."))
        assertTrue(ButtonsText.rotateDot(false).startsWith("Off."))
    }

    @Test fun `the Print pill line says where it shows, the V, the cap, and when Fridge Labels is missing`() {
        val on = ButtonsText.printPill(true, installed = true)
        assertTrue(on, on.startsWith("Under the button, on the lock screen too."))
        assertTrue(on, on.contains("draw a V to Date, Snap or Many"))
        assertTrue(on, on.contains("Many prints after you unlock"))
        assertTrue(on, on.contains("5 at most until you unlock"))
        assertTrue(ButtonsText.printPill(true, installed = false).contains("Fridge Labels is not installed"))
    }

    @Test fun `the Stuff pill line says where it shows, what a V does, and when Where Is My Stuff is missing`() {
        val on = ButtonsText.stuffPill(true, installed = true, camera = true)
        assertTrue(on, on.startsWith("Under the button, on the lock screen too."))
        assertTrue(on, on.contains("Tap it, then draw a V to Camera"))
        // Open is promised only for an unlocked phone: on the lock screen it says to unlock first.
        assertTrue(on, on.contains("Open for Where Is My Stuff itself once unlocked"))
        // An older Where Is My Stuff: the app opens, and nothing is promised for the lock screen yet.
        val old = ButtonsText.stuffPill(true, installed = true, camera = false)
        assertTrue(old, old.startsWith("Under the button. Tap it, then draw a V to Open to open Where Is My Stuff. Update it"))
        // A tap alone opens nothing, and no line says it does.
        for (line in listOf(on, old, ButtonsText.stuffPill(false, installed = true, camera = true))) {
            assertFalse(line, line.contains("One tap", ignoreCase = true))
        }
        assertTrue(ButtonsText.stuffPill(false, installed = true, camera = true).startsWith("Off."))
        assertTrue(ButtonsText.stuffPill(false, installed = false, camera = false).startsWith("Off."))
        assertTrue(ButtonsText.stuffPill(true, installed = false, camera = false).contains("Where Is My Stuff is not installed"))
    }

    private fun printSummary(
        on: Boolean = true, installed: Boolean = true, allowed: Boolean = true, key: Boolean = true,
        camera: Boolean = true, hasCamera: Boolean = true,
    ) = ButtonsText.printSummary(on, installed, allowed, key, camera, hasCamera)

    @Test fun `the Print pill's second line says what Snap still needs, and a tap fixes it`() {
        assertEquals(null, printSummary(on = false))
        assertEquals(null, printSummary(installed = false))
        val blocked = printSummary(allowed = false)!!
        assertEquals(ButtonsText.PRINT_NOT_ALLOWED, blocked.first.text)
        assertTrue(blocked.first.attention)
        assertEquals(ButtonsText.PrintFix.API_KEYS, printSummary(key = false)!!.second)
        val camera = printSummary(camera = false)!!
        assertEquals(ButtonsText.PrintFix.CAMERA, camera.second)
        assertTrue(camera.first.attention)
        assertEquals(ButtonsText.PrintFix.NONE, printSummary(hasCamera = false)!!.second)
        val ready = printSummary()!!
        assertEquals(ButtonsText.PrintFix.NONE, ready.second)
        assertTrue(ready.first.text, ready.first.text.contains("Photos are not kept"))
        assertTrue(ready.first.text, ready.first.text.contains("Claude Sonnet"))
    }

    @Test fun `the Screenshot pill line says a tap opens the track and a V takes the picture`() {
        assertEquals(
            "A small pill under the button. Tap it, then draw a V on the track to take a screenshot, with no sound and no side buttons.",
            ButtonsText.screenshotPill(true),
        )
    }

    @Test fun `the glyph pill line covers each canvas`() {
        assertEquals("Tap it, or pull it down, to open the shape canvas.", ButtonsText.glyphPill(true, true, false))
        assertEquals("Tap it, or pull it down, to open Glyph's canvas.", ButtonsText.glyphPill(true, false, true))
        assertEquals("Glyph is not installed, so the pill is hidden.", ButtonsText.glyphPill(true, false, false))
        assertEquals("Off. A pill below the mic that opens the shape canvas.", ButtonsText.glyphPill(false, true, true))
        assertEquals("Off. A pill below the mic that opens Glyph's shape canvas.", ButtonsText.glyphPill(false, false, true))
        assertTrue(ButtonsText.glyphPill(true, true, false, full = true).endsWith("and draw a shape."))
    }

    @Test fun `ask the page without a key asks for it`() {
        assertEquals("On, but it needs your Anthropic API key.", ButtonsText.askPage(true, false))
        assertTrue(ButtonsText.askPage(false, false).startsWith("Off."))
        assertTrue(ButtonsText.askPage(true, true).endsWith("go to Anthropic."))
    }

    @Test fun `shapes and settings says whether drawing on the lock screen is on`() {
        assertTrue(ButtonsText.shapes(true).endsWith(" Draw on the lock screen: on."))
        assertTrue(ButtonsText.shapes(false).endsWith(" Draw on the lock screen: off."))
    }

    @Test fun `timer summary lists the pill options`() {
        assertEquals(Summary("Rename off · mic off · power button stops the ring"), timer())
        assertEquals(Summary("Rename on · mic on · power button off"), timer(rename = true, sayStop = true, powerButton = false))
    }

    @Test fun `timer summary warns first about notifications and late alarms`() {
        val quiet = timer(canNotify = false)!!
        assertEquals("Rings for a minute only · Rename off · mic off · power button stops the ring", quiet.text)
        assertTrue(quiet.attention)
        val late = timer(exactAlarms = false)!!
        assertEquals("May ring late · Rename off · mic off · power button stops the ring", late.text)
        assertTrue(late.attention)
        assertTrue(timer(canNotify = false, exactAlarms = false)!!.text.startsWith("Rings for a minute only · May ring late · "))
    }

    @Test fun `timer summary with only timers by voice shows the power button`() {
        assertEquals(Summary("Power button stops the ring"), timer(pillOn = false, voiceOn = true))
        assertEquals(Summary("Power button off"), timer(pillOn = false, voiceOn = true, powerButton = false))
        assertNull(timer(pillOn = false, voiceOn = false))
    }

    @Test fun `glyph summary always shows`() {
        assertEquals(
            Summary("Shapes and settings · Ask the Page off · lock screen off"),
            ButtonsText.glyphSummary(builtIn = true, installed = false, askPage = false, anthropicKey = false, lockScreen = false),
        )
        assertEquals(
            Summary("Shapes and settings · Ask the Page on · lock screen on"),
            ButtonsText.glyphSummary(builtIn = true, installed = false, askPage = true, anthropicKey = true, lockScreen = true),
        )
        assertEquals(
            Summary("Shapes and settings · Ask the Page needs your Anthropic key · lock screen off", attention = true),
            ButtonsText.glyphSummary(builtIn = true, installed = true, askPage = true, anthropicKey = false, lockScreen = false),
        )
        assertEquals(
            Summary("Opens the Glyph app · built-in canvas off"),
            ButtonsText.glyphSummary(builtIn = false, installed = true, askPage = true, anthropicKey = false, lockScreen = true),
        )
        assertEquals(
            Summary("Glyph is not installed · built-in canvas off", attention = true),
            ButtonsText.glyphSummary(builtIn = false, installed = false, askPage = false, anthropicKey = false, lockScreen = false),
        )
    }

    @Test fun `volume summary shows what the presets still need`() {
        assertNull(ButtonsText.volumeSummary(on = false, dndAccess = false, exactAlarms = false))
        assertEquals(Summary("Do Not Disturb access granted"), ButtonsText.volumeSummary(true, true, true))
        assertEquals(Summary("Needs Do Not Disturb access", true), ButtonsText.volumeSummary(true, false, false))
        assertEquals(Summary("DND may end up to 10 minutes late", true), ButtonsText.volumeSummary(true, true, false))
    }

    @Test fun `arrow summary says how the keyboard switches`() {
        assertNull(ButtonsText.arrowSummary(on = false, autoSwitch = true))
        assertEquals(Summary("Switches keyboard by itself · Arrows keyboard"), ButtonsText.arrowSummary(true, true))
        assertEquals(Summary("Switch keyboards by hand · Arrows keyboard"), ButtonsText.arrowSummary(true, false))
        assertFalse(ButtonsText.arrowSummary(true, false)!!.attention)
    }
}
