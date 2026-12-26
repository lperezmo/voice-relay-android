package com.lperezmo.voicerelay

/**
 * Whether a tap on a pill may open its track. A finger landing on the pill while the track is
 * open first closes the track, as a touch outside it; the tap that follows when the finger
 * lifts is that same press and must not open the track again, however long it was held.
 * Times are uptime, in ms. Nothing here touches Android.
 */
object TrackReopen {
    /**
     * [pressedAt]: when the finger of this tap went down (a screen reader's tap: now).
     * [closedOutsideAt]: when a touch outside last closed the track, 0 if never. That is noted
     * as the touch is handled, so never before the press that caused it began.
     */
    fun opens(pressedAt: Long, closedOutsideAt: Long): Boolean = pressedAt > closedOutsideAt
}
