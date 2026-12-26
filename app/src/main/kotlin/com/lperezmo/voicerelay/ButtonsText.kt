package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.LockedCanvas

/**
 * The texts of the Buttons tab and its pill pages, kept free of Android so they can be unit
 * tested. A pill's row has a short line; `full = true` gives the longer one its page opens with.
 */
object ButtonsText {
    /** A line under a pill's row that opens its page. [attention] colours it amber. */
    data class Summary(val text: String, val attention: Boolean = false)

    const val PILLS_LABEL = "Pills around the mic"
    const val TUCK_SOONER = "Tuck sooner with"
    val TUCK_CHOICES = listOf("Hide pill", "Edge strip")

    fun showButtons(serviceOn: Boolean, hidden: Boolean): String = when {
        !serviceOn -> "The accessibility service is off. Tap to turn it on."
        hidden -> "Hidden. Tap to bring back the mic and its pills."
        else -> "The mic and its pills, like the Quick Settings tile."
    }

    const val DIM = "Fades 3 seconds after you last touch them. Not while locked."

    /** On: the mock's short line. Off: today's text. */
    fun dim(on: Boolean): String = if (on) DIM else "Off. The button and its pills always show in full."

    fun tuck(on: Boolean): String =
        if (on) "Folds into a small tab on the screen edge after 30 seconds. Stays out while locked."
        else "Off. The button and its pills stay on screen."

    fun tuckNote(hide: Tuck.Hide): String = when (hide) {
        Tuck.Hide.PILL -> "A small Hide pill sits over the button. Tap it to tuck everything away."
        Tuck.Hide.EDGE -> "Tap the slim strip between the button and the edge, or push the button toward the edge."
    } + " Or push the gray grip beside the button toward the edge. Pull the tab inward to open."

    /** The segment for [hide] in [TUCK_CHOICES], and back. */
    fun tuckIndex(hide: Tuck.Hide): Int = if (hide == Tuck.Hide.EDGE) 1 else 0
    fun tuckHide(index: Int): Tuck.Hide = if (index == 1) Tuck.Hide.EDGE else Tuck.Hide.PILL

    // --- Pills ---

    fun timerPill(on: Boolean, full: Boolean = false): String = when {
        !on -> "Off. A tab by the mic for kitchen timers: tap it to see them, start one or stop one."
        full -> "The small upright tab beside the mic. Tap it to see what is running, add a minute or stop one. " +
            "To start a timer, draw a V on its track: dip, slide to 5, 10, 15, 30 or Own, rise."
        else -> "See what is running, add a minute, stop one, or start one with a V."
    }

    fun glyphPill(on: Boolean, builtIn: Boolean, installed: Boolean, full: Boolean = false): String = when {
        builtIn && on ->
            if (full) "Tap the pill below the mic, or pull it down, to open the shape canvas and draw a shape."
            else "Tap it, or pull it down, to open the shape canvas."
        builtIn -> "Off. A pill below the mic that opens the shape canvas."
        !installed -> "Glyph is not installed, so the pill is hidden."
        on ->
            if (full) "Tap the pill below the mic, or pull it down, to open Glyph's canvas and draw a shape."
            else "Tap it, or pull it down, to open Glyph's canvas."
        else -> "Off. A pill below the mic that opens Glyph's shape canvas."
    }

    fun settingsPill(on: Boolean): String =
        if (on) "A small pill under the button. Tap it to open Voice Relay."
        else "Off. Open Voice Relay from the app drawer."

    fun screenshotPill(on: Boolean): String =
        if (on) "A small pill under the button. Tap it, then draw a V on the track to take a screenshot, with no sound and no side buttons."
        else "Off. A pill that takes a screenshot with a drawn V, with no sound and no side buttons."

    fun printPill(on: Boolean, installed: Boolean): String = when {
        !on -> "Off. A pill that prints fridge labels: today's date, dishes named from photos, or many things from one photo."
        !installed -> "On, but Fridge Labels is not installed, so it does not show."
        else -> "Under the button, on the lock screen too. Tap it, then draw a V to Date, Snap or Many. " +
            "While locked, ${LockedCanvas.MAX_PRINTS} at most until you unlock, and Many prints after you unlock."
    }

    /** [camera]: the installed Where Is My Stuff has the camera screen the track's Camera stop opens; an older one has the Open stop alone. */
    fun stuffPill(on: Boolean, installed: Boolean, camera: Boolean): String = when {
        !on -> "Off. A pill that opens ${Stuff.APP}'s camera with a drawn V, to photograph your things."
        !installed -> "On, but ${Stuff.APP} is not installed, so it does not show."
        !camera -> "Under the button. Tap it, then draw a V to Open to open ${Stuff.APP}. Update it and the track gets a Camera stop, on the lock screen too."
        else -> "Under the button, on the lock screen too. Tap it, then draw a V to Camera to photograph your things, or to Open for ${Stuff.APP} itself once unlocked."
    }

    const val FOOD_NOTES = "Notes for naming food"

    /** The notes row's line: the notes' start, or what they are for when there are none. */
    fun foodNotes(notes: String): String =
        FoodNotes.preview(notes) ?: "None. Hints for Snap and Many when they name food, like \"I never buy cheesecake\"."

    /** What a tap on the Print pill's line does: what Snap is missing, or nothing. */
    enum class PrintFix { NONE, API_KEYS, CAMERA }

    const val PRINT_NOT_ALLOWED = "Fridge Labels does not let Voice Relay print yet. Update Fridge Labels, then update Voice Relay or install it over itself (don't uninstall: that deletes its API keys)."

    /**
     * The line under the Print pill's row, and what tapping it does: whether Fridge Labels lets
     * Voice Relay print, and what Snap (a photo, named by Claude) still needs. Null while the pill
     * is off or Fridge Labels is missing.
     */
    fun printSummary(
        on: Boolean, installed: Boolean, allowed: Boolean, anthropicKey: Boolean, camera: Boolean, hasCamera: Boolean,
    ): Pair<Summary, PrintFix>? = when {
        !on || !installed -> null
        !allowed -> Summary(PRINT_NOT_ALLOWED, attention = true) to PrintFix.NONE
        !hasCamera -> Summary("Date only: this phone has no camera for Snap and Many.") to PrintFix.NONE
        !anthropicKey -> Summary("Snap and Many name food from a photo with your Anthropic key. Add it to get them.") to PrintFix.API_KEYS
        !camera -> Summary("Snap and Many need the camera. Tap to allow it; the lock screen cannot ask.", attention = true) to PrintFix.CAMERA
        else -> Summary(
            "Date, Snap and Many. Snap's photos go to Claude Haiku to name each dish; Many's cropped photo goes to " +
                "Claude Sonnet to list what is in it, and you check the labels before they print. Photos are not kept.",
        ) to PrintFix.NONE
    }

    fun volumePill(on: Boolean, full: Boolean = false): String = when {
        !on -> "Off. Five one-gesture presets: Silent + DND for an hour, Silent, Mute, Medium, Loud."
        full -> "Tap the pill above the mic, then draw a V on the track: dip down, slide to a preset, rise to apply. " +
            "With Modify system settings allowed, Silent + DND also puts the screen at its lowest."
        else -> "Tap the pill above the mic, then draw a V on its track."
    }

    fun brightnessPill(on: Boolean, full: Boolean = false): String = when {
        !on -> "Off. One-gesture screen levels: Lowest, Low, Medium, Full, Adaptive."
        full -> "Tap the sun pill above the mic, then draw a V on the track: dip down, slide to a level, rise to apply. " +
            "Silent + DND also puts the screen at its lowest, and it stays there until you change it."
        else -> "Tap the sun pill above the mic, then draw a V on its track."
    }

    fun arrowPad(on: Boolean, full: Boolean = false): String = when {
        !on -> "Off. A floating pad for arrow keys, for remote desktop and terminals."
        full -> "A draggable pad that sends arrow keys. Push the middle knob; drag the ring to move it."
        else -> "A draggable pad that sends arrow keys."
    }

    fun rotateDot(on: Boolean): String =
        if (on) "The small green dot under the pills. Hold it until the ring fills, then slide it around the mic: " +
            "Upright or Sideways keeps the screen that way, Auto lets it turn again."
        else "Off. A small dot by the mic that keeps the screen upright or sideways."

    // --- Timer page ---

    fun powerButton(on: Boolean): String =
        if (on) "While a timer rings, press the power button to stop it. The screen stays on while it rings. " +
            "If the screen was off, the first press wakes it and the second stops it."
        else "Off. Stop a ringing timer with Stop on its notification or in the timer pill."

    fun rename(on: Boolean): String =
        if (on) "A pencil and a microphone next to each timer's name, to type or say a new one. The microphone needs your OpenAI key."
        else "Off. Timers keep the name they started with."

    fun sayStop(on: Boolean): String =
        if (on) "A sixth stop, Say, with a small microphone on the timer track. Draw the V to it, wait for the tone and say the timer, " +
            "like after \"hey timer\" but without the phrase. Your words go to OpenAI and Anthropic; it needs both keys."
        else "Off. A microphone stop on the timer track, to start a timer by saying it without the \"hey timer\" phrase."

    const val TIMER_POINTER = "Timers by voice (hey timer) is on the Voice tab."

    // --- Glyph page ---

    fun builtInCanvas(on: Boolean): String =
        if (on) "On (the default). The pill opens Voice Relay's own canvas; the Glyph app is not needed."
        else "Off. The pill opens the Glyph app's canvas. Turn on to draw shapes without it."

    fun shapes(lockScreen: Boolean): String =
        "Teach shapes, pick what each one does, and tune recognition. Draw on the lock screen: ${onOff(lockScreen)}."

    fun askPage(on: Boolean, anthropicKey: Boolean): String = when {
        !on -> "Off. Draw ? on the canvas and write a question; Claude answers on the page."
        !anthropicKey -> "On, but it needs your Anthropic API key."
        else -> "Draw ? on the canvas, write a question and circle what it is about. " +
            "Your handwriting, the circled parts of the screen (or the whole screen, if you tap its button) and the app's name go to Anthropic."
    }

    const val ASK_PAGE_KEY_MISSING = "Not set. Ask the Page uses your own Anthropic key."

    // --- Arrow pad page ---

    fun autoSwitch(on: Boolean): String =
        if (on) "Touching the knob switches to the arrows keyboard, and your own comes back 4 seconds after the last arrow."
        else "Off. Long-press the pad to switch keyboards by hand."

    const val ARROWS_KEYBOARD =
        "Arrow keys can only reach another app through a keyboard. Enable Voice Relay arrows, then switch to it while you need the pad. Long-press the pad to switch."

    // --- Summary lines under the pills ---

    /** Pill on: its options. Pill off with timers by voice on: the power button only. Both off: none. */
    fun timerSummary(
        pillOn: Boolean, voiceOn: Boolean, rename: Boolean, sayStop: Boolean, powerButton: Boolean,
        canNotify: Boolean, exactAlarms: Boolean,
    ): Summary? {
        if (!pillOn) {
            if (!voiceOn) return null
            return Summary(if (powerButton) "Power button stops the ring" else "Power button off")
        }
        val prefix = (if (canNotify) "" else "Rings for a minute only · ") + (if (exactAlarms) "" else "May ring late · ")
        val text = "Rename ${onOff(rename)} · mic ${onOff(sayStop)} · " +
            if (powerButton) "power button stops the ring" else "power button off"
        return Summary(prefix + text, prefix.isNotEmpty())
    }

    /** Always shown: the canvas, Shapes and settings and Ask the Page work with the pill off too. */
    fun glyphSummary(builtIn: Boolean, installed: Boolean, askPage: Boolean, anthropicKey: Boolean, lockScreen: Boolean): Summary {
        if (!builtIn) {
            return if (installed) Summary("Opens the Glyph app · built-in canvas off")
            else Summary("Glyph is not installed · built-in canvas off", attention = true)
        }
        val ask = when {
            !askPage -> "Ask the Page off"
            !anthropicKey -> "Ask the Page needs your Anthropic key"
            else -> "Ask the Page on"
        }
        return Summary("Shapes and settings · $ask · lock screen ${onOff(lockScreen)}", attention = askPage && !anthropicKey)
    }

    fun volumeSummary(on: Boolean, dndAccess: Boolean, exactAlarms: Boolean): Summary? = when {
        !on -> null
        !dndAccess -> Summary("Needs Do Not Disturb access", attention = true)
        !exactAlarms -> Summary("DND may end up to 10 minutes late", attention = true)
        else -> Summary("Do Not Disturb access granted")
    }

    fun brightnessSummary(on: Boolean, writeSettings: Boolean): Summary? = when {
        !on -> null
        !writeSettings -> Summary("Needs Modify system settings", attention = true)
        else -> Summary("Modify system settings allowed")
    }

    fun arrowSummary(on: Boolean, autoSwitch: Boolean): Summary? = when {
        !on -> null
        autoSwitch -> Summary("Switches keyboard by itself · Arrows keyboard")
        else -> Summary("Switch keyboards by hand · Arrows keyboard")
    }

    private fun onOff(on: Boolean) = if (on) "on" else "off"
}
