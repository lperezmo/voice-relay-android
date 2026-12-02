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
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * What sits on the screen edge for tuck away ([Tuck]). As a [Mode.TAB] it is all that is left
 * of the tucked cluster: a small dark tab with the mark, pulled inward (or tapped twice) to
 * open. As a [Mode.HANDLE] it is a slim strip beside the open button, tapped to tuck away.
 * The tab's edge takes the ring's colour while something is going on, and a gold line up
 * its side shows how much of the next timer is left.
 */
class EdgeTabView(context: Context) : View(context) {

    enum class Mode { TAB, HANDLE }

    var mode = Mode.TAB
        set(v) {
            field = v
            contentDescription = if (v == Mode.TAB) "Voice Relay, tucked away. Pull inward to open." else "Tuck Voice Relay away"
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
    var onHide: (() -> Unit)? = null
    /** The tab was tapped once, which does nothing. */
    var onTapHint: (() -> Unit)? = null

    private val dp = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ButtonRing.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val body = RectF()
    private val chevron = Path()
    private var downX = 0f
    private var downY = 0f
    private var fired = false
    private var lastTapAt = 0L

    init {
        isHapticFeedbackEnabled = true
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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                fired = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.TAB && !fired &&
                    Tuck.isPull(event.rawX - downX, event.rawY - downY, onRight, Tuck.PULL_DP * dp)
                ) {
                    fired = true
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onOpen?.invoke()
                }
            }
            MotionEvent.ACTION_UP -> {
                val moved = abs(event.rawX - downX) + abs(event.rawY - downY)
                if (!fired && moved < Tuck.TAP_SLOP_DP * dp) tapped()
            }
        }
        return true
    }

    private fun tapped() {
        if (mode == Mode.HANDLE) {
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

    /** A screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        if (mode == Mode.HANDLE) onHide?.invoke() else onOpen?.invoke()
        return true
    }

    companion object {
        /** The windows: the tab's reaches inward so a pull has room to start; the handle's fits between the button and the edge. */
        const val TAB_WINDOW_W_DP = 30
        const val HANDLE_WINDOW_W_DP = 14
        const val WINDOW_H_DP = 56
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
    private val onOpen: () -> Unit,
    private val onHide: () -> Unit,
    private val onTapHint: () -> Unit,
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
        val width = ((if (mode == EdgeTabView.Mode.TAB) EdgeTabView.TAB_WINDOW_W_DP else EdgeTabView.HANDLE_WINDOW_W_DP) * dp).toInt()
        val v = view ?: EdgeTabView(service).also { made ->
            made.onOpen = onOpen
            made.onHide = onHide
            made.onTapHint = onTapHint
        }
        if (view == null || v.mode != mode) {
            v.animate().cancel()
            v.mode = mode
            v.alpha = if (mode == EdgeTabView.Mode.TAB) 1f else handleAlpha
        }
        if (v.edgeColor != edgeColor) v.edgeColor = edgeColor
        if (v.gold != gold) v.gold = gold
        val p = params ?: WindowManager.LayoutParams(
            width, (EdgeTabView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val resized = p.width != width
        p.width = width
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

    /** Re-adds it over the button's window, which was just raised over it. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
    }

    /** Fades the handle with the pills when they dim; the tab always shows in full. */
    fun fade(alpha: Float, durationMs: Long) {
        handleAlpha = alpha
        val v = view ?: return
        if (v.mode == EdgeTabView.Mode.HANDLE) v.animate().alpha(alpha).setDuration(durationMs).start()
    }

    /** True when [p] moved. */
    private fun position(v: EdgeTabView, p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val layout = PillLayout(dp, ringDp, buttonDp, marginDp)
        val spot = layout.edgeTab(bubble.x, bubble.y, p.width, p.height, screenW)
        val right = layout.onRight(bubble.x, screenW)
        if (v.onRight != right) v.onRight = right
        if (spot.x == p.x && spot.y == p.y) return false
        p.x = spot.x
        p.y = spot.y
        return true
    }
}
