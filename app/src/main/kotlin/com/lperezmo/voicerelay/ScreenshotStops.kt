package com.lperezmo.voicerelay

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
    CLAUDE("Claude", "com.lperezmo.phonerelay", "com.lperezmo.phonerelay.ShareActivity", "Phone Relay");

    /** What the button says once the picture is saved and, for the other two, handed over. */
    val done: String
        get() = when (this) {
            SAVE -> ScreenshotFile.SAVED
            PC -> "Screenshot saved, sending to PC"
            CLAUDE -> "Screenshot saved, sending to Claude"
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
