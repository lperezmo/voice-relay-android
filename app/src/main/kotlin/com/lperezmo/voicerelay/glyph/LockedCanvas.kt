package com.lperezmo.voicerelay.glyph

/**
 * The rules for "Draw on the lock screen" (Glyph settings, off by default). No Android in
 * here, so all of it is unit tested; [CanvasActivity] asks it what to do and does only that.
 *
 * While the phone is locked a drawing may run only the actions in [ALLOWED], at most
 * [maxPrints] times until the phone is unlocked. Any other shape is refused with a short
 * message: nothing runs, nothing is kept for after the unlock, and the unlock prompt is not
 * opened. The canvas also teaches, learns and opens nothing while locked.
 *
 * Not knowing whether the phone is locked counts as locked ([locked], [showOverLockScreen]).
 */
class LockedCanvas(val maxPrints: Int = MAX_PRINTS) {

    sealed class Decision {
        /** The phone is unlocked: the canvas works as it always has. */
        data object Unlocked : Decision()

        /** Locked: run the action and nothing else. [remaining] more may run before an unlock. */
        data class Run(val remaining: Int) : Decision()

        /** Locked: run nothing and show [message]. */
        data class Refuse(val message: String) : Decision()
    }

    /** Actions run from the lock screen since the phone was last unlocked. */
    var used = 0
        private set

    /**
     * Goes up whenever the count starts over (an unlock). A print started before then and
     * given back after ([refund] with the older value) leaves the new count alone.
     */
    var epoch = 0
        private set

    /**
     * Call at the moment a recognised shape's [action] would run, with the lock state as it
     * is right then. Counts the action when it is allowed to run locked.
     */
    fun onMatch(enabled: Boolean, locked: Boolean, action: Action): Decision {
        if (!locked) {
            // seen unlocked: the count starts over, even if the unlock broadcast was missed
            onUnlock()
            return Decision.Unlocked
        }
        if (!enabled || !allowed(action)) return Decision.Refuse(UNLOCK_FIRST)
        if (used >= maxPrints) return Decision.Refuse(capMessage(maxPrints))
        used++
        return Decision.Run(maxPrints - used)
    }

    /**
     * Gives back an action that [onMatch] counted but that could not start or did not print.
     * [since] is the [epoch] it was counted in: after an unlock it gives nothing back.
     */
    fun refund(since: Int = epoch) {
        if (since != epoch) return
        if (used > 0) used--
    }

    /** The phone was unlocked: the count starts over. */
    fun onUnlock() {
        used = 0
        epoch++
    }

    companion object {
        /** "Draw on the lock screen" is off until it is turned on in Glyph settings. */
        const val DEFAULT_ENABLED = false

        /** Labels a locked phone prints before it asks for an unlock, like the 5 locked recordings. */
        const val MAX_PRINTS = 5

        /**
         * Everything a drawing may do while the phone is locked. To allow another action, add
         * it here; nothing else decides. Only add actions that are safe in the hands of anyone
         * holding the locked phone, and that start no activity. The messages below talk about
         * labels; reword them when something else joins the list.
         */
        private val ALLOWED: Set<Action> = setOf(
            Action.PrintDateLabel,
        )

        fun allowed(action: Action): Boolean = action in ALLOWED

        /**
         * Whether the phone counts as locked at this moment. [keyguardLocked] is null when
         * Android would not say, and that counts as locked.
         */
        fun locked(keyguardLocked: Boolean?): Boolean = keyguardLocked != false

        /**
         * Whether a canvas that is opening now may show over the lock screen. Never from the
         * Quick Settings tile, which asks for the unlock first and opens the canvas while the
         * lock screen is still on its way out.
         */
        fun showOverLockScreen(enabled: Boolean, keyguardLocked: Boolean?, fromTile: Boolean = false): Boolean =
            enabled && !fromTile && locked(keyguardLocked)

        // ---- what the canvas and the settings page say ---------------------------------

        const val SETTING = "Draw on the lock screen"
        const val SETTING_NOTE = "While the phone is locked, a shape can only print a date label: " +
            "$MAX_PRINTS at most until you unlock."

        /** Under the canvas while it is over the lock screen, instead of "Draw a shape". */
        const val HINT = "Phone locked: shapes only print labels"

        /** A shape that does anything else, or any shape with the setting off. */
        const val UNLOCK_FIRST = "Unlock to do that"

        /** A drawing no shape matched. There is no "Learn as" or "New shape" here. */
        const val MISS = "Not sure. Draw it again, or tap to close"

        const val PRINT_FAILED = "Could not print the label"

        fun printed(remaining: Int): String =
            if (remaining > 0) "Printing a date label. $remaining more before you must unlock"
            else "Printing a date label. Unlock to print more"

        fun capMessage(maxPrints: Int = MAX_PRINTS): String =
            "Unlock your phone to print more labels ($maxPrints printed while locked)"

        /** The one count for the app, so it carries from one canvas to the next. Main thread only. */
        val shared = LockedCanvas()
    }
}
