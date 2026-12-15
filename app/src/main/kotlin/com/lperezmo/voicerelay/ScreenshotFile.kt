package com.lperezmo.voicerelay

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where a screenshot from the Screenshot pill is saved, what the file is called and what the
 * button says about it. Nothing here touches Android; [ScreenshotSaver] does the saving.
 */
object ScreenshotFile {

    const val MIME = "image/png"

    /** The album Samsung's own screenshots go to. */
    const val FOLDER_SAMSUNG = "DCIM/Screenshots"
    /** The usual screenshots album on other phones. */
    const val FOLDER_DEFAULT = "Pictures/Screenshots"

    const val SAVED = "Screenshot saved"
    const val TOO_SOON = "Too soon. Try again in a second."
    const val BUSY = "Still saving the last screenshot"
    const val NOT_TAKEN = "Could not take the screenshot"
    const val NOT_SAVED = "Could not save the screenshot"

    /** The folder, under shared storage, for a phone made by [manufacturer]: where its own screenshots go by default. */
    fun folder(manufacturer: String?): String =
        if (manufacturer?.trim().equals("samsung", ignoreCase = true)) FOLDER_SAMSUNG else FOLDER_DEFAULT

    /** The file name for a screenshot taken at [time], on the phone's own clock. */
    fun name(time: LocalDateTime): String = "Screenshot_${STAMP.format(time)}.png"

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)
}
