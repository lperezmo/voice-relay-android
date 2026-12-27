package com.lperezmo.voicerelay

import kotlin.math.abs

/**
 * Tuck away: with [AppSettings.tuckAway] on, the button and its pills fold into a small tab
 * on the screen edge ([EdgeTabView]) once nothing has happened for [AFTER_MS]. Pulling the
 * tab inward draws them back out under the finger, like a drawer; sliding it up or down moves
 * it along the edge, still tucked. While they are open, the grip beside them ([GripView])
 * shoves them back into the edge, or tucks them away at a tap, and so does the Hide pill over
 * them; with [Hide.EDGE] chosen instead of the pill, pushing the button toward its edge or
 * tapping the slim handle on that edge does. When that is allowed is
 * [ButtonRing.tuckDueIn]. On the lock screen it does not tuck away at all ([heldOut]). These
 * are the gestures and the tab's colours, kept free of Android so they can be unit tested.
 */
object Tuck {
    /** How long the open cluster waits untouched before it tucks itself away. */
    const val AFTER_MS = 30_000L
    /** How far inward the tab is pulled to open. */
    const val PULL_DP = 12f
    /** How far toward the edge the button is pushed to tuck away. */
    const val PUSH_DP = 20f
    /** A finger that moved less than this tapped. */
    const val TAP_SLOP_DP = 8f

    /** What tucks the open cluster away at once ([AppSettings.tuckHide]). */
    enum class Hide(val key: String) {
        /** A small Hide pill over the button and its pills. */
        PILL("pill"),
        /** A slim handle on the screen edge beside the button, and pushing the button into that edge. */
        EDGE("edge");

        companion object {
            /** The choice saved as [key]; [PILL] for anything else. */
            fun from(key: String?): Hide = entries.firstOrNull { it.key == key } ?: PILL
        }
    }

    /**
     * True while the cluster stays out, full size, and nothing tucks it away: the phone shows
     * the lock screen ([keyguardLocked]), or the screen is off ([interactive] false), so it is
     * already out when the phone wakes. Tucking away is for the unlocked phone in use; reached
     * for while locked, for a quick voice note or the volume, the button should be easy to hit.
     */
    fun heldOut(interactive: Boolean, keyguardLocked: Boolean): Boolean = !interactive || keyguardLocked

    /** The tab's own colour: a grey green nothing else on the phone uses for a status. */
    const val SAGE = 0xFF9DB8A8.toInt()

    /** [dx] (rightward) as distance toward the middle of the screen, for a cluster on the right or left edge. */
    fun inward(dx: Float, onRight: Boolean): Float = if (onRight) -dx else dx

    /** A drag of ([dx], [dy]) px that went at least [min] px inward, and more inward than up or down. */
    fun isPull(dx: Float, dy: Float, onRight: Boolean, min: Float): Boolean {
        val into = inward(dx, onRight)
        return into >= min && abs(dy) <= into
    }

    /**
     * A drag of ([dx], [dy]) px that went at least [min] px up or down, and more that way than
     * inward: the tab is being slid along its edge, out of the way, not pulled open.
     */
    fun isSlide(dx: Float, dy: Float, onRight: Boolean, min: Float): Boolean = abs(dy) >= min && abs(dy) > inward(dx, onRight)

    /** A drag of ([dx], [dy]) px that went at least [min] px toward the edge, and more that way than up or down. */
    fun isPush(dx: Float, dy: Float, onRight: Boolean, min: Float): Boolean = isPull(-dx, dy, onRight, min)

    /**
     * How far a shove on the grip ([GripView]) has slid the open rail toward its edge, in px:
     * the finger's travel toward the edge since it went down, [dx] rightward, kept within
     * 0 to [travel]. Pulled inward instead, the rail stays where it is.
     */
    fun shoveShift(dx: Float, onRight: Boolean, travel: Float): Float = (-inward(dx, onRight)).coerceIn(0f, travel)

    /**
     * How far the rail is slid toward its edge while the tab pulls it out like a drawer, in px:
     * just enough to keep the grip's bar, [gripFromEdge] px in from the edge at rest, under a
     * finger [fingerFromEdge] px in from the edge. Kept within 0 (all the way out) to [travel].
     */
    fun drawerShift(gripFromEdge: Float, fingerFromEdge: Float, travel: Float): Float =
        (gripFromEdge - fingerFromEdge).coerceIn(0f, travel)

    /**
     * Whether a rail let go at [shift] px of its [travel] toward the edge finishes tucked away
     * (true) or slides back open (false). A fling decides by its direction: [velocity] is px a
     * second toward the edge, and [fling] the speed that counts as one. Otherwise past
     * [SETTLE_AT] of the way tucks.
     */
    fun tucksOnRelease(shift: Float, travel: Float, velocity: Float, fling: Float): Boolean = when {
        velocity >= fling -> true
        velocity <= -fling -> false
        else -> travel > 0f && shift >= travel * SETTLE_AT
    }

    /** True when a rail moving from [from] px to [to] px of its [travel] crossed the point where letting go changes the outcome. */
    fun crossedSettle(from: Float, to: Float, travel: Float): Boolean {
        val at = travel * SETTLE_AT
        return travel > 0f && (from < at) != (to < at)
    }

    /** The rail's alpha when slid [shift] px of its [travel]: it fades a little as it goes, so what passes the edge last leaves gently. */
    fun slideAlpha(shift: Float, travel: Float): Float =
        if (travel <= 0f) 1f else 1f - SLIDE_FADE * (shift / travel).coerceIn(0f, 1f)

    /** How long the rail takes to slide the rest of the way after it is let go, for [left] px of its [travel]. */
    fun settleMs(left: Float, travel: Float): Long =
        if (travel <= 0f) SETTLE_MIN_MS else (SETTLE_MS * (left / travel).coerceIn(0f, 1f)).toLong().coerceAtLeast(SETTLE_MIN_MS)

    /** Past this share of the way, a let-go rail goes the rest of the way. */
    const val SETTLE_AT = 0.5f
    /** A finger moving this fast, dp a second, flings the rail in or out wherever it is let go. */
    const val FLING_DP_S = 700f
    /** How far the rail fades by the time it reaches the edge. */
    const val SLIDE_FADE = 0.6f
    /** How long a whole slide takes after letting go, and the least any slide takes. */
    const val SETTLE_MS = 200L
    const val SETTLE_MIN_MS = 60L

    /**
     * The tab's edge colour for what the ring shows: the state's own colour while something
     * is going on (blue while "hey timer" listens, clay for Claude), amber while a failed
     * dictation waits for a retry, [SAGE] at rest.
     */
    fun edgeColor(look: ButtonRing.Look): Int = when (look.mode) {
        ButtonRing.Mode.IDLE -> SAGE
        // The mark stays white for a failure; the arc is what is amber.
        ButtonRing.Mode.FAILED -> ButtonRing.AMBER
        else -> look.mic
    }
}
