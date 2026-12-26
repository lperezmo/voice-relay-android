package com.lperezmo.voicerelay

/**
 * One stop of the Stuff pill's track ([StuffTrackView]). [spoken] is its action for a screen
 * reader, which cannot draw the V.
 */
enum class StuffStop(val label: String, val spoken: String) {
    /** Where Is My Stuff's camera screen, over the lock screen too. */
    CAMERA("Camera", "Open ${Stuff.APP}'s camera"),

    /** Where Is My Stuff itself, once the phone is unlocked. */
    OPEN("Open", "Open ${Stuff.APP}"),
}

/**
 * The Stuff pill's rules and words: a tap opens its track, and a V drawn there to a stop opens
 * Where Is My Stuff, the app that keeps photos of what is where: its camera, or the app itself.
 * A tap alone opens nothing, so a stray touch cannot. The camera, the place picker and the
 * reading of the photos are all that app's; Voice Relay only opens it and hands it nothing.
 * Kept free of Android so it can be unit tested; the pill and its track are in [StuffPill].
 */
object Stuff {
    /** Where Is My Stuff, and the camera screen it lets other apps open. */
    const val PKG = "com.lperezmo.wims"
    const val CAPTURE_ACTION = "com.lperezmo.wims.action.CAPTURE"
    const val CAPTURE_ACTIVITY = "com.lperezmo.wims.CaptureActivity"

    const val APP = "Where Is My Stuff"
    const val LABEL = "Stuff"
    const val DESCRIPTION = "Stuff, for $APP. Tap to open its track."

    /** The lines shown beside the button. */
    const val NOT_OPENED = "$APP did not open"
    const val CANCELLED = "Cancelled, nothing opened"
    const val FEEDBACK_MS = 2500L
    /** After a pick opened something no other counts for this long: two in a row open one camera. */
    const val REOPEN_GUARD_MS = 1000L

    /**
     * The line when the app itself was asked for on the lock screen, where it would only wait
     * behind the lock. With the camera screen there ([cameraAnswers]) that is the Open stop;
     * without it, an older Where Is My Stuff that has nothing for the lock screen yet.
     */
    fun unlockFirst(cameraAnswers: Boolean): String =
        if (cameraAnswers) "Unlock the phone first to open $APP" else "Unlock the phone first. This $APP has no lock screen camera yet"

    /**
     * The track's stops, left to right: Camera when Where Is My Stuff has the camera screen
     * ([cameraAnswers]), then Open when the app itself can be opened ([appOpens]). An older
     * Where Is My Stuff without the camera screen leaves Open alone: the track still opens and
     * a V still picks it, so the pill works the same way and a tap alone never opens anything.
     */
    fun available(cameraAnswers: Boolean, appOpens: Boolean): List<StuffStop> = buildList {
        if (cameraAnswers) add(StuffStop.CAMERA)
        if (appOpens) add(StuffStop.OPEN)
    }

    /** What a screen reader says of the track, naming its [stops]. */
    fun trackDescription(stops: List<StuffStop>): String = when (stops.size) {
        0, 1 -> "${stops.firstOrNull()?.spoken ?: "Open $APP"}. Hold, dip down, then rise."
        else -> "$APP. Hold, dip down, slide to " +
            stops.dropLast(1).joinToString(", ") { it.label } + " or " + stops.last().label + ", then rise."
    }

    /** Whether a pick at [now] counts, the last one that opened something being at [openedAt] (0 for none). */
    fun pickCounts(now: Long, openedAt: Long): Boolean = openedAt <= 0L || now < openedAt || now - openedAt >= REOPEN_GUARD_MS

    /** What a V on a stop does. */
    enum class Way {
        /** Open the camera screen, over the lock screen too. */
        CAMERA,
        /** Open the app itself. */
        APP,
        /** The app itself on the lock screen, where it would only wait behind the lock: say so. */
        UNLOCK_FIRST,
        /** Nothing to open: say so. */
        NOTHING,
    }

    /**
     * What a V on [stop] does, as things stand when it is completed. Camera opens the camera
     * screen while Where Is My Stuff has one ([cameraAnswers]); Open, and Camera once that
     * screen is gone (the app was changed with the track open), open the app itself when it
     * can be opened ([appOpens]) and the phone is not [locked].
     */
    fun way(stop: StuffStop, cameraAnswers: Boolean, appOpens: Boolean, locked: Boolean): Way = when {
        stop == StuffStop.CAMERA && cameraAnswers -> Way.CAMERA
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
