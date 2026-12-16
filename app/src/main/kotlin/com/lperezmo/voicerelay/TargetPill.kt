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
import kotlin.math.abs

/** One stop of the target track: this phone ([computer] null) or a paired computer. */
class TargetOption(val computer: Computer?) {
    val fingerprint: String get() = computer?.fingerprint ?: ""
    val label: String get() = Computers.pillLabel(computer)
    val color: Int get() = if (computer == null) Tuck.SAGE else ButtonRing.VIOLET
}

/** A small phone (upright) or screen (on a stand) around ([cx], [cy]), for the pill and the track's stops, and for the screenshot track's. */
internal fun drawTargetIcon(canvas: Canvas, computer: Boolean, cx: Float, cy: Float, dp: Float, line: Paint, box: RectF) {
    if (computer) {
        box.set(cx - 5.5f * dp, cy - 4.5f * dp, cx + 5.5f * dp, cy + 2.5f * dp)
        canvas.drawRoundRect(box, 1.2f * dp, 1.2f * dp, line)
        canvas.drawLine(cx - 3f * dp, cy + 5f * dp, cx + 3f * dp, cy + 5f * dp, line)
    } else {
        box.set(cx - 3.5f * dp, cy - 5.5f * dp, cx + 3.5f * dp, cy + 5.5f * dp)
        canvas.drawRoundRect(box, 1.6f * dp, 1.6f * dp, line)
    }
}

/**
 * The target pill under the button: where dictation is typed. It reads "Phone" with a small
 * phone, or the computer's short name with a small screen and a violet edge. A tap opens the
 * target track ([TargetTrackView]); the pill itself changes nothing, so a stray touch cannot
 * send dictation somewhere else. Drawn like the Settings and Screenshot pills, which it sits under.
 */
class TargetPillView(context: Context) : View(context) {

    var onTap: (() -> Unit)? = null

    /** The word on the pill, and whether it names a computer. */
    fun show(label: String, computer: Boolean) {
        if (label == this.label && computer == this.computer) return
        this.label = label
        this.computer = computer
        contentDescription = "Dictation types on ${if (computer) label else "this phone"}. Tap to choose."
        invalidate()
    }

    private var label = "Phone"
    private var computer = false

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
        contentDescription = "Dictation types on this phone. Tap to choose."
    }

    override fun onDraw(canvas: Canvas) {
        val accent = if (computer) ButtonRing.VIOLET else Tuck.SAGE
        val iconW = 11f * dp
        val gap = 4f * dp
        val labelW = text.measureText(label)
        val w = minOf(iconW + gap + labelW + 18f * dp, width - 8f * dp)
        val h = PillLayout.SETTINGS_PILL_H_DP * dp
        val r = h / 2f
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        line.color = ButtonRing.EDGE_OUT
        line.strokeWidth = 1f * dp
        canvas.drawRoundRect(body.left - 0.5f * dp, body.top - 0.5f * dp, body.right + 0.5f * dp, body.bottom + 0.5f * dp, r, r, line)
        canvas.drawRoundRect(body, r, r, fill)
        line.color = accent
        canvas.drawRoundRect(body.left + 0.5f * dp, body.top + 0.5f * dp, body.right - 0.5f * dp, body.bottom - 0.5f * dp, r, r, line)

        val start = (width - iconW - gap - labelW) / 2f
        val cy = height / 2f
        line.strokeWidth = 1.4f * dp
        drawTargetIcon(canvas, computer, start + iconW / 2f, cy, dp, line, icon)
        canvas.drawText(label, start + iconW + gap, cy - (text.ascent() + text.descent()) / 2f, text)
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
        /** The window: the drawn pill with room around it for a finger. */
        const val WINDOW_W_DP = 96
        const val WINDOW_H_DP = 36
    }
}

/**
 * The target track, opened from [TargetPillView]: one stop for this phone and one for each
 * computer that answers. Taps do nothing: a stop is picked with a V drawn on the track, like
 * the volume presets; the gesture and the drawing are [VTrackView]'s.
 */
class TargetTrackView(context: Context, private val options: List<TargetOption>) :
    VTrackView(context, TrackStops.target(options.size)) {

    var onCommit: ((TargetOption) -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 1.4f * dp
    }
    private val box = RectF()

    init {
        contentDescription = "Where dictation is typed. Hold, dip down, slide to a stop, then rise to apply."
    }

    override fun label(i: Int) = options[i].label
    override fun color(i: Int) = options[i].color
    override fun picked(i: Int) { onCommit?.invoke(options[i]) }
    override fun drawInStop(canvas: Canvas, i: Int, cx: Float, cy: Float) =
        drawTargetIcon(canvas, options[i].computer != null, cx, cy, dp, line, box)
}

/**
 * Shows, places and takes down the target pill and its track for the service, the way
 * [SettingsPill] does for its pill. [drawnBelow] is how far what is drawn above the pill (the
 * Glyph pill, the Settings pill, the Screenshot pill) reaches past the button's window. [options] are the track's
 * stops as they stand now and [current] the fingerprint dictation goes to (blank for the phone).
 * Everything runs on the main thread.
 */
class TargetPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val drawnBelow: () -> Int,
    private val options: () -> List<TargetOption>,
    private val current: () -> String,
    /** The track is about to open: close what else is open, and look again for who answers. */
    private val onOpen: () -> Unit,
    private val onPick: (TargetOption) -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (String, Long) -> Unit,
) {
    private var view: TargetPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var track: TargetTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    private var alpha = 1f
    private var label = "Phone"
    private var computer = false
    private val handler = Handler(Looper.getMainLooper())
    private val closeTrack = Runnable { hideTrack() }
    /** A tap on the pill closes an open track through its outside touch first; this keeps it from reopening. */
    private var closedOutsideAt = 0L
    /** A finger is on the open track and has not finished a V. */
    private var fingerDown = false
    /** The stops changed while [fingerDown]; the track is rebuilt when the finger lifts. */
    private var rebuildPending = false
    /** When the posted [closeTrack] runs, in uptime milliseconds. */
    private var closeAt = 0L

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    /** What the pill reads, shown now or when it is next shown. */
    fun set(label: String, computer: Boolean) {
        this.label = label
        this.computer = computer
        view?.show(label, computer)
    }

    fun show() {
        val bubble = bubble() ?: return
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            (TargetPillView.WINDOW_W_DP * dp).toInt(), (TargetPillView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = TargetPillView(service).also {
            it.onTap = { pillTapped() }
            it.alpha = alpha
            it.show(label, computer)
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

    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().settingsBelow(drawnBelow(), (TargetPillView.WINDOW_H_DP * dp).toInt())

    val trackOpen: Boolean get() = track != null

    /** The stops changed (a computer started or stopped answering): an open track is drawn again with them. */
    fun optionsChanged() {
        if (track == null) return
        // A new track window would not get the rest of a V being drawn: rebuild once it lifts.
        if (fingerDown) {
            rebuildPending = true
            return
        }
        // A pending close (the brief one after a pick) keeps its deadline on the new track.
        val due = if (handler.hasCallbacks(closeTrack)) closeAt else -1L
        hideTrack()
        showTrack(quiet = true)
        if (track != null && due >= 0) {
            val left = due - SystemClock.uptimeMillis()
            if (left < IDLE_MS) scheduleClose(left.coerceAtLeast(0))
        }
    }

    /** The finger left the track without a pick: run a rebuild that waited for it. */
    private fun fingerLifted() {
        fingerDown = false
        if (rebuildPending) {
            rebuildPending = false
            optionsChanged()
        }
    }

    private fun pillTapped() {
        onActivity()
        when {
            track != null -> hideTrack()
            SystemClock.uptimeMillis() - closedOutsideAt > REOPEN_GUARD_MS -> {
                onOpen()
                showTrack(quiet = false)
            }
        }
    }

    private fun showTrack(quiet: Boolean) {
        if (track != null) return
        val bubble = bubble() ?: return
        val pill = params ?: return
        val stops = options()
        if (stops.size < 2) {
            if (!quiet) showFeedback(Computers.NOTHING_ANSWERS, FEEDBACK_MS)
            return
        }
        val p = WindowManager.LayoutParams(
            (VTrackView.W_DP * dp).toInt(), (VTrackView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Outside touches are reported (to close the track) and still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionTrack(p, bubble, pill)
        val now = current()
        // Wire outside apply: there "handler" would be View.handler, not the timer's owner.
        // Every callback ignores a track that was already replaced; its events can still arrive.
        val t = TargetTrackView(service, stops)
        t.current = stops.indexOfFirst { it.fingerprint == now }
        t.onTouch = {
            if (track === t) {
                fingerDown = true
                handler.removeCallbacks(closeTrack)
                onActivity()
            }
        }
        t.onLost = {
            if (track === t) {
                fingerLifted()
                // A V commits on MOVE; a later CANCEL must keep its brief post-pick close.
                if (!handler.hasCallbacks(closeTrack)) scheduleClose(IDLE_MS)
            }
        }
        t.onCommit = { option ->
            if (track === t) {
                // The V is done, so the pick's own rebuild, or one held back, may go ahead.
                fingerDown = false
                onPick(option)
                if (rebuildPending) {
                    rebuildPending = false
                    optionsChanged()
                }
                scheduleClose(CLOSE_AFTER_PICK_MS)
            }
        }
        t.onTap = {
            if (track === t) {
                fingerLifted()
                // A held-back rebuild may have closed the track (one stop left).
                if (track != null) {
                    showFeedback("Taps do nothing. Draw a V: dip, slide, rise.", FEEDBACK_MS)
                    scheduleClose(IDLE_MS)
                }
            }
        }
        t.onCancel = {
            if (track === t) {
                fingerLifted()
                // A held-back rebuild may have closed the track (one stop left).
                if (track != null) {
                    showFeedback("Cancelled, nothing changed", FEEDBACK_MS)
                    scheduleClose(IDLE_MS)
                }
            }
        }
        t.onOutside = {
            if (track === t) {
                closedOutsideAt = SystemClock.uptimeMillis()
                hideTrack()
            }
        }
        wm.addView(t, p)
        track = t
        trackParams = p
        scheduleClose(IDLE_MS)
    }

    /** Closes the track if it is open. Safe to call at any time. */
    fun hideTrack() {
        handler.removeCallbacks(closeTrack)
        fingerDown = false
        rebuildPending = false
        val t = track ?: return
        wm.removeView(t)
        track = null
        trackParams = null
    }

    private fun scheduleClose(delayMs: Long) {
        handler.removeCallbacks(closeTrack)
        closeAt = SystemClock.uptimeMillis() + delayMs
        handler.postDelayed(closeTrack, delayMs)
    }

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

    private companion object {
        const val FEEDBACK_MS = 2000L
        /** An open track closes itself after this long untouched, like the volume track. */
        const val IDLE_MS = 6000L
        const val CLOSE_AFTER_PICK_MS = 700L
        const val REOPEN_GUARD_MS = 800L
    }
}
