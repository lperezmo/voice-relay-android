package com.lperezmo.voicerelay

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The five stops on the volume track above the dictate button. Levels are
 * percentages of each stream's maximum, in [VolumeMath.STREAM_NAMES] order:
 * system, notifications, ringtone, media. Alarms and calls are never touched,
 * so a zero preset cannot swallow an alarm. The assistant stream is left out
 * because Android only lets system apps set it (MODIFY_AUDIO_ROUTING).
 */
enum class VolumePreset(
    val short: String,
    val label: String,
    val color: Int,
    val percents: IntArray,
    val ringer: Ringer,
    val dnd: Boolean,
) {
    DND("DND", "Silent + DND", 0xFF8B80F0.toInt(), intArrayOf(0, 0, 0, 0), Ringer.SILENT, dnd = true),
    /**
     * No sound and no vibration, with DND off and the screen left alone. Only media is really put
     * at 0; the silent ringer mutes the rest (see [VolumeMath.setsStream]).
     */
    SILENT("Sil", "Silent", 0xFF5E5A86.toInt(), intArrayOf(0, 0, 0, 0), Ringer.SILENT, dnd = false),
    MUTE("Mute", "Mute", 0xFFA3A3AB.toInt(), intArrayOf(0, 0, 0, 0), Ringer.VIBRATE, dnd = false),
    MEDIUM("Med", "Medium", 0xFF3FB68B.toInt(), intArrayOf(40, 40, 40, 5), Ringer.NORMAL, dnd = false),
    LOUD("Loud", "Loud", 0xFFF2994A.toInt(), intArrayOf(100, 100, 100, 20), Ringer.NORMAL, dnd = false);

    enum class Ringer { NORMAL, VIBRATE, SILENT }
}

/** What the pill shows: a preset, or custom, which no preset sets. */
enum class PillState(val short: String, val label: String, val color: Int, val preset: VolumePreset?) {
    DND("DND", "Silent + DND", VolumePreset.DND.color, VolumePreset.DND),
    /** Picked, or what is left when the DND hour runs out: DND is off and the volumes stay at 0. */
    SILENT("Sil", "Silent", VolumePreset.SILENT.color, VolumePreset.SILENT),
    MUTE("Mute", "Mute", VolumePreset.MUTE.color, VolumePreset.MUTE),
    MEDIUM("Med", "Medium", VolumePreset.MEDIUM.color, VolumePreset.MEDIUM),
    LOUD("Loud", "Loud", VolumePreset.LOUD.color, VolumePreset.LOUD),
    /** A volume was changed by hand, so no preset matches. */
    CUSTOM("Cust", "Custom", 0xFF6B6E75.toInt(), null);

    /**
     * How many of the pill's four level bars are lit, so the preset reads without its colour:
     * none for DND and silent, one for Mute, two for Medium, all four for Loud. A custom
     * volume lights none; its label says it.
     */
    val bars: Int get() = when (this) {
        DND, SILENT, CUSTOM -> 0
        MUTE -> 1
        MEDIUM -> 2
        LOUD -> 4
    }

    companion object {
        const val BARS = 4
    }
}

/** Preset arithmetic, kept free of Android so it can be unit tested. */
object VolumeMath {
    val STREAM_NAMES = listOf("System", "Notifications", "Ringtone", "Media")
    private val MEDIA = STREAM_NAMES.indexOf("Media")

    /**
     * [percent] of [max] in whole steps. Anything above 0% gets at least one
     * step, since 0 is off: 5% of a 15-step stream is 1, not 0.
     */
    fun steps(percent: Int, max: Int): Int = when {
        max <= 0 || percent <= 0 -> 0
        else -> (percent * max / 100.0).roundToInt().coerceIn(1, max)
    }

    /**
     * Whether [preset] sets stream [i] itself. Silent sets only media: the silent ringer mutes
     * the rest, and putting the ringtone at 0 first would make the phone buzz and leave it on vibrate.
     */
    fun setsStream(preset: VolumePreset, i: Int): Boolean = preset != VolumePreset.SILENT || i == MEDIA

    /**
     * Whether the ringer goes to normal before anything else. Medium and Loud need it, or Android
     * pins the ringtone and notification streams at 0. Silent needs it because Android keeps a second,
     * hidden ringer mode: going from vibrate straight to silent can leave that one on vibrate.
     */
    fun startsFromNormal(preset: VolumePreset): Boolean =
        preset.ringer == VolumePreset.Ringer.NORMAL || preset == VolumePreset.SILENT

    /** Target level per stream. A stream the phone does not have ([maxes] below 0) gets -1. */
    fun levelsFor(preset: VolumePreset, maxes: IntArray): IntArray =
        IntArray(maxes.size) { i -> if (maxes[i] < 0) -1 else steps(preset.percents[i], maxes[i]) }

    /**
     * Reads the phone's state back as a pill state. Streams the phone does not
     * have (-1) are ignored. Medium and Loud also ignore media, since the
     * volume keys change it all the time; DND and Mute count it, so they only
     * show when the phone is fully silent. DND on with anything but silence is
     * someone else's DND, so it reads as custom rather than claiming a preset.
     * Silent only needs media at 0: a silent ringer already mutes the other streams.
     */
    fun classify(levels: IntArray, maxes: IntArray, dndOn: Boolean, ringer: VolumePreset.Ringer): PillState {
        val known = levels.indices.filter { maxes[it] >= 0 }
        if (known.all { levels[it] == 0 }) return when {
            dndOn -> PillState.DND
            ringer == VolumePreset.Ringer.SILENT -> PillState.SILENT
            else -> PillState.MUTE
        }
        if (dndOn) return PillState.CUSTOM
        if (ringer == VolumePreset.Ringer.SILENT && levels[MEDIA] <= 0) return PillState.SILENT
        if (ringer != VolumePreset.Ringer.NORMAL) return PillState.CUSTOM
        for (state in listOf(PillState.MEDIUM, PillState.LOUD)) {
            val want = levelsFor(state.preset!!, maxes)
            if (known.all { it == MEDIA || levels[it] == want[it] }) return state
        }
        return PillState.CUSTOM
    }
}

/**
 * Where the stops sit on a V track ([VTrackView]) and which one is under the finger, in dp
 * along the track: [count] stops, the first [firstDp] in, then one every [stepDp]. The rail
 * between them is a row of ticks every [railStepDp]. The volume track and the timer track
 * share the gesture and the drawing; only these numbers differ.
 */
class TrackStops(val count: Int, val firstDp: Float, val stepDp: Float, val railStepDp: Float) {

    fun xDp(i: Int): Float = firstDp + stepDp * i

    /** The stop nearest [xDp]; past either end, the end stop. */
    fun at(xDp: Float): Int = ((xDp - firstDp) / stepDp).roundToInt().coerceIn(0, count - 1)

    companion object {
        /** DND, Sil, Mute, Med, Loud on the 262 dp track; a tick every 12 dp lands on each stop. */
        val VOLUME = TrackStops(5, 35f, 48f, 12f)
        /** 5m, 10m, 15m, 30m, Own on the same 262 dp track; a tick every 12 dp lands on each stop. */
        val TIMER = TrackStops(5, 35f, 48f, 12f)
        /** The same with a sixth stop, Say, when [AppSettings.timerSayStop] is on; a tick every 10 dp lands on each stop. */
        val TIMER_SAY = TrackStops(6, 31f, 40f, 10f)

        /**
         * The target track's stops (this phone and the computers that answer), [count] of them,
         * spread evenly about the middle of the same 262 dp track, at most 120 dp apart.
         */
        fun target(count: Int): TrackStops {
            val n = count.coerceAtLeast(1)
            val step = if (n == 1) 120f else minOf(120f, (200f / (n - 1) / 10f).toInt() * 10f)
            return TrackStops(n, 131f - step * (n - 1) / 2f, step, 10f)
        }
    }
}

/**
 * The down-then-up stroke that picks a preset: press, dip down past [dip] to
 * unlock, slide sideways to a stop, then come back up [rise] from the lowest
 * point to apply it. The stop is the one under the finger when the rise
 * completes. A tap, a sideways swipe with no dip, or dipping and letting go
 * applies nothing.
 */
class VGesture(
    private val dip: Float,
    private val rise: Float,
    private val slop: Float,
    private val stopAt: (Float) -> Int,
) {
    enum class Phase { IDLE, ARMED, UNLOCKED, DONE }
    enum class End { TAP, CANCELLED, COMMITTED }

    var phase = Phase.IDLE
        private set
    var target = 0
        private set

    private var startX = 0f
    private var startY = 0f
    private var lowY = 0f
    private var moved = 0f

    fun down(x: Float, y: Float, current: Int) {
        phase = Phase.ARMED
        target = current
        startX = x; startY = y; lowY = y
        moved = 0f
    }

    /** Returns the stop to apply, exactly once, when the rise completes. */
    fun move(x: Float, y: Float): Int? {
        if (phase == Phase.IDLE || phase == Phase.DONE) return null
        moved = max(moved, hypot(x - startX, y - startY))
        if (phase == Phase.ARMED && y - startY > dip) {
            phase = Phase.UNLOCKED
            lowY = y
        }
        if (phase != Phase.UNLOCKED) return null
        lowY = max(lowY, y)
        target = stopAt(x)
        if (lowY - y > rise) {
            phase = Phase.DONE
            return target
        }
        return null
    }

    fun up(): End {
        val end = when {
            phase == Phase.DONE -> End.COMMITTED
            moved < slop -> End.TAP
            else -> End.CANCELLED
        }
        phase = Phase.IDLE
        return end
    }
}
