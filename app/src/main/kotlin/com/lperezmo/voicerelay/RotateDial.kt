package com.lperezmo.voicerelay

import com.lperezmo.voicerelay.glyph.Hold
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The rotate dot's three stops, along its arc from the bottom (0) through the inner side (0.5) to the top (1). */
enum class RotateStop(val t: Float, val label: String, val hold: Hold?) {
    AUTO(0f, "Auto", null),
    UPRIGHT(0.5f, "Upright", Hold.UPRIGHT),
    SIDEWAYS(1f, "Sideways", Hold.SIDEWAYS);

    companion object {
        /** Where the dot rests for what [RotateForcer] holds now: the one source of truth. */
        fun of(hold: Hold?): RotateStop = entries.first { it.hold == hold }

        /** The stop closest to [t]. */
        fun nearest(t: Float): RotateStop = entries.minBy { abs(it.t - t) }
    }
}

/**
 * Where the rotate dot and its arc sit around the dictate button (a [buttonDp] circle in a
 * [ringDp] square window; [dp] is the screen density), in px relative to the
 * button's centre (x to the right, y down). The arc is half a circle on the button's inner side
 * (the side facing the middle of the screen): the bottom is Auto, the inner side Upright, the
 * top Sideways. Its radius clears whichever pills are shown by [CLEAR_DP] past their outer
 * corners, so it shrinks with fewer pills. For a button on the left edge everything is mirrored.
 * Kept free of Android so it can be unit tested, like [PillLayout].
 */
class RotateDial(private val dp: Float, private val ringDp: Int, private val buttonDp: Int) {

    /** The drawn button's radius, in px. */
    val buttonRadius: Float get() = buttonDp / 2f * dp


    /** Which pills ride with the button now. */
    data class Shown(val volume: Boolean, val glyph: Boolean, val timer: Boolean, val brightness: Boolean = false)

    /** A rectangle in px relative to the button's centre. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
        val centreX get() = (left + right) / 2
        val centreY get() = (top + bottom) / 2
        fun overlapsX(o: Box) = left < o.right && o.left < right
        fun overlapsY(o: Box) = top < o.bottom && o.top < bottom
        fun mirrored() = Box(-right, top, -left, bottom)
    }

    data class Point(val x: Float, val y: Float)

    /**
     * What is drawn around the button, for a button on the right edge (the inner side is -x):
     * the button's ring window, and the drawn part of each pill shown. The touch areas of the
     * pills reach further, but the dot's window lies over them.
     */
    fun obstacles(shown: Shown): List<Box> {
        val ring = ringDp / 2f * dp
        val btn = buttonRadius
        val gap = PillLayout.PILL_GAP_DP * dp
        val pillH = PillSkin.PILL_H_DP * dp
        val list = mutableListOf(Box(-ring, -ring, ring, ring))
        if (shown.volume) {
            val half = VolumePillView.PILL_W_DP / 2f * dp
            list += Box(-half, -btn - gap - pillH, half, -btn - gap)
        }
        if (shown.brightness) {
            // A row above the volume pill, or in its place when that is off.
            val half = VolumePillView.PILL_W_DP / 2f * dp
            val bottom = -btn - gap - if (shown.volume) pillH + gap else 0f
            list += Box(-half, bottom - pillH, half, bottom)
        }
        if (shown.glyph) {
            val half = GlyphPillView.PILL_W_DP / 2f * dp
            list += Box(-half, btn + gap, half, btn + gap + pillH)
        }
        if (shown.timer) {
            val inner = btn + PillLayout.TIMER_STUB_GAP_DP * dp
            val half = PillLayout.TIMER_STUB_MAX_H_DP / 2f * dp
            list += Box(-inner - PillLayout.TIMER_STUB_W_DP * dp, -half, -inner, half)
        }
        return list
    }

    /**
     * The arc's radius: [CLEAR_DP] past the farthest corner of the drawn pills, or past the side
     * of the button's ring window with none (so the dot's window stays off the button's).
     */
    fun radius(shown: Shown): Float {
        var far = ringDp / 2f * dp
        // The ring window's own corners are only a touch area; the button drawn in it is round.
        for (b in obstacles(shown).drop(1)) {
            for (x in listOf(b.left, b.right)) for (y in listOf(b.top, b.bottom)) far = maxOf(far, hypot(x, y))
        }
        return far + CLEAR_DP * dp
    }

    /** The angle in degrees (screen coordinates, y down) of [t] along the arc. */
    fun angle(t: Float, onRight: Boolean): Double = if (onRight) 90.0 + 180.0 * t else 90.0 - 180.0 * t

    /** The point at [t] along an arc of [radius]. */
    fun point(t: Float, radius: Float, onRight: Boolean): Point {
        val a = Math.toRadians(angle(t, onRight))
        return Point((radius * cos(a)).toFloat(), (radius * sin(a)).toFloat())
    }

    /**
     * Where along the arc (0 to 1) a finger at (x, y) is. The arc's own side maps around it; on
     * the outer side, the upper half goes to the top and the lower half to the bottom.
     */
    fun tFrom(x: Float, y: Float, onRight: Boolean): Float {
        val mx = if (onRight) x else -x
        var a = Math.toDegrees(atan2(y.toDouble(), mx.toDouble()))
        if (a < 0) a += 360.0
        return when {
            a in 90.0..270.0 -> ((a - 90.0) / 180.0).toFloat()
            a > 270.0 -> 1f
            else -> 0f
        }
    }

    /**
     * The dot's window at rest on [stop]: a [TOUCH_DP] square centred on the dot, pushed outward
     * (down, inward or up) until it covers none of [obstacles], so it never takes a pill's
     * touches or the button's.
     */
    fun touchBox(stop: RotateStop, shown: Shown, onRight: Boolean): Box {
        val r = radius(shown)
        val half = TOUCH_DP / 2f * dp
        // Worked out for the right edge, then mirrored.
        val p = point(stop.t, r, onRight = true)
        var box = Box(p.x - half, p.y - half, p.x + half, p.y + half)
        val hits = obstacles(shown)
        box = when (stop) {
            RotateStop.AUTO -> {
                val edge = hits.filter { it.overlapsX(box) }.maxOf { it.bottom }
                if (box.top < edge) box.copy(top = edge, bottom = edge + 2 * half) else box
            }
            RotateStop.SIDEWAYS -> {
                val edge = hits.filter { it.overlapsX(box) }.minOf { it.top }
                if (box.bottom > edge) box.copy(top = edge - 2 * half, bottom = edge) else box
            }
            RotateStop.UPRIGHT -> {
                val edge = hits.filter { it.overlapsY(box) }.minOf { it.left }
                if (box.right > edge) box.copy(left = edge - 2 * half, right = edge) else box
            }
        }
        return if (onRight) box else box.mirrored()
    }

    /** How far the dot's window reaches above and below the button's centre, at its top and bottom stops. */
    fun reachAbove(shown: Shown): Float = -touchBox(RotateStop.SIDEWAYS, shown, true).top
    fun reachBelow(shown: Shown): Float = touchBox(RotateStop.AUTO, shown, true).bottom

    companion object {
        /** How far past the pills' outer corners the arc runs. */
        const val CLEAR_DP = 10f
        /** The dot's touch target at rest. */
        const val TOUCH_DP = 44f
        /** How long the dot is held still before it can move. */
        const val HOLD_MS = 400L
        /** Moving more than this before the hold is done cancels it. */
        const val SLOP_DP = 10f
        /** Close to the button's middle, the angle jumps about: moves there are ignored. */
        const val DEAD_DP = 11f
        /** How far from a stop (in t) the pull toward it reaches. */
        const val MAGNET = 0.1f
        /** How far from a stop (in t) the finger has entered it, for the tick. */
        const val ZONE = MAGNET * 0.6f

        /** The pull toward each stop: near one, the dot lags toward it, so it is easy to land on. */
        fun magnet(raw: Float): Float {
            for (s in RotateStop.entries) {
                val d = raw - s.t
                if (abs(d) < MAGNET) return s.t + d * abs(d) / MAGNET
            }
            return raw
        }

        /** The stop the finger is right at, or null between stops. */
        fun zone(raw: Float): RotateStop? = RotateStop.entries.firstOrNull { abs(raw - it.t) < ZONE }

        /** Spring stiffness and damping for the snap to a stop, in t per second. */
        const val SPRING_K = 420f
        const val SPRING_C = 26f

        /** One step of the snap toward [target]: the new position and speed after [dt] seconds. */
        fun springStep(t: Float, v: Float, target: Float, dt: Float): Pair<Float, Float> {
            val step = dt.coerceIn(0f, 0.032f)
            val nv = v + (-SPRING_K * (t - target) - SPRING_C * v) * step
            return Pair(t + nv * step, nv)
        }

        /** The snap is over: close enough and slow enough to put the dot on the stop. */
        fun settled(t: Float, v: Float, target: Float): Boolean = abs(t - target) < 0.002f && abs(v) < 0.03f
    }
}

/**
 * The rotate dot's press: hold still for [RotateDial.HOLD_MS] (the ring fills), then drag along
 * the arc; letting go picks the nearest stop. Moving more than the slop, or letting go, before
 * the hold is done cancels it. Positions are px relative to the button's centre; times in ms.
 */
class RotateDotGesture(private val dial: RotateDial, private val dp: Float, private val onRight: Boolean) {

    enum class Phase { IDLE, HOLDING, ARMED }

    enum class Event { NONE, ARMED, CANCELLED, MOVED, ZONE }

    var phase = Phase.IDLE
        private set
    /** Where along the arc the dot is, with the pull toward the stops. */
    var t = 0f
        private set
    /** The stop the finger last entered, for a tick on each new one. */
    var zone: RotateStop? = null
        private set

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    /** A finger went down on the dot resting at [rest]. */
    fun down(x: Float, y: Float, now: Long, rest: RotateStop) {
        phase = Phase.HOLDING
        downX = x
        downY = y
        downAt = now
        t = rest.t
        zone = rest
    }

    /** How far the hold ring has filled, 0 to 1. */
    fun progress(now: Long): Float = when (phase) {
        Phase.IDLE -> 0f
        Phase.ARMED -> 1f
        Phase.HOLDING -> ((now - downAt).toFloat() / RotateDial.HOLD_MS).coerceIn(0f, 1f)
    }

    /** True when the hold has just finished, at [now]: the dot can move. */
    fun tick(now: Long): Boolean {
        if (phase != Phase.HOLDING || now - downAt < RotateDial.HOLD_MS) return false
        phase = Phase.ARMED
        return true
    }

    fun move(x: Float, y: Float, now: Long): Event {
        if (phase == Phase.IDLE) return Event.NONE
        if (phase == Phase.HOLDING) {
            if (hypot(x - downX, y - downY) > RotateDial.SLOP_DP * dp) {
                phase = Phase.IDLE
                return Event.CANCELLED
            }
            return if (tick(now)) Event.ARMED else Event.NONE
        }
        if (hypot(x, y) < RotateDial.DEAD_DP * dp) return Event.NONE
        val raw = dial.tFrom(x, y, onRight)
        t = RotateDial.magnet(raw)
        val z = RotateDial.zone(raw)
        if (z != null && z != zone) {
            zone = z
            return Event.ZONE
        }
        return Event.MOVED
    }

    /** The finger lifted: the stop to snap to, or null when the hold was not done (nothing changes). */
    fun up(now: Long): RotateStop? {
        tick(now)
        val armed = phase == Phase.ARMED
        phase = Phase.IDLE
        return if (armed) RotateStop.nearest(t) else null
    }

    fun cancel() {
        phase = Phase.IDLE
    }
}
