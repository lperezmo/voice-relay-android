package com.lperezmo.voicerelay

/**
 * The Stuff pill's rules and words: one tap opens the camera of Where Is My Stuff, the app that
 * keeps photos of what is where. The camera, the place picker and the reading of the photos are
 * all that app's; Voice Relay only opens it and hands it nothing. Kept free of Android so it
 * can be unit tested; the pill itself is [StuffPill].
 */
object Stuff {
    /** Where Is My Stuff, and the camera screen it lets other apps open. */
    const val PKG = "com.lperezmo.wims"
    const val CAPTURE_ACTION = "com.lperezmo.wims.action.CAPTURE"
    const val CAPTURE_ACTIVITY = "com.lperezmo.wims.CaptureActivity"

    const val APP = "Where Is My Stuff"
    const val LABEL = "Stuff"
    const val DESCRIPTION = "Take photos for $APP"

    /** The lines shown beside the button. */
    const val UNLOCK_FIRST = "Unlock the phone first. This $APP has no lock screen camera yet"
    const val NOT_OPENED = "$APP did not open"
    const val FEEDBACK_MS = 2500L
    /** After a tap opened something the pill takes no other for this long: a double tap opens one camera. */
    const val REOPEN_GUARD_MS = 1000L

    /** Whether a tap at [now] counts, the last one that opened something being at [openedAt] (0 for none). */
    fun tapCounts(now: Long, openedAt: Long): Boolean = openedAt <= 0L || now < openedAt || now - openedAt >= REOPEN_GUARD_MS

    /** What a tap on the pill does. */
    enum class Way {
        /** Open the camera screen, over the lock screen too. */
        CAMERA,
        /** An older Where Is My Stuff without the camera screen: open the app itself. */
        APP,
        /** That older app on the lock screen, where it would only wait behind the lock: say so. */
        UNLOCK_FIRST,
        /** Nothing to open: say so. */
        NOTHING,
    }

    /**
     * What a tap does: the camera screen when Where Is My Stuff has one ([cameraAnswers]), else
     * the app itself when it can be opened ([appOpens]) and the phone is not [locked].
     */
    fun way(cameraAnswers: Boolean, appOpens: Boolean, locked: Boolean): Way = when {
        cameraAnswers -> Way.CAMERA
        !appOpens -> Way.NOTHING
        locked -> Way.UNLOCK_FIRST
        else -> Way.APP
    }

    /**
     * Whether the Stuff pill shows: with its setting on and Where Is My Stuff installed, wherever
     * the Print pill would be ([PrintPill.shows]): the cluster open, locked or not, but not in
     * the moment after an unlock ([locked] null).
     */
    fun shows(
        enabled: Boolean, installed: Boolean, clusterHidden: Boolean, tucked: Boolean,
        popupsOpen: Boolean, locked: Boolean?,
    ): Boolean = PrintPill.shows(enabled, installed, clusterHidden, tucked, popupsOpen, locked)
}
