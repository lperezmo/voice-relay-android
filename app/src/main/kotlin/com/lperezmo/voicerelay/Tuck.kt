package com.lperezmo.voicerelay

import kotlin.math.abs

/**
 * Tuck away: with [AppSettings.tuckAway] on, the button and its pills fold into a small tab
 * on the screen edge ([EdgeTabView]) once nothing has happened for [AFTER_MS]. Pulling the
 * tab inward opens them again; sliding it up or down moves it along the edge, still tucked. While they are open, the Hide pill over them tucks them away
 * at once; with [Hide.EDGE] chosen instead, pushing the button toward its edge or tapping the
 * slim handle on that edge does. When that is allowed is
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
     * The tab's edge colour for what the ring shows: the state's own colour while something
     * is going on (blue while "hey timer" listens, clay for Claude), [SAGE] at rest.
     */
    fun edgeColor(look: ButtonRing.Look): Int = if (look.mode == ButtonRing.Mode.IDLE) SAGE else look.mic
}
