package com.lperezmo.voicerelay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager

/**
 * The rotate dot that rides with the dictate button: its small touch window ([RotateDotView])
 * and, while it is held, the arc ([RotateDialView]). Letting go on Upright or Sideways holds the
 * screen that way through [rotation], which Glyph's rotate shapes share; on Auto it lets go. The
 * dot rests on the stop for what [rotation] holds now, so a Glyph shape moves it too.
 * The geometry and the gesture are [RotateDial] and [RotateDotGesture]. Main thread only.
 */
class RotateDot(
    private val context: Context,
    private val rotation: RotateForcer,
    /** The button's ring window and the button in it, in dp. */
    private val ringDp: Int,
    private val buttonDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    /** How far the open rail is slid sideways now, in px: the dot goes with it. */
    private val slide: () -> Int = { 0 },
    private val shown: () -> RotateDial.Shown,
    private val onRight: (bubbleX: Int) -> Boolean,
    /** The dot was armed (true) or let go (false): the other pills dim a little meanwhile. */
    private val onLive: (Boolean) -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (text: String, durationMs: Long) -> Unit,
) {
    private val dp get() = context.resources.displayMetrics.density
    private val wm get() = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dial get() = RotateDial(dp, ringDp, buttonDp)
    private val ringPx get() = (ringDp * dp).toInt()

    private var dotView: RotateDotView? = null
    private var dotParams: WindowManager.LayoutParams? = null
    private var dialView: RotateDialView? = null
    private var gesture = RotateDotGesture(RotateDial(1f, ringDp, buttonDp), 1f, true)
    private var alpha = 1f
    /** The rail is sliding: the dot can sit inside the slide's reach, so it hides until the rail settles. */
    private var concealed = false

    val showing get() = dotView != null

    /** True from the moment the dot is armed until it has snapped to its stop. */
    val live get() = dialView != null

    /** True while a press on the dot is under way: the ring filling, the drag, or the snap. */
    val busy get() = live || gesture.phase != RotateDotGesture.Phase.IDLE

    /** A pill was added during a press: raise the dot once the press is over. */
    private var raiseLater = false

    fun show() {
        if (dotView != null) return
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val view = RotateDotView(context) { gesture }.apply {
            onDown = { onActivity() }
            onArmed = { arm() }
            onMove = { t, zone ->
                dialView?.t = t
                if (zone) dotView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            onEnd = { stop, moved -> end(stop, moved) }
        }
        view.alpha = alpha
        if (concealed) view.visibility = View.INVISIBLE
        dotView = view
        dotParams = params
        place(bubble, update = false)
        wm.addView(view, params)
    }

    fun hide() {
        // The window goes away mid-press without a cancel event: drop the press, or the dot
        // would stay stuck waiting for it and never be placed again.
        gesture.cancel()
        raiseLater = false
        hideDial()
        val view = dotView ?: return
        wm.removeView(view)
        dotView = null
        dotParams = null
    }

    /** Re-adds the dot's window so it lies over the pills' touch areas (a pill added later would cover it). */
    fun raise() {
        val view = dotView ?: return
        val params = dotParams ?: return
        // Re-adding the window mid-press would lose the touches: wait for the press to end.
        if (busy) {
            raiseLater = true
            return
        }
        raiseLater = false
        wm.removeViewImmediate(view)
        wm.addView(view, params)
    }

    fun conceal(hidden: Boolean) {
        concealed = hidden
        dotView?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        dotView?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far the dot reaches past the top and the bottom of the ring window, for [BubbleBounds] (0 when hidden). */
    fun above(): Int = if (dotView == null) 0 else maxOf(0, dial.reachAbove(shown()).toInt() - ringPx / 2)
    fun below(): Int = if (dotView == null) 0 else maxOf(0, dial.reachBelow(shown()).toInt() - ringPx / 2)

    /** Puts the dot on the stop for what is held now, around a button at [bubble], clear of the pills shown. */
    fun place(bubble: WindowManager.LayoutParams, update: Boolean = true) {
        val view = dotView ?: return
        val params = dotParams ?: return
        // While held, the touch stream belongs to the window where it started: leave it there.
        if (live || view.handedOver || gesture.phase != RotateDotGesture.Phase.IDLE) return
        val d = dial
        val sh = shown()
        val right = onRight(bubble.x)
        val stop = RotateStop.of(rotation.held)
        val box = d.touchBox(stop, sh, right)
        val cx = bubble.x + slide() + ringPx / 2
        val cy = bubble.y + ringPx / 2
        params.x = cx + box.left.toInt()
        params.y = cy + box.top.toInt()
        params.width = box.width.toInt()
        params.height = box.height.toInt()
        val p = d.point(stop.t, d.radius(sh), right)
        view.centreX = (cx - params.x).toFloat()
        view.centreY = (cy - params.y).toFloat()
        view.dotX = view.centreX + p.x
        view.dotY = view.centreY + p.y
        view.rest = stop
        // The next press starts with the side the button is on now.
        gesture = RotateDotGesture(d, dp, right)
        if (update) wm.updateViewLayout(view, params)
        view.invalidate()
        if (update && raiseLater) raise()
    }

    /** Lets go of a press or a drag in progress, leaving the rotation as it is. */
    fun cancel() {
        gesture.cancel()
        hideDial()
        bubble()?.let { place(it) }
    }

    private fun arm() {
        val bubble = bubble() ?: return
        val view = dotView ?: return
        val d = dial
        val sh = shown()
        val r = d.radius(sh)
        val pad = (RotateDialView.PAD_DP * dp).toInt()
        val size = 2 * (r.toInt() + pad)
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubble.x + ringPx / 2 - size / 2
            y = bubble.y + ringPx / 2 - size / 2
        }
        val dv = RotateDialView(context, d).apply {
            radius = r
            onRight = onRight(bubble.x)
            t = gesture.t
        }
        hideDial()
        wm.addView(dv, params)
        dialView = dv
        view.handedOver = true
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onLive(true)
        onActivity()
    }

    private fun end(stop: RotateStop?, moved: Boolean) {
        val dv = dialView
        if (stop == null || dv == null) {
            if (stop == null) {
                showFeedback(if (moved) "Keep still until the ring fills, then slide." else "Hold the dot until the ring fills, then slide.", FEEDBACK_MS)
            }
            cancel()
            return
        }
        dv.snapTo(stop) {
            hideDial()
            val was = RotateStop.of(rotation.held)
            if (stop != was) {
                dotView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                // The listener on [rotation] puts the dot on its new stop.
                showFeedback(rotation.set(stop.hold), FEEDBACK_MS)
            }
            bubble()?.let { place(it) }
        }
    }

    private fun hideDial() {
        val dv = dialView
        dialView = null
        dotView?.handedOver = false
        if (dv != null) {
            wm.removeView(dv)
            onLive(false)
        }
    }

    private companion object {
        const val FEEDBACK_MS = 2000L
    }
}
