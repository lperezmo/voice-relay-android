package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.core.view.ViewCompat
import kotlin.math.abs

/**
 * The small Screenshot pill under the Settings pill: a camera and "Screenshot", drawn like the
 * Settings pill. A tap opens the screenshot track ([ScreenshotTrackView]); the pill itself takes
 * nothing, so a stray touch cannot save a picture of the screen.
 */
class ScreenshotPillView(context: Context) : View(context) {

    /** A tap; it is told when the finger went down (uptime, ms). */
    var onTap: ((pressedAt: Long) -> Unit)? = null
    /** When the finger of the touch being lifted went down, so [performClick] can pass it on. */
    private var pressedAt = 0L

    private val dp = context.resources.displayMetrics.density
    private val skin = PillSkin(dp)
    private val icon = RectF()
    private var downX = 0f
    private var downY = 0f

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = "Screenshot. Tap to open its track."
    }

    override fun onDraw(canvas: Canvas) =
        skin.drawLinkPill(canvas, width, height, LABEL) { cx, cy -> drawCamera(canvas, cx, cy) }

    /** A small camera: a rounded box with a lens in it, in the 12 dp icon box. */
    private fun drawCamera(canvas: Canvas, cx: Float, cy: Float) {
        icon.set(cx - 5f * dp, cy - 3.5f * dp, cx + 5f * dp, cy + 3.5f * dp)
        canvas.drawRoundRect(icon, 1.6f * dp, 1.6f * dp, skin.icon)
        canvas.drawCircle(cx, cy, 1.6f * dp, skin.icon)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                val moved = abs(event.rawX - downX) + abs(event.rawY - downY)
                if (moved < Tuck.TAP_SLOP_DP * dp) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    pressedAt = event.downTime
                    performClick()
                }
            }
        }
        return true
    }

    /** A tap, or a screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        // A screen reader's tap has no finger down: it counts as pressed now.
        val at = if (pressedAt > 0L) pressedAt else SystemClock.uptimeMillis()
        pressedAt = 0L
        onTap?.invoke(at)
        return true
    }

    companion object {
        private const val LABEL = "Screenshot"
        /** The window: the drawn pill with room around it for a finger. */
        const val WINDOW_W_DP = 96
        const val WINDOW_H_DP = 36
    }
}

/**
 * The screenshot track, opened from [ScreenshotPillView]: one stop for each thing a screenshot
 * can do ([ScreenshotStop]). Taps do nothing: a stop is picked with a V drawn on the track, like
 * the volume presets; the gesture and the drawing are [VTrackView]'s. No stop is ever "on".
 */
class ScreenshotTrackView(context: Context, private val options: List<ScreenshotStop>) :
    VTrackView(context, TrackStops.target(options.size)) {

    var onCommit: ((ScreenshotStop) -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 1.4f * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val box = RectF()

    init {
        contentDescription = "Screenshot. Hold, dip down, slide to a stop, then rise to take it."
        // A screen reader cannot draw the V: each stop is also an action of the track.
        for (stop in options) {
            ViewCompat.addAccessibilityAction(this, stop.spoken) { _, _ ->
                onCommit?.invoke(stop)
                true
            }
        }
    }

    override fun label(i: Int) = options[i].label
    override fun color(i: Int) = when (options[i]) {
        ScreenshotStop.SAVE -> Tuck.SAGE
        ScreenshotStop.PC -> ButtonRing.VIOLET
        ScreenshotStop.CLAUDE -> ButtonRing.CLAY
    }
    override fun picked(i: Int) { onCommit?.invoke(options[i]) }
    override fun drawInStop(canvas: Canvas, i: Int, cx: Float, cy: Float) = when (options[i]) {
        ScreenshotStop.SAVE -> drawTargetIcon(canvas, false, cx, cy, dp, line, box)
        ScreenshotStop.PC -> drawTargetIcon(canvas, true, cx, cy, dp, line, box)
        ScreenshotStop.CLAUDE -> drawSpark(canvas, cx, cy)
    }

    /** A small spark: four strokes through the middle. */
    private fun drawSpark(canvas: Canvas, cx: Float, cy: Float) {
        val r = 5f * dp
        val d = r * 0.7071f
        canvas.drawLine(cx - r, cy, cx + r, cy, line)
        canvas.drawLine(cx, cy - r, cx, cy + r, line)
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, line)
        canvas.drawLine(cx - d, cy + d, cx + d, cy - d, line)
    }
}

/**
 * Shows, places and takes down the [ScreenshotPillView] window and its track for the service,
 * the way [TargetPill] does for its pill. [bubble] reads the button's window as it is now,
 * [linkTop] where the pill's drawn top goes, past the bottom of the button's window (under the
 * Settings pill when it shows, [PillLayout.linkTop]). [stops] are the track's stops as they stand now. Not shown while the
 * phone is locked. Everything runs on the main thread.
 */
class ScreenshotPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val linkTop: () -> Int,
    private val stops: () -> List<ScreenshotStop>,
    /** The pill was tapped with the track shut: close what else is open. False keeps the track shut. */
    private val onOpen: () -> Boolean,
    /** A V was completed on a stop. The track's window is gone by now. */
    private val onPick: (ScreenshotStop) -> Unit,
    /** The track opened or closed. */
    private val onTrackChanged: () -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (String, Long) -> Unit,
    /** How far the open rail is slid sideways now, in px: the pill goes with it. */
    private val slide: () -> Int = { 0 },
) {
    private var view: ScreenshotPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var track: ScreenshotTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f
    private val handler = Handler(Looper.getMainLooper())
    private val closeTrack = Runnable { hideTrack() }
    /** A press on the pill also closes an open track, as a touch outside it; [TrackReopen] keeps that same press from reopening it. */
    private var closedOutsideAt = 0L

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    /** Shows it under the Settings pill, adding the window if it is not up, or moves it there. */
    fun show() {
        val bubble = bubble() ?: return
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            (ScreenshotPillView.WINDOW_W_DP * dp).toInt(), (ScreenshotPillView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = ScreenshotPillView(service).also {
            it.onTap = { pressedAt -> pillTapped(pressedAt) }
            it.alpha = alpha
        }
        wm.addView(v, p)
        view = v
        params = p
    }

    /** Takes the pill down, and its track with it. */
    fun hide() {
        hideTrack()
        val v = view ?: return
        v.animate().cancel()
        wm.removeView(v)
        view = null
        params = null
    }

    /** Keeps it under the button as the button moves, or as a pill above it comes or goes, and its open track with it. */
    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(p, bubble)) wm.updateViewLayout(v, p)
        val t = track ?: return
        val tp = trackParams ?: return
        positionTrack(tp, bubble, p)
        wm.updateViewLayout(t, tp)
    }

    /** Re-adds it over the button's window, which was just raised over it, and its open track over it. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
        // The track stays above the pill, or a touch on the pill would not reach it as an outside touch.
        val t = track ?: return
        val tp = trackParams ?: return
        wm.removeViewImmediate(t)
        wm.addView(t, tp)
    }

    /** Fades it with the other pills when they dim, and out of a screenshot. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().linkBelow(linkTop(), (ScreenshotPillView.WINDOW_H_DP * dp).toInt())

    val trackOpen: Boolean get() = track != null

    private fun pillTapped(pressedAt: Long) {
        onActivity()
        when {
            track != null -> hideTrack()
            TrackReopen.opens(pressedAt, closedOutsideAt) -> if (onOpen()) showTrack()
        }
    }

    private fun showTrack() {
        if (track != null) return
        val bubble = bubble() ?: return
        val pill = params ?: return
        val options = stops()
        if (options.isEmpty()) return
        val p = WindowManager.LayoutParams(
            (VTrackView.W_DP * dp).toInt(), (VTrackView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Outside touches are reported (to close the track) and still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionTrack(p, bubble, pill)
        // Set one by one, not in an apply: there "handler" would be the view's own.
        val t = ScreenshotTrackView(service, options)
        t.onTouch = {
            // Never closed under a finger: the count starts again when the touch ends without a pick.
            handler.removeCallbacks(closeTrack)
            onActivity()
        }
        t.onLost = { scheduleClose(IDLE_MS) }
        t.onCommit = { stop ->
            // The track must be gone before the picture is taken: once this touch is dealt with
            // its window is removed at once, and only then is the stop acted on.
            handler.post {
                if (track === t) {
                    takeDownTrack(immediate = true)
                    onPick(stop)
                }
            }
        }
        t.onTap = {
            showFeedback(ScreenshotStops.TAPS, FEEDBACK_MS)
            scheduleClose(IDLE_MS)
        }
        t.onCancel = {
            showFeedback(ScreenshotStops.CANCELLED, FEEDBACK_MS)
            scheduleClose(IDLE_MS)
        }
        t.onOutside = {
            closedOutsideAt = SystemClock.uptimeMillis()
            hideTrack()
        }
        wm.addView(t, p)
        track = t
        trackParams = p
        scheduleClose(IDLE_MS)
        onTrackChanged()
    }

    /** Closes the track if it is open. Safe to call at any time. */
    fun hideTrack() = takeDownTrack(immediate = false)

    /** [immediate] removes the window before returning; not to be asked for from inside the track's own touch. */
    private fun takeDownTrack(immediate: Boolean) {
        handler.removeCallbacks(closeTrack)
        val t = track ?: return
        if (immediate) wm.removeViewImmediate(t) else wm.removeView(t)
        track = null
        trackParams = null
        onTrackChanged()
    }

    /**
     * Closes the track after [delayMs] without a touch. Not with touch exploration on: a screen
     * reader reaches the stops through its own menu and never touches the track, so the track
     * stays until a stop is picked or the pill is tapped again.
     */
    private fun scheduleClose(delayMs: Long) {
        handler.removeCallbacks(closeTrack)
        if (service.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) return
        handler.postDelayed(closeTrack, delayMs)
    }

    /** Under the pill when the screen has the room, else over it, like the target track. */
    private fun positionTrack(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams, pill: WindowManager.LayoutParams) {
        val spot = layout().targetTrack(bubble.x, pill.y, pill.y + pill.height, p.width, p.height, screenW, screenH)
        p.x = spot.x
        p.y = spot.y
    }

    /** True when [p] moved. */
    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val spot = layout().linkPill(bubble.x, bubble.y, p.width, p.height, linkTop(), screenW, screenH)
        val x = spot.x + slide()
        if (x == p.x && spot.y == p.y) return false
        p.x = x
        p.y = spot.y
        return true
    }

    companion object {
        private const val FEEDBACK_MS = 2000L
        /** An open track closes itself after this long untouched, like the volume track. */
        private const val IDLE_MS = 6000L

        /**
         * Whether the Screenshot pill shows: with its setting on, whenever the Settings pill would
         * (the cluster open, not hidden, not tucked away, no popup open over it), and like it
         * never while the phone is locked: nothing is saved to the phone's pictures from the
         * lock screen.
         */
        fun shows(enabled: Boolean, clusterHidden: Boolean, tucked: Boolean, popupsOpen: Boolean, locked: Boolean): Boolean =
            SettingsPill.shows(enabled, clusterHidden, tucked, popupsOpen, locked)
    }
}
