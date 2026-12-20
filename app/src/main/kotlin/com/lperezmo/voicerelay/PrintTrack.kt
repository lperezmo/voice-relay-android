package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.Action
import com.lperezmo.voicerelay.glyph.LockedCanvas

/** One stop of the Print pill's track ([PrintTrackView]). [spoken] is its action for a screen reader, which cannot draw the V. */
enum class PrintStop(val label: String, val spoken: String) {
    /** A date label for now, like the one tap of earlier versions. */
    DATE("Date", "Print a date label"),

    /** A photo of the food, named by Claude, printed as the label's title ([SnapActivity]). */
    SNAP("Snap", "Take a photo and print a label with the dish's name"),
}

/** Which stops the track offers, and what the line beside the button says. No Android in here. */
object PrintStops {

    /**
     * The track's stops, left to right: Date always, then Snap when it can work right now: an
     * Anthropic key to name the dish, the camera allowed (it can only be allowed in the app, never
     * from the lock screen), a camera on the phone, and photos left to name before an unlock
     * ([PrintGate.snapsLeft]).
     *
     * With Snap missing the track still opens, with Date alone, and a V prints. A tap on the pill
     * never prints by itself, so a stray touch on the lock screen cannot use up a label, and the
     * pill works the same way whether or not Snap is there.
     */
    fun available(anthropicKey: Boolean, cameraAllowed: Boolean, hasCamera: Boolean, snapsLeft: Boolean = true): List<PrintStop> = buildList {
        add(PrintStop.DATE)
        if (anthropicKey && cameraAllowed && hasCamera && snapsLeft) add(PrintStop.SNAP)
    }

    const val CANCELLED = "Cancelled, nothing printed"
    const val BUSY = "Still on the last label"
    const val PRINTING_DATE = "Printing a date label…"
    const val NAMING = "Naming the dish…"
    const val SNAP_CANCELLED = "No photo taken, nothing printed"
    const val NO_FOOD = "Could not tell what food that is. Nothing printed"
    const val NO_CAMERA = "The camera did not open. Nothing printed"
    const val NO_KEY = "Snap needs your Anthropic key. Nothing printed"

    fun printingDish(dish: String) = "Printing “$dish”…"

    /** Claude could not be asked, or did not answer: [error] is the API's reason or the network's. */
    fun namingFailed(error: String?): String {
        val why = error?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { if (it.length > 60) it.take(59) + "…" else it }
        return if (why == null) "Could not name the dish. Nothing printed" else "Could not name the dish ($why). Nothing printed"
    }

    /**
     * The line for a print that ended with [outcome]: [dish] for a Snap label, null for a date
     * label, and [remaining] the prints still allowed before an unlock (not said for a failure,
     * which gives its print back).
     */
    fun result(outcome: LabelOutcome, dish: String?, remaining: Int): String {
        val what = if (dish == null) "a date label" else "“$dish”"
        val kept = if (dish == null) "the label" else what
        val tail = if (remaining > 0) ". $remaining more before you must unlock" else ". Unlock to print more"
        return when (outcome) {
            LabelOutcome.Printed -> "Printed $what$tail"
            LabelOutcome.Held -> "Printer off: $kept prints once it is on$tail"
            LabelOutcome.Pending -> "Sent $what, still printing$tail"
            is LabelOutcome.Failed -> "Not printed: ${outcome.reason}"
        }
    }
}

/**
 * The Print pill's prints on the lock screen: one at a time, each counted with Glyph's locked
 * prints in [allowance] ([LockedCanvas.shared]), so the lock screen allows the same few before
 * an unlock, whichever stop they come from. A print that does not go out (failed, cancelled,
 * no dish named) is given back. Main thread only, like the allowance. No Android in here.
 */
class PrintGate(private val allowance: LockedCanvas) {

    sealed class Start {
        /** Go ahead; [remaining] more may print before an unlock. Hand [ticket] back to [finish]. */
        data class Go(val ticket: Int, val remaining: Int) : Start()

        /** No prints left before an unlock: [message] says so. */
        data class Refuse(val message: String) : Start()

        /** The last print has not ended yet. */
        data object Busy : Start()
    }

    private var ticket = 0
    /** The print going on now, 0 for none, when it started ([start]'s now), and the allowance's epoch then. */
    private var open = 0
    private var since = 0L
    private var openEpoch = 0
    /** Photos sent to Claude since the allowance's count last started over ([snapEpoch]). */
    private var snaps = 0
    private var snapEpoch = -1

    /** True once the prints allowed before an unlock are used up: the pill dims. */
    val spent: Boolean get() = allowance.used >= allowance.maxPrints

    /**
     * True while a print is going on. One that has not ended after [STALE_MS] (its viewfinder
     * or the process behind it went away without a word) no longer holds up the next; its
     * print stays counted.
     */
    fun busy(now: Long): Boolean = open != 0 && now - since in 0 until STALE_MS

    /** A stop was picked at [now] on the locked phone: counts it and lets it go, or says why not. */
    fun start(now: Long): Start {
        if (busy(now)) return Start.Busy
        return when (val decision = allowance.onMatch(enabled = true, locked = true, action = Action.PrintDateLabel)) {
            is LockedCanvas.Decision.Run -> {
                ticket = if (ticket == Int.MAX_VALUE) 1 else ticket + 1
                open = ticket
                since = now
                openEpoch = allowance.epoch
                Start.Go(ticket, decision.remaining)
            }
            is LockedCanvas.Decision.Refuse -> Start.Refuse(decision.message)
            // Never for a locked phone; the caller only starts prints while locked.
            LockedCanvas.Decision.Unlocked -> Start.Refuse(LockedCanvas.UNLOCK_FIRST)
        }
    }

    /**
     * The print [ticket] ended. [went] false gives its print back. A ticket that is not the
     * one going on (already ended, or given up on as stale) changes nothing.
     */
    fun finish(ticket: Int, went: Boolean) {
        if (ticket == 0 || ticket != open) return
        open = 0
        since = 0L
        // After an unlock the count started over: nothing of the new one is given back.
        if (!went) allowance.refund(openEpoch)
    }

    /**
     * Whether another photo may go to Claude before an unlock. A photo with no dish in it gives
     * its print back, so without this someone holding the locked phone could keep the camera
     * and the owner's key busy for as long as they liked.
     */
    fun snapsLeft(): Boolean = snapEpoch != allowance.epoch || snaps < MAX_SNAPS

    /** A photo is going to Claude. */
    fun countSnap() {
        if (snapEpoch != allowance.epoch) {
            snapEpoch = allowance.epoch
            snaps = 0
        }
        snaps++
    }

    companion object {
        /** Longer than any print or naming takes, the viewfinder's own time limit included. */
        const val STALE_MS = 3 * 60_000L
        /** Photos named by Claude before an unlock, whether or not they printed. */
        const val MAX_SNAPS = 10
    }
}
