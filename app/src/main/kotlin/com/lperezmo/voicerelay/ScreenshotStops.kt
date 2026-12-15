package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.Actions

/**
 * One stop of the screenshot track ([ScreenshotTrackView]): what happens to the picture once it
 * is saved in the phone's screenshots folder. [SAVE] leaves it there. The others also hand it
 * to another app's share target ([pkg], [activity]), named [app]: Tidy Files' "Send to Desktop",
 * which sends it to the computer, and Phone Relay's "Send to Claude", which puts it in the
 * Phone MCP inbox. Nothing here touches Android.
 */
enum class ScreenshotStop(val label: String, val pkg: String?, val activity: String?, val app: String?) {
    SAVE("Save", null, null, null),
    PC("PC", "com.lperezmo.tidyfiles", "com.lperezmo.tidyfiles.desktop.ShareToDesktopActivity", "Tidy Files"),
    CLAUDE("Claude", Actions.RELAY_PKG, Actions.RELAY_SHARE, "Phone Relay");

    /**
     * What the button says once the picture is saved and, for the other two, handed over. What
     * the other app then does with it (send it, or say why not) is its own to tell.
     */
    val done: String get() = if (app == null) ScreenshotFile.SAVED else "Screenshot saved, handed to $app"

    /** The stop as a screen reader's action on the track, which cannot draw the V. */
    val spoken: String
        get() = when (this) {
            SAVE -> "Save a screenshot"
            PC -> "Send a screenshot to the PC"
            CLAUDE -> "Send a screenshot to Claude"
        }

    /** What the button says when the picture is saved but [app] could not be started. */
    val notPassed: String get() = "Screenshot saved, but $app did not open"
}

object ScreenshotStops {

    const val LOCKED = "Screenshot saved, not sent: the phone is locked"
    const val TAPS = "Taps do nothing. Draw a V: dip, slide, rise."
    const val CANCELLED = "Cancelled, no screenshot"

    /**
     * The track's stops, left to right: Save always, then PC when Tidy Files' share target
     * answers and Claude when Phone Relay's does.
     */
    fun available(tidyFiles: Boolean, phoneRelay: Boolean): List<ScreenshotStop> = buildList {
        add(ScreenshotStop.SAVE)
        if (tidyFiles) add(ScreenshotStop.PC)
        if (phoneRelay) add(ScreenshotStop.CLAUDE)
    }
}
