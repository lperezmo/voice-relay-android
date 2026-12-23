package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.Action
import com.lperezmo.voicerelay.glyph.LockedCanvas

/** One stop of the Print pill's track ([PrintTrackView]). [spoken] is its action for a screen reader, which cannot draw the V. */
enum class PrintStop(val label: String, val spoken: String) {
    /** A date label for now, like the one tap of earlier versions. */
    DATE("Date", "Print a date label"),

    /** A photo of the food, named by Claude, printed as the label's title ([SnapActivity]). */
    SNAP("Snap", "Take photos and print a label with each dish's name"),

    /** One photo of several things, cropped, listed by Claude, reviewed, then printed after an unlock ([ManyActivity]). */
    MANY("Many", "Take one photo of several things and review their labels before printing"),
}

/** Which stops the track offers, and what the line beside the button says. No Android in here. */
object PrintStops {

    /**
     * The track's stops, left to right: Date always, then Snap and Many when they can work right
     * now: an Anthropic key to name the dish, the camera allowed (it can only be allowed in the
     * app, never from the lock screen), a camera on the phone, and photos left to name before an
     * unlock ([PrintGate.snapsLeft]). With the lock screen's labels used up ([spent]) only Many is
     * left, which prints after an unlock.
     *
     * With Snap missing the track still opens, with Date alone, and a V prints. A tap on the pill
     * never prints by itself, so a stray touch on the lock screen cannot use up a label, and the
     * pill works the same way whether or not Snap is there.
     */
    fun available(
        anthropicKey: Boolean, cameraAllowed: Boolean, hasCamera: Boolean, snapsLeft: Boolean = true, spent: Boolean = false,
    ): List<PrintStop> = buildList {
        val camera = anthropicKey && cameraAllowed && hasCamera && snapsLeft
        if (!spent) add(PrintStop.DATE)
        if (camera && !spent) add(PrintStop.SNAP)
        if (camera) add(PrintStop.MANY)
    }

    const val CANCELLED = "Cancelled, nothing printed"
    const val BUSY = "Still on the last label"
    const val PRINTING_DATE = "Printing a date label…"
    const val NAMING = "Naming the dish…"
    const val SNAP_CANCELLED = "No photo taken, nothing printed"
    const val NO_FOOD = "Could not tell what food that is. Nothing printed"
    const val NO_CAMERA = "The camera did not open. Nothing printed"
    const val NO_KEY = "Snap needs your Anthropic key. Nothing printed"
    /** The viewfinder's shutter, dimmed: no labels or photos left before an unlock. */
    const val UNLOCK_FOR_MORE = "Unlock to print more"
    const val SNAP_CLOSED = "The viewfinder closed. Nothing printed"

    /** What a screen reader says of the track, naming its [stops]. */
    fun trackDescription(stops: List<PrintStop>): String = when (stops.size) {
        0, 1 -> "${stops.firstOrNull()?.spoken ?: "Print a label"}. Hold, dip down, then rise."
        else -> "Print a label. Hold, dip down, slide to " +
            stops.dropLast(1).joinToString(", ") { it.label } + " or " + stops.last().label + ", then rise."
    }

    const val NOTHING_FOUND = "Nothing to label found in that part. Nothing printed"
    const val UNLOCK_TO_FIND = "Unlock to find more items: the photos allowed before an unlock are used up"
    const val NO_KEY_MANY = "Many needs your Anthropic key. Nothing printed"

    /** Claude could not be asked, or did not answer, for Many: [error] is the API's reason or the network's. */
    fun findingFailed(error: String?): String {
        val why = error?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { if (it.length > 60) it.take(59) + "…" else it }
        return if (why == null) "Could not find the items. Nothing printed" else "Could not find the items ($why). Nothing printed"
    }

    /** The viewfinder's counter: photos taken and sent to be named and printed. */
    fun sent(n: Int) = "$n sent"

    fun printingDish(dish: String) = "Printing “$dish”…"

    /** Claude could not be asked, or did not answer: [error] is the API's reason or the network's. */
    fun namingFailed(error: String?): String {
        val why = error?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { if (it.length > 60) it.take(59) + "…" else it }
        return if (why == null) "Could not name the dish. Nothing printed" else "Could not name the dish ($why). Nothing printed"
    }

    /**
     * The line for a print that ended with [outcome]: [dish] for a Snap label, null for a date
     * label, and [remaining] the prints still allowed before an unlock (not said for a failure,
     * which gives its print back), or null with the phone unlocked, where there is no limit.
     */
    fun result(outcome: LabelOutcome, dish: String?, remaining: Int?): String {
        val what = if (dish == null) "a date label" else "“$dish”"
        val kept = if (dish == null) "the label" else what
        val tail = when {
            remaining == null -> ""
            remaining > 0 -> ". $remaining more before you must unlock"
            else -> ". Unlock to print more"
        }
        return when (outcome) {
            LabelOutcome.Printed -> "Printed $what$tail"
            is LabelOutcome.Held -> outcome.line(kept) + tail
            LabelOutcome.Pending -> "Sent $what, still printing$tail"
            is LabelOutcome.Failed -> "Not printed: ${outcome.reason}"
        }
    }
}

/**
 * The Print pill's prints: one stop at a time, each label counted with
 * Glyph's locked prints in [allowance] ([LockedCanvas.shared]), so the lock screen allows the
 * same few before an unlock, whichever stop they come from. A print that does not go out
 * (failed, cancelled, no dish named) is given back. With the phone unlocked nothing is counted
 * and there is no limit; not being told counts as locked. Main thread only, like the allowance. No
 * Android in here.
 *
 * Date is one print ([start], [finish]). Snap is a viewfinder that keeps shooting ([openSnap]):
 * opening it counts nothing, each shot counts one label and one photo ([shoot]), and each shot
 * ends on its own ([shotEnded]). The gate stays busy while the viewfinder is open or a shot's
 * label is still on its way.
 */
class PrintGate(private val allowance: LockedCanvas) {

    sealed class Start {
        /** Go ahead; [remaining] more may print before an unlock, null when unlocked. Hand [ticket] back to [finish] (or [closeSnap]). */
        data class Go(val ticket: Int, val remaining: Int?) : Start()

        /** No prints left before an unlock: [message] says so. */
        data class Refuse(val message: String) : Start()

        /** The last print has not ended yet. */
        data object Busy : Start()
    }

    sealed class Shot {
        /**
         * One photo of an open viewfinder, counted in the allowance's [epoch]; [remaining] more
         * may print before an unlock. Unlocked it is not counted: [NOT_COUNTED] and null.
         */
        data class Go(val id: Int, val epoch: Int, val remaining: Int?) : Shot()

        /** Not taken: [message] says why (no prints or photos left, or the viewfinder is not the open one). */
        data class Refuse(val message: String) : Shot()
    }

    private var ticket = 0
    /** The Date print or Snap viewfinder going on now, 0 for none, and when it last did anything ([start]'s or [shoot]'s now). */
    private var open = 0
    private var since = 0L
    /** The allowance's epoch when the Date print [open] was counted, or [NOT_COUNTED]. */
    private var openEpoch = 0
    /** [open] is a Snap viewfinder, not a Date print. */
    private var snapOpen = false
    private var shotId = 0
    /** Snap shots counted whose label has not ended yet. */
    private val pending = HashSet<Int>()
    /** Photos sent to Claude since the allowance's count last started over ([snapEpoch]). */
    private var snaps = 0
    private var snapEpoch = -1

    /** True once the prints allowed before an unlock are used up: the pill dims. */
    val spent: Boolean get() = allowance.used >= allowance.maxPrints

    /** Labels that may still print before an unlock. */
    val printsLeft: Int get() = (allowance.maxPrints - allowance.used).coerceAtLeast(0)

    /**
     * True while a print is going on: a Date print, an open Snap viewfinder, or a shot whose
     * label has not ended. One that has done nothing for [STALE_MS] (its viewfinder or the
     * process behind it went away without a word) no longer holds up the next; its prints stay
     * counted.
     */
    fun busy(now: Long): Boolean = (open != 0 || pending.isNotEmpty()) && now - since in 0 until STALE_MS

    /** Date was picked at [now]: counts it when [locked] and lets it go, or says why not. */
    fun start(now: Long, locked: Boolean = true): Start {
        if (busy(now)) return Start.Busy
        // A stale one is given up on: its late end changes nothing.
        pending.clear()
        return when (val decision = allowance.onMatch(enabled = true, locked = locked, action = Action.PrintDateLabel)) {
            is LockedCanvas.Decision.Run -> startDate(now, allowance.epoch, decision.remaining)
            is LockedCanvas.Decision.Refuse -> Start.Refuse(decision.message)
            LockedCanvas.Decision.Unlocked -> startDate(now, NOT_COUNTED, null)
        }
    }

    private fun startDate(now: Long, epoch: Int, remaining: Int?): Start.Go {
        open = nextTicket()
        snapOpen = false
        since = now
        openEpoch = epoch
        return Start.Go(open, remaining)
    }

    /**
     * The Date print [ticket] ended. [went] false gives its print back. A ticket that is not the
     * one going on (already ended, or given up on as stale) changes nothing.
     */
    fun finish(ticket: Int, went: Boolean) {
        if (ticket == 0 || ticket != open || snapOpen) return
        open = 0
        since = 0L
        // After an unlock the count started over: nothing of the new one is given back.
        if (!went) allowance.refund(openEpoch)
    }

    /**
     * Snap was picked at [now]: its viewfinder may open. Nothing is counted yet; each shot is.
     * When [locked], refused with no prints or no photos left before an unlock.
     */
    fun openSnap(now: Long, locked: Boolean = true): Start {
        if (busy(now)) return Start.Busy
        pending.clear()
        if (!locked) allowance.onUnlock()
        if (spent) return Start.Refuse(LockedCanvas.capMessage(allowance.maxPrints))
        if (!snapsLeft()) return Start.Refuse(PrintStops.UNLOCK_FOR_MORE)
        open = nextTicket()
        snapOpen = true
        since = now
        return Start.Go(open, if (locked) printsLeft else null)
    }

    /**
     * The shutter of viewfinder [ticket] was pressed at [now]: counts one label and one photo
     * when the phone is [locked] at this moment, or says why not. Hand the shot to [shotEnded] once its label has ended (or the photo failed).
     */
    fun shoot(ticket: Int, now: Long, locked: Boolean = true): Shot {
        if (ticket == 0 || ticket != open || !snapOpen) return Shot.Refuse(PrintStops.SNAP_CLOSED)
        if (locked && !snapsLeft()) return Shot.Refuse(PrintStops.UNLOCK_FOR_MORE)
        return when (val decision = allowance.onMatch(enabled = true, locked = locked, action = Action.PrintDateLabel)) {
            is LockedCanvas.Decision.Run -> {
                countSnap()
                addShot(now, allowance.epoch, decision.remaining)
            }
            is LockedCanvas.Decision.Refuse -> Shot.Refuse(PrintStops.UNLOCK_FOR_MORE)
            LockedCanvas.Decision.Unlocked -> addShot(now, NOT_COUNTED, null)
        }
    }

    private fun addShot(now: Long, epoch: Int, remaining: Int?): Shot.Go {
        since = now
        shotId = if (shotId == Int.MAX_VALUE) 1 else shotId + 1
        pending.add(shotId)
        return Shot.Go(shotId, epoch, remaining)
    }

    /**
     * The label of [shot] ended at [now]. [went] false gives its print back, and [photoSent]
     * false (the camera failed, so Claude never saw it) its photo too. Both only in the epoch
     * they were counted in. A shot already ended, or given up on as stale, changes nothing.
     */
    fun shotEnded(shot: Shot.Go, went: Boolean, photoSent: Boolean, now: Long) {
        if (!pending.remove(shot.id)) return
        since = now
        if (went) return
        allowance.refund(shot.epoch)
        if (!photoSent && snapEpoch == shot.epoch && snaps > 0) snaps--
    }

    /** Viewfinder [ticket] closed. Its shots still on their way keep the gate busy until they end. */
    fun closeSnap(ticket: Int, now: Long) {
        if (ticket == 0 || ticket != open || !snapOpen) return
        open = 0
        snapOpen = false
        since = now
    }

    /** Shots the open viewfinder may still take before an unlock: labels and photos left, whichever is fewer. */
    fun shotsLeft(): Int = minOf(printsLeft, photosLeft())

    /**
     * Whether another photo may go to Claude before an unlock. A photo with no dish in it gives
     * its print back, so without this someone holding the locked phone could keep the camera
     * and the owner's key busy for as long as they liked.
     */
    fun snapsLeft(): Boolean = photosLeft() > 0

    private fun photosLeft(): Int = if (snapEpoch != allowance.epoch) MAX_SNAPS else (MAX_SNAPS - snaps).coerceAtLeast(0)

    /** A photo is going to Claude. */
    fun countSnap() {
        if (snapEpoch != allowance.epoch) {
            snapEpoch = allowance.epoch
            snaps = 0
        }
        snaps++
    }

    private fun nextTicket(): Int {
        ticket = if (ticket == Int.MAX_VALUE) 1 else ticket + 1
        return ticket
    }

    companion object {
        /** Longer than any print or naming takes, the viewfinder's own time limit included. */
        const val STALE_MS = 3 * 60_000L
        /** Photos sent to Claude before an unlock, whether or not they printed. */
        const val MAX_SNAPS = 10
        /** The epoch of a print made with the phone unlocked: never the allowance's, so nothing is given back for it. */
        const val NOT_COUNTED = -1
    }
}
