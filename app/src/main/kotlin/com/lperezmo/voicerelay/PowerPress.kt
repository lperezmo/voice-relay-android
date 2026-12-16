package com.lperezmo.voicerelay

/**
 * Tells a press of the power button from the screen timing out while a timer rings, for
 * "Power button stops the ring" ([AppSettings.powerButtonStopsRing]). An app cannot read the
 * power key; all it sees is the screen going off, which the screen timeout does too. So a
 * screen-off counts as a press only when it cannot have been the timeout:
 *
 * - The screen was held on ([TimerPowerButton] keeps it on while a timer rings, so it cannot
 *   time out) for at least [SETTLE_MS], so a timeout that landed just before the hold took
 *   hold is not taken for a press.
 * - Or the screen went off sooner after it came on or was unlocked than any timeout could:
 *   the screen timeout setting less [MARGIN_MS], and on the lock screen, which has its own
 *   short timeout, within [LOCK_SCREEN_MS].
 *
 * The screen coming on never counts: lift to wake, tap to wake and other notifications turn it
 * on too. With the screen off, the first press wakes it and the second one stops the ring.
 * Kept free of Android so it can be unit tested. Times are elapsed-realtime milliseconds;
 * the timers' own times are wall-clock.
 */
class PowerPress {

    /** When the screen last came on or the phone was unlocked; null when not seen. */
    private var awakeAt: Long? = null
    private var lockScreen = false

    /** The screen came on at [now]; [locked] when it shows the lock screen. */
    fun screenOn(now: Long, locked: Boolean) {
        awakeAt = now
        lockScreen = locked
    }

    /** The phone was unlocked at [now]. */
    fun unlocked(now: Long) {
        awakeAt = now
        lockScreen = false
    }

    /** Watching starts now: when the screen came on, if it is on, is not known. */
    fun reset() {
        awakeAt = null
        lockScreen = false
    }

    /**
     * The screen went off at [now]. Returns the timers to stop: the ones ringing at [wallNow]
     * ([TimerText.ringing], with [ringsSince] saying when each one's ring started, null when it
     * is not sounding), or none when this was not a press. A timer still counting down is
     * never in it. [screenTimeoutMs] is the screen timeout setting;
     * [heldFor] how long the screen has been held on, or null when it is not held.
     */
    fun screenOff(
        now: Long,
        wallNow: Long,
        timers: List<TimerEntry>,
        screenTimeoutMs: Long,
        heldFor: Long?,
        ringsSince: (Int) -> Long?,
    ): List<TimerEntry> {
        val sinceAwake = awakeAt?.let { now - it }
        val locked = lockScreen
        reset()
        val ringing = TimerText.ringing(timers, wallNow, ringsSince)
        if (ringing.isEmpty()) return emptyList()
        return if (isPress(sinceAwake, locked, screenTimeoutMs, heldFor)) ringing else emptyList()
    }

    companion object {
        /** How long the screen must have been held on before a screen-off is surely not the timeout. */
        const val SETTLE_MS = 2_000L
        /** Taken off the screen timeout, for a timeout that comes a little early. */
        const val MARGIN_MS = 3_000L
        /** On the lock screen, only this soon after it came on: its timeout is shorter than the setting. */
        const val LOCK_SCREEN_MS = 5_000L
        /** Android's shortest screen timeout, used when the setting cannot be read. */
        const val MIN_SCREEN_TIMEOUT_MS = 15_000L

        /** Whether a screen-off [sinceAwake] after the screen came on (null: not seen) was a press. */
        fun isPress(sinceAwake: Long?, locked: Boolean, screenTimeoutMs: Long, heldFor: Long?): Boolean {
            if (heldFor != null && heldFor >= SETTLE_MS) return true
            if (sinceAwake == null || sinceAwake < 0) return false
            val timeout = if (screenTimeoutMs > 0) screenTimeoutMs else MIN_SCREEN_TIMEOUT_MS
            val window = if (locked) minOf(LOCK_SCREEN_MS, timeout - MARGIN_MS) else timeout - MARGIN_MS
            return sinceAwake < window
        }
    }
}
