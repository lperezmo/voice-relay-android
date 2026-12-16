package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * A small grey bar beside the timer pill ([Tuck]): dragged toward the screen edge, the open
 * rail follows the finger and tucks away once let go past halfway or flung; tapped, it tucks
 * away at once. Up and down drags do nothing.
 */
class GripView(context: Context) : View(context) {

    /** The edge the rail is docked to. */
    var onRight = true
        set(v) { field = v; invalidate() }

    /** A drag toward the edge began; false if the rail cannot tuck away now, and the drag then does nothing. */
    var onShoveStart: (() -> Boolean)? = null
    /** The finger is [dx] px right of where it went down. */
    var onShove: ((Float) -> Unit)? = null
    /** The finger let go, moving [velocity] px a second toward the edge. */
    var onShoveEnd: ((Float) -> Unit)? = null
    /** A tap, or a drag the rail could not follow: tuck away now, or say why not. */
    var onTap: (() -> Unit)? = null

    private val dp = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * dp }
    private val bar = RectF()
    private var downX = 0f
    private var downY = 0f
    private var shoving = false
    private var refused = false
    private var velocity: VelocityTracker? = null

    init {
        isHapticFeedbackEnabled = true
        // A screen reader's double tap reaches performClick only on a clickable view.
        isClickable = true
        contentDescription = "Tuck Voice Relay away"
    }

    override fun onDraw(canvas: Canvas) {
        val w = PillLayout.GRIP_BAR_W_DP * dp
        val h = PillLayout.GRIP_BAR_H_DP * dp
        val inset = PillLayout.GRIP_BAR_INSET_DP * dp
        val cx = if (onRight) width - inset else inset
        val top = (height - h) / 2f
        bar.set(cx - w / 2f, top, cx + w / 2f, top + h)
        val r = w / 2f
        line.color = OUTLINE
        canvas.drawRoundRect(bar.left - 0.5f * dp, bar.top - 0.5f * dp, bar.right + 0.5f * dp, bar.bottom + 0.5f * dp, r, r, line)
        canvas.drawRoundRect(bar, r, r, fill)
        line.color = HAIRLINE
        canvas.drawRoundRect(bar.left + 0.5f * dp, bar.top + 0.5f * dp, bar.right - 0.5f * dp, bar.bottom - 0.5f * dp, r, r, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                shoving = false
                refused = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addRaw(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addRaw(event)
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!shoving && !refused && abs(dx) >= Tuck.TAP_SLOP_DP * dp && abs(dx) > abs(dy)) {
                    if (onShoveStart?.invoke() == true) shoving = true else refused = true
                }
                if (shoving) onShove?.invoke(dx)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.addRaw(event)
                val up = event.actionMasked == MotionEvent.ACTION_UP
                val moved = abs(event.rawX - downX) + abs(event.rawY - downY)
                if (shoving) {
                    shoving = false
                    onShoveEnd?.invoke(if (up) towardEdge() else 0f)
                } else if (up && (refused || moved < Tuck.TAP_SLOP_DP * dp)) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onTap?.invoke()
                }
                velocity?.recycle()
                velocity = null
            }
        }
        return true
    }

    /** True while a finger shoves it: re-adding its window then would drop the finger. */
    val held: Boolean get() = shoving

    /** Taken down under a shoving finger, which then never lifts here: the rail settles from where it is. */
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        velocity?.recycle()
        velocity = null
        if (shoving) {
            shoving = false
            onShoveEnd?.invoke(0f)
        }
    }

    /** The finger's speed toward the edge, px a second. */
    private fun towardEdge(): Float {
        val v = velocity ?: return 0f
        v.computeCurrentVelocity(1000)
        return if (onRight) v.xVelocity else -v.xVelocity
    }

    /** A screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    companion object {
        /** Grey and see-through, so it reads as a handle and not as one more button. */
        const val FILL = 0x61C8CAD0
        const val HAIRLINE = 0x38FFFFFF
        const val OUTLINE = 0x40000000
    }
}

/**
 * Shows, places and takes down the [GripView] window for the service. [bubble] reads the
 * button's window where it rests, [slide] how far the rail is slid sideways now, and
 * [timerShown] whether the timer pill is on, which the grip sits past. Main thread only.
 */
class Grip(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val slide: () -> Int,
    private val timerShown: () -> Boolean,
    private val onShoveStart: () -> Boolean,
    private val onShove: (Float) -> Unit,
    private val onShoveEnd: (Float) -> Unit,
    private val onTap: () -> Unit,
) {
    private var view: GripView? = null
    private var params: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a grip shown while the pills are dimmed starts dimmed. */
    private var alpha = 1f

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    val showing: Boolean get() = view != null

    /** A finger is shoving the rail through the grip now. */
    val held: Boolean get() = view?.held == true

    fun show() {
        if (view != null) return
        val bubble = bubble() ?: return
        val p = WindowManager.LayoutParams(
            (PillLayout.GRIP_W_DP * dp).toInt(), (PillLayout.GRIP_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val v = GripView(service).also {
            it.onShoveStart = onShoveStart
            it.onShove = onShove
            it.onShoveEnd = onShoveEnd
            it.onTap = onTap
            it.alpha = alpha
        }
        position(v, p, bubble)
        wm.addView(v, p)
        view = v
        params = p
    }

    fun hide() {
        val v = view ?: return
        wm.removeView(v)
        view = null
        params = null
    }

    /** Keeps it beside the button, and the timer pill, as they move or the rail slides. */
    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(v, p, bubble)) wm.updateViewLayout(v, p)
    }

    /** Re-adds it over the timer pill's window, which reaches under it, after the button was raised. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        if (v.held) return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
    }

    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the side of the button's window, toward the middle of the screen (0 when hidden). */
    fun beside(): Int {
        val p = params ?: return 0
        val b = bubble() ?: return 0
        val ring = (ringDp * dp).toInt()
        val right = PillLayout(dp, ringDp, buttonDp, marginDp).onRight(b.x, screenW)
        val x = p.x - slide()
        return maxOf(0, if (right) b.x - x else x + p.width - b.x - ring)
    }

    /** True when [p] moved. */
    private fun position(v: GripView, p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val layout = PillLayout(dp, ringDp, buttonDp, marginDp)
        val spot = layout.grip(bubble.x, bubble.y, p.width, p.height, screenW, timerShown())
        val right = layout.onRight(bubble.x, screenW)
        if (v.onRight != right) v.onRight = right
        val x = spot.x + slide()
        if (x == p.x && spot.y == p.y) return false
        p.x = x
        p.y = spot.y
        return true
    }
}

/**
 * Tracks speed on the screen, not in the window: the grip's and the open tab's windows ride
 * under the finger, so their own x barely changes during a flick.
 */
internal fun VelocityTracker.addRaw(event: MotionEvent) {
    val copy = MotionEvent.obtain(event)
    copy.setLocation(event.rawX, event.rawY)
    addMovement(copy)
    copy.recycle()
}
