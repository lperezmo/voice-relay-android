package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * What sits on the screen edge for tuck away ([Tuck]). As a [Mode.TAB] it is all that is left
 * of the tucked cluster: a small dark tab with the mark, pulled inward to draw the cluster out
 * under the finger like a drawer (or tapped twice to open it), or slid up or down to move it
 * along the edge. As a [Mode.HANDLE] it is a slim strip beside the open button, and as a [Mode.PILL] a
 * small Hide pill over it; either is tapped to tuck away.
 * The tab's edge takes the ring's colour while something is going on, and a gold line up
 * its side shows how much of the next timer is left.
 */
class EdgeTabView(context: Context) : View(context) {

    enum class Mode { TAB, HANDLE, PILL }

    var mode = Mode.TAB
        set(v) {
            field = v
            contentDescription = if (v == Mode.TAB) "Voice Relay, tucked away. Pull inward to open, slide up or down to move." else "Tuck Voice Relay away"
            updateExclusion()
            invalidate()
        }
    /** The edge it sits on. */
    var onRight = true
        set(v) { field = v; invalidate() }
    var edgeColor = Tuck.SAGE
        set(v) { field = v; invalidate() }
    /** How much of the next timer is left, 0 to 1, or null with none running. */
    var gold: Float? = null
        set(v) { field = v; invalidate() }

    var onOpen: (() -> Unit)? = null
    /** A pull began: the service draws the rail out under the finger, or returns false and the tab just opens it. */
    var onDrawerStart: (() -> Boolean)? = null
    /** The pulling finger is at [rawX] on the screen. */
    var onDrawer: ((Float) -> Unit)? = null
    /** The pulling finger let go, moving [velocity] px a second toward the edge. */
    var onDrawerEnd: ((Float) -> Unit)? = null
    var onHide: (() -> Unit)? = null
    /** The tab was tapped once, which does nothing. */
    var onTapHint: (() -> Unit)? = null
    /** The tab is being slid along its edge: how far up (negative) or down the finger is from where it went down. */
    var onSlide: ((Float) -> Unit)? = null
    /** The finger let go of a tab that was slid. */
    var onSlideEnd: (() -> Unit)? = null

    private val dp = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ButtonRing.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    /** The Hide pill is drawn like the other pills. */
    private val skin = PillSkin(dp)
    private val body = RectF()
    private val chevron = Path()
    private var downX = 0f
    private var downY = 0f
    private var fired = false
    private var sliding = false
    /** True while a pull draws the rail out. It outlasts the switch to the open mode that the pull sets off. */
    private var drawing = false
    private var velocity: VelocityTracker? = null
    private var lastTapAt = 0L

    init {
        isHapticFeedbackEnabled = true
        // A screen reader's double tap reaches performClick only on a clickable view.
        isClickable = true
        mode = Mode.TAB
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateExclusion()
    }

    /** Swipes that start on the tab are the tab's, not the system's back gesture. The handle leaves back alone. */
    private fun updateExclusion() {
        systemGestureExclusionRects = if (mode == Mode.TAB) listOf(Rect(0, 0, width, height)) else emptyList()
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.PILL) return drawPill(canvas)
        val tab = mode == Mode.TAB
        val w = (if (tab) TAB_W_DP else HANDLE_W_DP) * dp
        val r = (if (tab) TAB_R_DP else HANDLE_R_DP) * dp
        val h = BODY_H_DP * dp
        val top = (height - h) / 2f
        // The body runs off the screen edge, so only its inner corners are round.
        if (onRight) body.set(width - w, top, width + r, top + h) else body.set(-r, top, w, top + h)
        line.color = ButtonRing.EDGE_OUT
        line.strokeWidth = 1f * dp
        canvas.drawRoundRect(body.left - 0.5f * dp, body.top - 0.5f * dp, body.right + 0.5f * dp, body.bottom + 0.5f * dp, r, r, line)
        canvas.drawRoundRect(body, r, r, fill)
        line.color = edgeColor
        line.strokeWidth = EDGE_DP * dp
        val inset = EDGE_DP * dp / 2f
        canvas.drawRoundRect(body.left + inset, body.top + inset, body.right - inset, body.bottom - inset, r - inset, r - inset, line)

        val cx = if (onRight) width - w / 2f else w / 2f
        val cy = height / 2f
        if (tab) {
            // The mark, turned on its side: four bars of the waveform.
            line.strokeWidth = 1.6f * dp
            for (i in MARK_DP.indices) {
                val y = cy + (i - (MARK_DP.size - 1) / 2f) * MARK_STEP_DP * dp
                val half = MARK_DP[i] * dp / 2f
                canvas.drawLine(cx - half, y, cx + half, y, line)
            }
            gold?.takeIf { it > 0f }?.let { left ->
                line.color = ButtonRing.GOLD
                line.strokeWidth = 2f * dp
                val x = if (onRight) body.left + 1f * dp else body.right - 1f * dp
                val bottom = body.bottom - r
                canvas.drawLine(x, bottom, x, bottom - (h - 2 * r) * left.coerceAtMost(1f), line)
            }
        } else {
            // An arrow toward the edge: that is where the cluster goes.
            val toEdge = if (onRight) 1f else -1f
            line.strokeWidth = 1.5f * dp
            chevron.reset()
            chevron.moveTo(cx - 1.5f * dp * toEdge, cy - 3.5f * dp)
            chevron.lineTo(cx + 1.5f * dp * toEdge, cy)
            chevron.lineTo(cx - 1.5f * dp * toEdge, cy + 3.5f * dp)
            canvas.drawPath(chevron, line)
        }
    }

    /** "Hide" and two arrows toward the edge, in a pill in the middle of the window, drawn like the other pills. */
    private fun drawPill(canvas: Canvas) {
        val w = PillLayout.HIDE_PILL_W_DP * dp
        val h = PillLayout.HIDE_PILL_H_DP * dp
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        skin.drawFill(canvas, body)
        skin.drawEdge(canvas, body)

        val arrows = 8f * dp
        val gap = PillSkin.ICON_GAP_DP * dp
        val label = "Hide"
        val labelW = skin.text.measureText(label)
        val cy = height / 2f
        // The arrows lead: they sit on the side the cluster goes to.
        val start = (width - labelW - gap - arrows) / 2f
        val labelX = if (onRight) start else start + arrows + gap
        val arrowX = if (onRight) start + labelW + gap else start
        canvas.drawText(label, labelX, skin.baseline(cy), skin.text)
        val toEdge = if (onRight) 1f else -1f
        chevron.reset()
        for (i in 0..1) {
            val x = arrowX + arrows / 2f + (i * 4f - 2f) * dp
            chevron.moveTo(x - 1.5f * dp * toEdge, cy - 3f * dp)
            chevron.lineTo(x + 1.5f * dp * toEdge, cy)
            chevron.lineTo(x - 1.5f * dp * toEdge, cy + 3f * dp)
        }
        canvas.drawPath(chevron, skin.icon)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                fired = false
                sliding = false
                drawing = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addRaw(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addRaw(event)
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (drawing) {
                    onDrawer?.invoke(event.rawX)
                } else if (mode == Mode.TAB && !fired) {
                    // Whichever comes first decides: once it slides, a pull no longer opens it.
                    if (!sliding && Tuck.isPull(dx, dy, onRight, Tuck.PULL_DP * dp)) {
                        fired = true
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        // Held before the rail opens, so the windows re-added under the finger leave this one alone.
                        drawing = true
                        if (onDrawerStart?.invoke() == true) {
                            onDrawer?.invoke(event.rawX)
                        } else {
                            drawing = false
                            onOpen?.invoke()
                        }
                    } else if (sliding || Tuck.isSlide(dx, dy, onRight, Tuck.TAP_SLOP_DP * dp)) {
                        sliding = true
                        onSlide?.invoke(dy)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.addRaw(event)
                val moved = abs(event.rawX - downX) + abs(event.rawY - downY)
                val towardEdge = velocity?.let {
                    it.computeCurrentVelocity(1000)
                    if (onRight) it.xVelocity else -it.xVelocity
                } ?: 0f
                velocity?.recycle()
                velocity = null
                if (drawing) {
                    drawing = false
                    onDrawerEnd?.invoke(if (event.actionMasked == MotionEvent.ACTION_UP) towardEdge else 0f)
                } else if (sliding) {
                    sliding = false
                    onSlideEnd?.invoke()
                } else if (event.actionMasked == MotionEvent.ACTION_UP && !fired && moved < Tuck.TAP_SLOP_DP * dp) tapped()
            }
        }
        return true
    }

    private fun tapped() {
        if (mode != Mode.TAB) {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            onHide?.invoke()
            return
        }
        // A second tap opens too, in case the phone takes the pull for its own back gesture.
        val now = SystemClock.uptimeMillis()
        if (now - lastTapAt <= ViewConfiguration.getDoubleTapTimeout()) {
            lastTapAt = 0L
            onOpen?.invoke()
        } else {
            lastTapAt = now
            onTapHint?.invoke()
        }
    }

    /** True while a finger holds it: re-adding its window then would drop the finger. */
    val held: Boolean get() = drawing || sliding

    /** Taken down under a pulling finger, which then never lifts here: the rail settles from where it is. */
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        velocity?.recycle()
        velocity = null
        if (drawing) {
            drawing = false
            onDrawerEnd?.invoke(0f)
        }
    }

    /** A screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        if (mode != Mode.TAB) onHide?.invoke() else onOpen?.invoke()
        return true
    }

    companion object {
        /** The windows: the tab's reaches inward so a pull has room to start; the handle's fits between the button and the edge. */
        const val TAB_WINDOW_W_DP = 30
        const val HANDLE_WINDOW_W_DP = 14
        const val WINDOW_H_DP = 56
        /** The Hide pill's window: the drawn pill with room around it for a finger. */
        const val PILL_WINDOW_W_DP = 64
        const val PILL_WINDOW_H_DP = 36
        private const val TAB_W_DP = 14f
        private const val TAB_R_DP = 10f
        private const val HANDLE_W_DP = 10f
        private const val HANDLE_R_DP = 8f
        private const val BODY_H_DP = 44f
        private const val EDGE_DP = 1.5f
        /** The mark's four bars, top to bottom, and the space between them. */
        private val MARK_DP = floatArrayOf(2f, 5f, 3f, 6f)
        private const val MARK_STEP_DP = 4f
    }
}

/**
 * Shows, places and takes down the [EdgeTabView] window for the service. [bubble] reads the
 * button's window as it is now. Everything runs on the main thread.
 */
class EdgeTab(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    /** How far what is drawn over the button reaches past the top of its window: the Hide pill sits over that. */
    private val drawnAbove: () -> Int,
    /** How far the open rail is slid sideways now, in px: the handle and the Hide pill go with it. */
    private val slide: () -> Int,
    private val onOpen: () -> Unit,
    private val onDrawerStart: () -> Boolean,
    private val onDrawer: (Float) -> Unit,
    private val onDrawerEnd: (Float) -> Unit,
    private val onHide: () -> Unit,
    private val onTapHint: () -> Unit,
    private val onSlide: (Float) -> Unit,
    private val onSlideEnd: () -> Unit,
) {
    private var view: EdgeTabView? = null
    private var params: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a handle shown while the pills are dimmed starts dimmed. */
    private var handleAlpha = 1f

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    /** Shows it as [mode] with the tab's [edgeColor] and [gold] line, adding the window if it is not up. */
    fun show(mode: EdgeTabView.Mode, edgeColor: Int, gold: Float?) {
        val bubble = bubble() ?: return
        val width = (when (mode) {
            EdgeTabView.Mode.TAB -> EdgeTabView.TAB_WINDOW_W_DP
            EdgeTabView.Mode.HANDLE -> EdgeTabView.HANDLE_WINDOW_W_DP
            EdgeTabView.Mode.PILL -> EdgeTabView.PILL_WINDOW_W_DP
        } * dp).toInt()
        val height = pillHeight(mode)
        val v = view ?: EdgeTabView(service).also { made ->
            made.onOpen = onOpen
            made.onDrawerStart = onDrawerStart
            made.onDrawer = onDrawer
            made.onDrawerEnd = onDrawerEnd
            made.onHide = onHide
            made.onTapHint = onTapHint
            made.onSlide = onSlide
            made.onSlideEnd = onSlideEnd
        }
        if (view == null || v.mode != mode) {
            v.animate().cancel()
            v.mode = mode
            v.alpha = if (mode == EdgeTabView.Mode.TAB) 1f else handleAlpha
        }
        if (v.edgeColor != edgeColor) v.edgeColor = edgeColor
        if (v.gold != gold) v.gold = gold
        val p = params ?: WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val resized = p.width != width || p.height != height
        p.width = width
        p.height = height
        val moved = position(v, p, bubble)
        if (view == null) {
            wm.addView(v, p)
            view = v
            params = p
        } else if (resized || moved) {
            wm.updateViewLayout(v, p)
        }
    }

    fun hide() {
        val v = view ?: return
        wm.removeView(v)
        view = null
        params = null
    }

    /** Keeps it level with the button as the button moves. */
    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(v, p, bubble)) wm.updateViewLayout(v, p)
    }

    /** Re-adds it over the button's window, which was just raised over it; not under a finger, which the new window would not get. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        if (v.held) return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
    }

    /** How far the Hide pill's window reaches past the top of the button's window, for the button's bounds. */
    fun hideAbove(): Int = PillLayout(dp, ringDp, buttonDp, marginDp).hideAbove(drawnAbove(), pillHeight(EdgeTabView.Mode.PILL))

    private fun pillHeight(mode: EdgeTabView.Mode) =
        ((if (mode == EdgeTabView.Mode.PILL) EdgeTabView.PILL_WINDOW_H_DP else EdgeTabView.WINDOW_H_DP) * dp).toInt()

    /** Fades the handle or the Hide pill with the pills when they dim; the tab always shows in full. */
    fun fade(alpha: Float, durationMs: Long) {
        handleAlpha = alpha
        val v = view ?: return
        if (v.mode != EdgeTabView.Mode.TAB) v.animate().alpha(alpha).setDuration(durationMs).start()
    }

    /** True when [p] moved. */
    private fun position(v: EdgeTabView, p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val layout = PillLayout(dp, ringDp, buttonDp, marginDp)
        val spot = if (v.mode == EdgeTabView.Mode.PILL) layout.hidePill(bubble.x, bubble.y, p.width, p.height, drawnAbove())
        else layout.edgeTab(bubble.x, bubble.y, p.width, p.height, screenW)
        val right = layout.onRight(bubble.x, screenW)
        if (v.onRight != right) v.onRight = right
        // The tab stays on the edge; the handle and the Hide pill slide with the rail.
        val x = spot.x + if (v.mode == EdgeTabView.Mode.TAB) 0 else slide()
        if (x == p.x && spot.y == p.y) return false
        p.x = x
        p.y = spot.y
        return true
    }
}
