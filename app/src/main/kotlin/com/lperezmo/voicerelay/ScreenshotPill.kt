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

    var onTap: (() -> Unit)? = null

    private val dp = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ButtonRing.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = PillSkin.COLOR_TEXT
        textSize = 10f * dp
        typeface = PillSkin.MEDIUM
    }
    private val body = RectF()
    private val icon = RectF()
    private var downX = 0f
    private var downY = 0f

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = "Screenshot. Tap to open its track."
    }

    override fun onDraw(canvas: Canvas) {
        val iconW = 11f * dp
        val gap = 4f * dp
        val labelW = text.measureText(LABEL)
        val w = minOf(iconW + gap + labelW + 18f * dp, width - 8f * dp)
        val h = PillLayout.SETTINGS_PILL_H_DP * dp
        val r = h / 2f
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        line.color = ButtonRing.EDGE_OUT
        line.strokeWidth = 1f * dp
        canvas.drawRoundRect(body.left - 0.5f * dp, body.top - 0.5f * dp, body.right + 0.5f * dp, body.bottom + 0.5f * dp, r, r, line)
        canvas.drawRoundRect(body, r, r, fill)
        line.color = Tuck.SAGE
        canvas.drawRoundRect(body.left + 0.5f * dp, body.top + 0.5f * dp, body.right - 0.5f * dp, body.bottom - 0.5f * dp, r, r, line)

        val start = (width - iconW - gap - labelW) / 2f
        val cy = height / 2f
        drawCamera(canvas, start + iconW / 2f, cy)
        canvas.drawText(LABEL, start + iconW + gap, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    /** A small camera: a rounded box with a lens in it. */
    private fun drawCamera(canvas: Canvas, cx: Float, cy: Float) {
        line.color = Tuck.SAGE
        line.strokeWidth = 1.4f * dp
        icon.set(cx - 5.5f * dp, cy - 4f * dp, cx + 5.5f * dp, cy + 4f * dp)
        canvas.drawRoundRect(icon, 1.6f * dp, 1.6f * dp, line)
        canvas.drawCircle(cx, cy, 1.8f * dp, line)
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
                    performClick()
                }
            }
        }
        return true
    }

    /** A tap, or a screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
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
 * [drawnBelow] how far what is drawn above this pill (the Glyph pill, the Settings pill) reaches
 * past the button's window. [stops] are the track's stops as they stand now. Not shown while the
 * phone is locked. Everything runs on the main thread.
 */
class ScreenshotPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val drawnBelow: () -> Int,
    private val stops: () -> List<ScreenshotStop>,
    /** The pill was tapped with the track shut: close what else is open. False keeps the track shut. */
    private val onOpen: () -> Boolean,
    /** A V was completed on a stop. The track's window is gone by now. */
    private val onPick: (ScreenshotStop) -> Unit,
    /** The track opened or closed. */
    private val onTrackChanged: () -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (String, Long) -> Unit,
) {
    private var view: ScreenshotPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var track: ScreenshotTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f
    private val handler = Handler(Looper.getMainLooper())
    private val closeTrack = Runnable { hideTrack() }
    /** A tap on the pill closes an open track through its outside touch first; this keeps it from reopening. */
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = ScreenshotPillView(service).also {
            it.onTap = { pillTapped() }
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

    /** Re-adds it over the button's window, which was just raised over it. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
    }

    /** Fades it with the other pills when they dim, and out of a screenshot. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().settingsBelow(drawnBelow(), (ScreenshotPillView.WINDOW_H_DP * dp).toInt())

    val trackOpen: Boolean get() = track != null

    private fun pillTapped() {
        onActivity()
        when {
            track != null -> hideTrack()
            SystemClock.uptimeMillis() - closedOutsideAt > REOPEN_GUARD_MS -> if (onOpen()) showTrack()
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
        val spot = layout().settingsPill(bubble.x, bubble.y, p.width, p.height, drawnBelow(), screenW, screenH)
        if (spot.x == p.x && spot.y == p.y) return false
        p.x = spot.x
        p.y = spot.y
        return true
    }

    companion object {
        private const val FEEDBACK_MS = 2000L
        /** An open track closes itself after this long untouched, like the volume track. */
        private const val IDLE_MS = 6000L
        private const val REOPEN_GUARD_MS = 800L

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
