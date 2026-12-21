package com.lperezmo.voicerelay

import org.json.JSONObject
import java.time.LocalDateTime

/**
 * The crop rectangle on Snap many's photo, as fractions 0..1 of the photo's width and height
 * (origin top-left). The screen drags its corners and moves it whole; only what is inside goes
 * to Claude ([pixels]). No Android in here.
 */
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    enum class Part { NONE, INSIDE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /** The whole rectangle moved by ([dx], [dy]), kept inside the photo at the same size. */
    fun moved(dx: Float, dy: Float): CropRect {
        val x = (left + dx).coerceIn(0f, 1f - width)
        val y = (top + dy).coerceIn(0f, 1f - height)
        return CropRect(x, y, x + width, y + height)
    }

    /**
     * [corner] dragged by ([dx], [dy]): kept inside the photo, and never smaller than [minW] x
     * [minH] (the opposite corner stays put).
     */
    fun dragged(corner: Part, dx: Float, dy: Float, minW: Float, minH: Float): CropRect {
        // A minimum bigger than there is room for (a tiny photo on screen) is as much as fits.
        fun low(v: Float, far: Float, min: Float) = v.coerceIn(0f, maxOf(0f, minOf(far - min, far)))
        fun high(v: Float, near: Float, min: Float) = v.coerceIn(minOf(1f, maxOf(near + min, near)), 1f)
        return when (corner) {
            Part.TOP_LEFT -> copy(left = low(left + dx, right, minW), top = low(top + dy, bottom, minH))
            Part.TOP_RIGHT -> copy(right = high(right + dx, left, minW), top = low(top + dy, bottom, minH))
            Part.BOTTOM_LEFT -> copy(left = low(left + dx, right, minW), bottom = high(bottom + dy, top, minH))
            Part.BOTTOM_RIGHT -> copy(right = high(right + dx, left, minW), bottom = high(bottom + dy, top, minH))
            Part.INSIDE -> moved(dx, dy)
            Part.NONE -> this
        }
    }

    /**
     * What a finger at ([x], [y]) (fractions of the photo) takes hold of: a corner within
     * [slopX], [slopY] of it (the nearest), else the inside, else nothing.
     */
    fun hit(x: Float, y: Float, slopX: Float, slopY: Float): Part {
        val corners = listOf(
            Part.TOP_LEFT to (left to top), Part.TOP_RIGHT to (right to top),
            Part.BOTTOM_LEFT to (left to bottom), Part.BOTTOM_RIGHT to (right to bottom),
        )
        val near = corners
            .filter { (_, p) -> kotlin.math.abs(x - p.first) <= slopX && kotlin.math.abs(y - p.second) <= slopY }
            .minByOrNull { (_, p) -> (x - p.first) * (x - p.first) / (slopX * slopX) + (y - p.second) * (y - p.second) / (slopY * slopY) }
        if (near != null) return near.first
        return if (x in left..right && y in top..bottom) Part.INSIDE else Part.NONE
    }

    /** This rectangle in a [w] x [h] px photo, as (x, y, width, height), inside it and at least 1 px. */
    fun pixels(w: Int, h: Int): IntArray {
        val x = (left * w).toInt().coerceIn(0, maxOf(0, w - 1))
        val y = (top * h).toInt().coerceIn(0, maxOf(0, h - 1))
        val r = kotlin.math.ceil(right * w).toInt().coerceIn(x + 1, maxOf(x + 1, w))
        val b = kotlin.math.ceil(bottom * h).toInt().coerceIn(y + 1, maxOf(y + 1, h))
        return intArrayOf(x, y, r - x, b - y)
    }

    companion object {
        /** Where the crop starts: a little in from the photo's edges, so the corners are easy to find. */
        const val INSET = 0.06f
        val START = CropRect(INSET, INSET, 1f - INSET, 1f - INSET)
    }
}

/**
 * Where an image of [imageW] x [imageH] sits when fitted, whole and centred, in a view of
 * [viewW] x [viewH]: its top-left corner and its scale. Both ways between view pixels and
 * fractions of the image.
 */
data class FitFrame(val left: Float, val top: Float, val scale: Float, val imageW: Int, val imageH: Int) {
    val width: Float get() = imageW * scale
    val height: Float get() = imageH * scale

    fun toImageX(viewX: Float): Float = if (width <= 0f) 0f else (viewX - left) / width
    fun toImageY(viewY: Float): Float = if (height <= 0f) 0f else (viewY - top) / height
    fun toViewX(fx: Float): Float = left + fx * width
    fun toViewY(fy: Float): Float = top + fy * height

    companion object {
        fun of(imageW: Int, imageH: Int, viewW: Float, viewH: Float): FitFrame {
            if (imageW <= 0 || imageH <= 0 || viewW <= 0f || viewH <= 0f) return FitFrame(0f, 0f, 0f, imageW, imageH)
            val scale = minOf(viewW / imageW, viewH / imageH)
            return FitFrame((viewW - imageW * scale) / 2f, (viewH - imageH * scale) / 2f, scale, imageW, imageH)
        }
    }
}

/**
 * One row of Snap many's review: an item Claude found, as Luis leaves it. [copies] is how many
 * labels it prints (its count to start with, within Fridge Labels' limit). Main thread only.
 */
class ManyRow(
    val number: Int, name: String, var opened: Boolean, var copies: Int, var on: Boolean, val box: ManyNamer.Box?,
    /** How many Claude counted, which may be more than one label prints copies of. */
    val found: Int = copies,
) {
    var name: String = name
        set(value) {
            field = value
            edited = true
        }
    /** Changed by hand since Claude's answer, so Cancel can ask before it throws that away. */
    var edited = false

    /** The name that goes on the label, or null with none: such a row prints nothing. */
    val label: String? get() = ManyPlan.labelName(name)
}

/** The rules of Snap many's review and print run. No Android in here. */
object ManyPlan {
    /** Fridge Labels' most copies of one label (its PrintRequest.MAX_COPIES). */
    const val MAX_COPIES = 5
    /** Fridge Labels keeps at most this many labels while the printer is off (its HeldPrint.MAX_HELD); more push out the oldest. */
    const val MAX_HELD = 10

    const val TURN_ON = "Turn the printer on first"

    fun rows(items: List<ManyNamer.Item>): List<ManyRow> = items.mapIndexed { i, it ->
        ManyRow(i + 1, it.name, it.opened, it.count.coerceIn(1, MAX_COPIES), on = true, box = it.box, found = it.count)
    }

    /** A note for a row that found more than Fridge Labels prints of one label, or null. */
    fun foundNote(row: ManyRow): String? =
        if (row.found > MAX_COPIES) "${row.found} found; $MAX_COPIES copies is the most per print" else null

    /** A typed name tidied for the label, at most Fridge Labels' 40 characters; null when blank. */
    fun labelName(raw: String): String? {
        val one = raw.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim()
        if (one.isEmpty()) return null
        return one.take(DishNamer.MAX_CHARS).trim()
    }

    /** The rows that print, in order: switched on and named. */
    fun printing(rows: List<ManyRow>): List<ManyRow> = rows.filter { it.on && it.label != null }

    /** Labels the run prints: copies of every row that prints. */
    fun labels(rows: List<ManyRow>): Int = printing(rows).sumOf { it.copies }

    /** The kind chip on a row: both kinds print the photo's date and time, an opened product's after "Opened". */
    fun kindText(opened: Boolean): String = if (opened) "Opened + time" else "Date + time"

    const val KIND_SPOKEN = "Label kind: tap to switch between date and time, and Opened with the time"

    fun printButton(labels: Int): String = when (labels) {
        0 -> "Nothing to print"
        1 -> "Print 1 label"
        else -> "Print $labels labels"
    }

    /** The spec Fridge Labels prints (or previews) for [row], with [copies] (1 for a preview). */
    fun spec(row: ManyRow, takenAt: LocalDateTime, copies: Int = row.copies): JSONObject? {
        val name = row.label ?: return null
        return FridgeLabels.namedLabel(DishNamer.Named(name, row.opened), takenAt).put("copies", copies.coerceIn(1, MAX_COPIES))
    }

    /**
     * Whether [entries] more prints may go to Fridge Labels, which keeps [held] already: null
     * when they may, else why not. Each print is one entry in its queue whatever its copies.
     * Fridge Labels' status does not say whether the printer is on, so [printerOff] is a
     * guess: labels already kept (they would have printed once it came on), or one kept just
     * now in this run. Only then can the queue fill, and a full queue drops its oldest label,
     * so the run is not sent at all.
     */
    fun fit(entries: Int, held: Int, printerOff: Boolean): String? {
        if (!printerOff || entries <= 0) return null
        val room = (MAX_HELD - held).coerceAtLeast(0)
        if (entries <= room) return null
        val kept = if (held == 1) "1 label" else "$held labels"
        return if (room == 0) "$TURN_ON: Fridge Labels already keeps $kept, its most"
        else "$TURN_ON: Fridge Labels keeps $kept and has room for $room more"
    }

    /**
     * A label of the run was kept ([held]), with [rest] still to send and Fridge Labels now
     * keeping [heldNow]: null to go on, else why the rest stays unsent. A printer that is off
     * keeps taking labels while they fit ([fit]); one with a problem to fix (lid open, roll
     * out) gets no more until it is fixed.
     */
    fun afterHeld(held: LabelOutcome.Held, rest: Int, heldNow: Int): String? = when {
        rest <= 0 -> null
        !held.auto -> "${held.reason}: fix that, then print the rest"
        else -> fit(rest, heldNow, printerOff = true)
    }

    /**
     * Whether to ask Fridge Labels again how many labels it keeps before sending the [rest]
     * of the run, now that a label ended with [outcome] and [stillPrinting] of the run's
     * labels came back still printing. A label kept just now, or one still printing (which
     * Fridge Labels may keep once it ends, without the run hearing of it), can fill its queue.
     * A label that printed shows the printer is on, so the run goes on without asking.
     */
    fun recheck(outcome: LabelOutcome, stillPrinting: Int, rest: Int): Boolean =
        rest > 0 && outcome != LabelOutcome.Printed && (outcome is LabelOutcome.Held || stillPrinting > 0)

    /**
     * Labels sent since the last one Fridge Labels answered as printed or kept, after a reply
     * of [outcome] with [inFlight] before it. Fridge Labels prints in order, so a printed or
     * kept answer means every label sent before it has ended; one still printing is still in
     * its hands, and so may be any before a failure (which may not have reached its queue).
     */
    fun inFlight(outcome: LabelOutcome, inFlight: Int): Int = when (outcome) {
        LabelOutcome.Printed, is LabelOutcome.Held -> 0
        LabelOutcome.Pending -> inFlight + 1
        is LabelOutcome.Failed -> inFlight
    }

    /** Fridge Labels' queue as the run sees it: labels it [kept], and labels it is still [printing] (any of which it may yet keep). */
    data class Queue(val kept: Int, val printing: Int)

    /**
     * Fridge Labels' queue now. Its status ([asked]) counts the labels it keeps, but not the
     * [inFlight] ones it is still printing. Without an answer: the run's own [counted] kept
     * labels plus every one it got back [stillPrinting], all as kept, to stay on the safe side.
     */
    fun queueNow(asked: Int?, counted: Int, stillPrinting: Int, inFlight: Int): Queue =
        if (asked != null) Queue(asked, inFlight) else Queue(counted + stillPrinting, 0)

    const val BUSY = "Fridge Labels is still printing earlier labels: print the rest once those are out"

    /**
     * Whether the [rest] of the run goes on after a label ended with [outcome], with Fridge
     * Labels' queue at [queue]: null to go on, else why it stays unsent. A label kept just now
     * means the printer is probably off, so the whole rest has to fit ([afterHeld]). A printed
     * label shows the printer is on. Otherwise only the next label has to fit: the run asks
     * again after it ([recheck]). A "Busy" refusal means earlier labels are still waiting, and
     * every later label would be refused the same way.
     */
    fun afterOutcome(outcome: LabelOutcome, rest: Int, queue: Queue): String? = when {
        rest <= 0 || outcome == LabelOutcome.Printed -> null
        outcome is LabelOutcome.Held -> afterHeld(outcome, rest, queue.kept + queue.printing)
        outcome is LabelOutcome.Failed && outcome.reason.startsWith("Busy") -> BUSY
        else -> full(queue)
    }

    /** Why no more labels are sent while Fridge Labels' [queue] is full: null while one more fits. */
    fun full(queue: Queue): String? {
        if (queue.kept + queue.printing < MAX_HELD) return null
        val parts = listOfNotNull(
            if (queue.kept > 0) "keeps " + (if (queue.kept == 1) "1 label" else "${queue.kept} labels") else null,
            if (queue.printing > 0) "is still printing ${queue.printing}" else null,
        )
        return "Fridge Labels ${parts.joinToString(" and ")}, as many as it holds: print the rest once those are out"
    }

    /** A row's line once its print ended with [outcome]. */
    fun result(outcome: LabelOutcome): String = when (outcome) {
        LabelOutcome.Printed -> "Printed"
        is LabelOutcome.Held -> if (outcome.auto) "Kept: prints once the printer is on" else "Kept: ${outcome.reason}, tap Retry in Fridge Labels"
        LabelOutcome.Pending -> "Sent, still printing"
        is LabelOutcome.Failed -> "Not printed: ${outcome.reason}"
    }

    const val NOT_SENT = "Not sent"

    /**
     * The line after a run: how many printed, are still printing, were kept and failed (of
     * those sent). A print still going when Fridge Labels stopped waiting is not counted as
     * printed: how it ends is only in Fridge Labels' notification.
     */
    fun summary(outcomes: List<LabelOutcome>, notSent: Int): String {
        val printed = outcomes.count { it == LabelOutcome.Printed }
        val pending = outcomes.count { it == LabelOutcome.Pending }
        val kept = outcomes.count { it is LabelOutcome.Held }
        val failed = outcomes.count { it is LabelOutcome.Failed }
        val parts = buildList {
            if (printed > 0) add("$printed printed")
            if (pending > 0) add("$pending still printing")
            if (kept > 0) add("$kept kept")
            if (failed > 0) add("$failed failed")
            if (notSent > 0) add("$notSent not sent")
        }
        return if (parts.isEmpty()) "Nothing printed" else parts.joinToString(", ").replaceFirstChar { it.uppercaseChar() }
    }
}
