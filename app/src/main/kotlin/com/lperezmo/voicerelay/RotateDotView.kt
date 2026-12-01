package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

/**
 * The rotate dot at rest: a small dot in its stop's colour (mint on Auto, amber when held) in its own small touch window
 * ([RotateDial.touchBox]). Holding it fills a ring around it; once full, [RotateDialView] takes
 * over the drawing while the finger slides. The touches stay with this window wherever the finger
 * goes, so the arc needs no touch area of its own. Positions handed to [gesture] are px relative to
 * the button's centre, which sits at [centreX], [centreY] in this view.
 */
@SuppressLint("ViewConstructor")
class RotateDotView(context: Context, private val gesture: () -> RotateDotGesture) : View(context) {

    private val dp = context.resources.displayMetrics.density

    /** The button's centre and the dot's middle, in this view's coordinates. */
    var centreX = 0f
    var centreY = 0f
    var dotX = 0f
    var dotY = 0f
    /** Where the dot rests now, which also gives the hold ring its colour. */
    var rest = RotateStop.AUTO
        set(v) { field = v; contentDescription = describe(v); invalidate() }
    /** While the dial draws the dot (armed and snapping), this one is not drawn. */
    var handedOver = false
        set(v) { field = v; invalidate() }

    var onDown: (() -> Unit)? = null
    var onArmed: (() -> Unit)? = null
    var onMove: ((t: Float, zone: Boolean) -> Unit)? = null
    /** The finger lifted or the gesture was cancelled: the stop picked, or null when the hold was not done ([moved]: it moved too soon). */
    var onEnd: ((stop: RotateStop?, moved: Boolean) -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_REST_FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
        color = COLOR_REST_EDGE
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()
    private var holding = false

    private val frame = object : Runnable {
        override fun run() {
            val g = gesture()
            if (!holding || g.phase != RotateDotGesture.Phase.HOLDING) {
                holding = false
                invalidate()
                return
            }
            if (g.tick(SystemClock.uptimeMillis())) {
                holding = false
                onArmed?.invoke()
            } else {
                postOnAnimation(this)
            }
            invalidate()
        }
    }

    init {
        isHapticFeedbackEnabled = true
        contentDescription = describe(rest)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val g = gesture()
        val x = event.x - centreX
        val y = event.y - centreY
        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                g.down(x, y, now, rest)
                holding = true
                onDown?.invoke()
                postOnAnimation(frame)
            }
            MotionEvent.ACTION_MOVE -> when (g.move(x, y, now)) {
                RotateDotGesture.Event.CANCELLED -> stopHolding(null, moved = true)
                RotateDotGesture.Event.ARMED -> {
                    holding = false
                    onArmed?.invoke()
                }
                RotateDotGesture.Event.MOVED -> onMove?.invoke(g.t, false)
                RotateDotGesture.Event.ZONE -> onMove?.invoke(g.t, true)
                RotateDotGesture.Event.NONE -> {}
            }
            MotionEvent.ACTION_UP -> {
                // Already ended (moved too soon, or cancelled from outside): its message stands.
                if (g.phase == RotateDotGesture.Phase.IDLE) {
                    stopHolding(null, moved = false, quiet = true)
                    return true
                }
                val wasArmed = g.phase == RotateDotGesture.Phase.ARMED
                val stop = g.up(now)
                // Lifted right as the hold finished: it armed, but nothing moved, so nothing changes.
                stopHolding(if (wasArmed) stop else null, moved = false, quiet = !wasArmed && stop != null)
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasArmed = g.phase == RotateDotGesture.Phase.ARMED
                g.cancel()
                // Taken away (a rotation, the buttons hidden): back to where it rests, quietly.
                stopHolding(if (wasArmed) rest else null, moved = false, quiet = true)
            }
        }
        return true
    }

    private fun stopHolding(stop: RotateStop?, moved: Boolean, quiet: Boolean = false) {
        holding = false
        removeCallbacks(frame)
        invalidate()
        if (stop != null) onEnd?.invoke(stop, false)
        else if (!quiet) onEnd?.invoke(null, moved)
    }

    override fun onDetachedFromWindow() {
        holding = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (handedOver) return
        val r = RotateDialView.DOT_REST_DP * dp
        fill.color = (RotateDialView.tone(rest) and 0x00FFFFFF) or (REST_ALPHA shl 24)
        canvas.drawCircle(dotX, dotY, r, fill)
        canvas.drawCircle(dotX, dotY, r - 0.5f * dp, edge)
        val k = if (holding) gesture().progress(SystemClock.uptimeMillis()) else 0f
        if (k > 0f) {
            ring.color = RotateDialView.tone(rest)
            val rr = RotateDialView.HOLD_RING_DP * dp
            oval.set(dotX - rr, dotY - rr, dotX + rr, dotY + rr)
            canvas.drawArc(oval, -90f, 360f * k, false, ring)
        }
    }

    private fun describe(stop: RotateStop) =
        "Screen rotation: ${RotateDialView.say(stop)}. Hold, then slide around the button to change it."

    companion object {
        /** At rest the dot shows its stop's colour (mint on Auto, amber when held), a little see-through. */
        const val REST_ALPHA = 0xD9
        const val COLOR_REST_FILL = 0xD95FE3B0.toInt()
        /** A dark edge so the dot stands out on light screens too. */
        const val COLOR_REST_EDGE = 0x990B0D12.toInt()
    }
}

/**
 * The rotate dot's arc while it is held: a dotted track around the inner side of the button, the
 * three stops and their labels, and the dot in colour (mint on Auto, amber on Upright and
 * Sideways). It takes no touches; [RotateDotView] keeps them. The button's centre is the middle of
 * this view. Letting go springs the dot to its stop ([snapTo]).
 */
class RotateDialView(context: Context, private val dial: RotateDial) : View(context) {

    private val dp = context.resources.displayMetrics.density

    var radius = 0f
    var onRight = true
    /** Where along the arc the dot is, 0 to 1. */
    var t = 0f
        set(v) { field = v; invalidate() }

    private var v = 0f
    private var target: RotateStop? = null
    private var last = 0L
    private var onSettled: (() -> Unit)? = null

    private val scrim = Paint(Paint.ANTI_ALIAS_FLAG)
    private var scrimFor = -1f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * dp
        strokeCap = Paint.Cap.ROUND
        color = COLOR_TRACK
        pathEffect = DashPathEffect(floatArrayOf(0.8f * dp, 4f * dp), 0f)
    }
    private val progress = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val stopFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_STOP_FILL }
    private val stopEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, LABEL_SP, context.resources.displayMetrics)
        typeface = PillSkin.MEDIUM
    }
    private val halo = Paint(label).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * dp
        strokeJoin = Paint.Join.ROUND
        color = COLOR_HALO
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * dp
        color = COLOR_HALO
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Springs the dot to [stop], then calls [then]. */
    fun snapTo(stop: RotateStop, then: () -> Unit) {
        target = stop
        onSettled = then
        last = SystemClock.uptimeMillis()
        postOnAnimation(stepper)
    }

    private val stepper = object : Runnable {
        override fun run() {
            val goal = target ?: return
            val now = SystemClock.uptimeMillis()
            val (nt, nv) = RotateDial.springStep(t, v, goal.t, (now - last) / 1000f)
            last = now
            v = nv
            if (RotateDial.settled(nt, nv, goal.t)) {
                t = goal.t
                v = 0f
                target = null
                onSettled?.also { onSettled = null }?.invoke()
            } else {
                t = nt
                postOnAnimation(this)
            }
        }
    }

    override fun onDetachedFromWindow() {
        target = null
        onSettled = null
        removeCallbacks(stepper)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val near = RotateStop.nearest(t)
        val tone = tone(near)

        // A soft dark ring behind the arc so it reads on any app; clear over the button itself.
        if (scrimFor != radius) {
            val outer = radius + SCRIM_PAST_DP * dp
            val inner = dial.buttonRadius / outer
            scrim.shader = RadialGradient(
                cx, cy, outer,
                intArrayOf(0, COLOR_SCRIM, COLOR_SCRIM, 0),
                floatArrayOf(inner, inner + 0.08f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            scrimFor = radius
        }
        canvas.drawCircle(cx, cy, radius + SCRIM_PAST_DP * dp, scrim)

        // The track, then the part travelled in the tone of the nearest stop.
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        val start = 90f
        val sweep = if (onRight) 180f else -180f
        canvas.drawArc(oval, start, sweep, false, track)
        if (t > 0.001f) {
            progress.color = tone
            canvas.drawArc(oval, start, sweep * t.coerceIn(0f, 1f), false, progress)
        }

        for (s in RotateStop.entries) {
            val p = dial.point(s.t, radius, onRight)
            val x = cx + p.x
            val y = cy + p.y
            val on = s == near
            stopEdge.color = if (on) tone else COLOR_STOP_EDGE
            stopEdge.strokeWidth = (if (on) 1.6f else 1.2f) * dp
            canvas.drawCircle(x, y, STOP_DP * dp, stopFill)
            canvas.drawCircle(x, y, STOP_DP * dp, stopEdge)
            // The label sits on the inner side of its stop, so it never runs off the screen's edge.
            label.color = if (on) COLOR_LABEL_ON else COLOR_LABEL
            val w = label.measureText(s.label)
            val gap = LABEL_GAP_DP * dp
            val lx = if (onRight) x - gap - w else x + gap
            val ly = y - (label.ascent() + label.descent()) / 2f
            canvas.drawText(s.label, lx, ly, halo)
            canvas.drawText(s.label, lx, ly, label)
        }

        // The dot, grown and in colour, with a soft glow.
        val p = dial.point(t, radius, onRight)
        val kx = cx + p.x
        val ky = cy + p.y
        glow.shader = RadialGradient(kx, ky, GLOW_DP * dp, intArrayOf((tone and 0xFFFFFF) or 0x73000000, tone and 0xFFFFFF), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(kx, ky, GLOW_DP * dp, glow)
        knob.color = tone
        canvas.drawCircle(kx, ky, DOT_ARMED_DP * dp, knob)
        canvas.drawCircle(kx, ky, DOT_ARMED_DP * dp, knobEdge)
    }

    companion object {
        const val DOT_REST_DP = 5f
        const val DOT_ARMED_DP = 7f
        const val GLOW_DP = 12f
        const val HOLD_RING_DP = 10f
        const val STOP_DP = 6f
        const val LABEL_SP = 11f
        const val LABEL_GAP_DP = 11f
        /** How far past the arc the dark ring behind it fades out. */
        const val SCRIM_PAST_DP = 64f
        /** How far the dial's window reaches past the arc on every side: the labels and the scrim. */
        const val PAD_DP = 72f

        const val COLOR_MINT = 0xFF5FE3B0.toInt()
        const val COLOR_AMBER = 0xFFF5C04A.toInt()
        const val COLOR_TRACK = 0xFF3A4050.toInt()
        const val COLOR_STOP_FILL = 0xFF0E1118.toInt()
        const val COLOR_STOP_EDGE = 0xFF4B5263.toInt()
        const val COLOR_LABEL = 0xFFAAB1C2.toInt()
        const val COLOR_LABEL_ON = 0xFFFFFFFF.toInt()
        const val COLOR_HALO = 0xFF0B0D12.toInt()
        /** #05060A at 40%. */
        const val COLOR_SCRIM = 0x6605060A

        /** Mint on Auto, amber where the screen is held. */
        fun tone(stop: RotateStop): Int = if (stop == RotateStop.AUTO) COLOR_MINT else COLOR_AMBER

        fun say(stop: RotateStop) = when (stop) {
            RotateStop.AUTO -> "auto-rotate"
            RotateStop.UPRIGHT -> "held upright"
            RotateStop.SIDEWAYS -> "held sideways"
        }
    }
}

/** The small amber lock over the button's corner while the rotate dot holds the screen. */
class RotateLockView(context: Context) : View(context) {
    private val dp = context.resources.displayMetrics.density
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RotateDialView.COLOR_AMBER }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
        color = RotateDialView.COLOR_HALO
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_INK }
    private val shackle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * dp
        color = COLOR_INK
    }
    private val rect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - 1f * dp
        canvas.drawCircle(cx, cy, r, disc)
        canvas.drawCircle(cx, cy, r, rim)
        val u = r / 7f
        rect.set(cx - 3.4f * u, cy - 0.6f * u, cx + 3.4f * u, cy + 4.2f * u)
        canvas.drawRoundRect(rect, 1.2f * u, 1.2f * u, ink)
        rect.set(cx - 2.1f * u, cy - 4.4f * u, cx + 2.1f * u, cy + 0.2f * u)
        canvas.drawArc(rect, 180f, 180f, false, shackle)
        canvas.drawLine(cx - 2.1f * u, cy - 2.2f * u, cx - 2.1f * u, cy - 0.6f * u, shackle)
        canvas.drawLine(cx + 2.1f * u, cy - 2.2f * u, cx + 2.1f * u, cy - 0.6f * u, shackle)
    }

    companion object {
        const val SIZE_DP = 16
        const val COLOR_INK = 0xFF1A1406.toInt()
    }
}
