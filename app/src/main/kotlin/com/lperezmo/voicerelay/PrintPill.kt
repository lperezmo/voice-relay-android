package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Paint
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
 * The Print pill: a gold printer and "Print". On the lock screen it sits under the Glyph pill,
 * as narrow as it; unlocked it is one of the link pills under the button ([linked]), as wide as
 * the Settings and Screenshot pills and lined up like them. A tap opens its track ([PrintTrackView]) and prints nothing by itself. After a label
 * went out the pill shows a check and a gold edge while a gold line drains for
 * [PrintPill.LOCKOUT_MS], and takes no tap until it has drained. With no prints left before an
 * unlock it shows dim.
 */
class PrintPillView(context: Context, private val linked: Boolean = false) : View(context) {

    /** A tap; it is told when the finger went down (uptime, ms). */
    var onTap: ((pressedAt: Long) -> Unit)? = null
    /** When the finger of the touch being lifted went down, so [performClick] can pass it on. */
    private var pressedAt = 0L

    /** When the last print went out ([SystemClock.uptimeMillis]), or 0 for none. */
    var printedAt = 0L
        set(value) {
            field = value
            invalidate()
        }

    /** True once the prints allowed before an unlock are used up. */
    var spent = false
        set(value) {
            if (field == value) return
            field = value
            contentDescription = if (value) SPENT_DESCRIPTION else DESCRIPTION
            invalidate()
        }

    private val dp = context.resources.displayMetrics.density
    private val skin = PillSkin(dp)
    private val body = RectF()
    private val printer = Path()
    private var downX = 0f
    private var downY = 0f

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = DESCRIPTION
    }

    override fun onDraw(canvas: Canvas) {
        val w = minOf((if (linked) PillLayout.LINK_PILL_W_DP else PillLayout.PRINT_PILL_W_DP) * dp, width - 2f * dp)
        val h = PillLayout.PRINT_PILL_H_DP * dp
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        val left = PrintPill.drainLeft(SystemClock.uptimeMillis(), printedAt)
        val printing = left > 0f
        skin.drawFill(canvas, body)
        if (printing) skin.drawDrain(canvas, body, left)
        skin.drawEdge(canvas, body, if (printing) PillSkin.COLOR_GOLD else PillSkin.COLOR_EDGE)

        val colour = if (spent && !printing) PillSkin.COLOR_TEXT_DIM else PillSkin.COLOR_GOLD
        val box = PillSkin.ICON_DP * dp
        val gap = (if (linked) PillSkin.LINK_ICON_GAP_DP else PillSkin.ICON_GAP_DP) * dp
        val label = skin.text
        label.color = if (spent && !printing) PillSkin.COLOR_TEXT_DIM else PillSkin.COLOR_TEXT
        val textW = label.measureText(LABEL)
        // Among the link pills the icons share a column at the left end; alone it is centred.
        val startX = if (linked) body.left + PillSkin.LINK_PAD_DP * dp else body.centerX() - (box + gap + textW) / 2f
        val cy = body.centerY()
        skin.icon.color = colour
        if (printing) drawCheck(canvas, startX, cy - box / 2f) else drawPrinter(canvas, startX, cy - box / 2f)
        canvas.drawText(LABEL, startX + box + gap, skin.baseline(cy), label)
        label.color = PillSkin.COLOR_TEXT
        skin.icon.color = PillSkin.COLOR_ICON
        if (printing) postInvalidateOnAnimation()
    }

    /** A printer in the 12 dp box at ([x], [y]): the paper sticking out of the top, the body, the label coming out of the bottom. */
    private fun drawPrinter(canvas: Canvas, x: Float, y: Float) {
        val u = dp
        printer.reset()
        printer.moveTo(x + 3.5f * u, y + 4f * u)
        printer.lineTo(x + 3.5f * u, y + 1.5f * u)
        printer.lineTo(x + 8.5f * u, y + 1.5f * u)
        printer.lineTo(x + 8.5f * u, y + 4f * u)
        canvas.drawPath(printer, skin.icon)
        canvas.drawRoundRect(x + 1.2f * u, y + 4f * u, x + 10.8f * u, y + 8.6f * u, 1.2f * u, 1.2f * u, skin.icon)
        canvas.drawRect(x + 3.5f * u, y + 7f * u, x + 8.5f * u, y + 10.5f * u, skin.icon)
    }

    /** A check mark in the 12 dp box at ([x], [y]). */
    private fun drawCheck(canvas: Canvas, x: Float, y: Float) {
        val u = dp
        printer.reset()
        printer.moveTo(x + 2f * u, y + 6.3f * u)
        printer.lineTo(x + 4.8f * u, y + 9f * u)
        printer.lineTo(x + 10f * u, y + 3.2f * u)
        canvas.drawPath(printer, skin.icon)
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

    /** A short buzz for a print that went out. */
    fun buzz() = performHapticFeedback(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)

    companion object {
        const val LABEL = "Print"
        const val DESCRIPTION = "Print a label. Tap to choose"
        const val SPENT_DESCRIPTION = "No date labels left. Unlock the phone to print more."
        /** The window: the drawn pill with room around it for a finger. */
        const val WINDOW_W_DP = 64
        const val WINDOW_H_DP = 36
        /** The window's width among the link pills, like theirs. */
        const val LINKED_WINDOW_W_DP = ScreenshotPillView.WINDOW_W_DP
    }
}

/**
 * The Print pill's track: Date, and Snap when it can work ([PrintStops.available]), in the
 * Print pill's gold. Taps do nothing: a label prints only with a V drawn on the track, like the
 * other tracks; the gesture and the drawing are [VTrackView]'s.
 */
class PrintTrackView(context: Context, private val options: List<PrintStop>) :
    VTrackView(context, TrackStops.target(options.size)) {

    var onCommit: ((PrintStop) -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 1.4f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val box = RectF()

    init {
        contentDescription = PrintStops.trackDescription(options)
        // A screen reader cannot draw the V: each stop is also an action of the track.
        for (stop in options) {
            ViewCompat.addAccessibilityAction(this, stop.spoken) { _, _ ->
                onCommit?.invoke(stop)
                true
            }
        }
    }

    override fun label(i: Int) = options[i].label
    override fun color(i: Int) = PillSkin.COLOR_GOLD
    override fun picked(i: Int) { onCommit?.invoke(options[i]) }
    override fun drawInStop(canvas: Canvas, i: Int, cx: Float, cy: Float) = when (options[i]) {
        PrintStop.DATE -> drawCalendar(canvas, cx, cy)
        PrintStop.SNAP -> drawCamera(canvas, cx, cy)
        PrintStop.MANY -> drawMany(canvas, cx, cy)
    }

    /** Four small boxes: several things at once. */
    private fun drawMany(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp
        for ((x, y) in listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)) {
            val mx = cx + x * 3f * u
            val my = cy + y * 3f * u
            box.set(mx - 2.2f * u, my - 2.2f * u, mx + 2.2f * u, my + 2.2f * u)
            canvas.drawRoundRect(box, 0.8f * u, 0.8f * u, line)
        }
    }

    /** A small calendar page: the page, the line under its top and the two rings. */
    private fun drawCalendar(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp
        box.set(cx - 5f * u, cy - 4f * u, cx + 5f * u, cy + 5f * u)
        canvas.drawRoundRect(box, 1.2f * u, 1.2f * u, line)
        canvas.drawLine(cx - 5f * u, cy - 1f * u, cx + 5f * u, cy - 1f * u, line)
        canvas.drawLine(cx - 2.5f * u, cy - 5.5f * u, cx - 2.5f * u, cy - 2.5f * u, line)
        canvas.drawLine(cx + 2.5f * u, cy - 5.5f * u, cx + 2.5f * u, cy - 2.5f * u, line)
    }

    /** A small camera: the body, the lens and the bump on top. */
    private fun drawCamera(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp
        box.set(cx - 6f * u, cy - 3f * u, cx + 6f * u, cy + 5f * u)
        canvas.drawRoundRect(box, 1.5f * u, 1.5f * u, line)
        canvas.drawCircle(cx, cy + 1f * u, 2.3f * u, line)
        canvas.drawLine(cx - 2.5f * u, cy - 3f * u, cx - 1.5f * u, cy - 5f * u, line)
        canvas.drawLine(cx - 1.5f * u, cy - 5f * u, cx + 1.5f * u, cy - 5f * u, line)
        canvas.drawLine(cx + 1.5f * u, cy - 5f * u, cx + 2.5f * u, cy - 3f * u, line)
    }
}

/**
 * Shows, places and takes down the [PrintPillView] window and its track for the service. [bubble] reads the
 * button's window as it is now, [drawnBelow] how far what is drawn under the button (the Glyph
 * pill) reaches past the bottom of its window ([PillLayout.printPill]). Its window goes over
 * the lower part of the Glyph pill's touch window, so it is added after it and raised with it.
 * Unlocked it goes among the link pills instead, its drawn top [linkTop] past the bottom of the
 * button's window ([PillLayout.linkTop]).
 * A tap opens the track with [stops] as they stand then, unless [onOpen] says no; the track
 * goes the way the screenshot track does ([ScreenshotPill]). Everything runs on the main thread.
 */
class PrintPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    /** How far the open rail is slid sideways now, in px: the pill goes with it. */
    private val slide: () -> Int = { 0 },
    private val drawnBelow: () -> Int,
    private val linkTop: () -> Int,
    private val stops: () -> List<PrintStop>,
    /** The pill was tapped with the track shut: close what else is open. False keeps the track shut. */
    private val onOpen: () -> Boolean,
    /** A V was completed on a stop. The track's window is gone by now. */
    private val onPick: (PrintStop) -> Unit,
    /** The track opened or closed. */
    private val onTrackChanged: () -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (String, Long) -> Unit,
) {
    private var view: PrintPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var track: PrintTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private val closeTrack = Runnable { hideTrack() }
    /** A press on the pill closes an open track through its outside touch first; [TrackReopen] keeps that same press from reopening it. */
    private var closedOutsideAt = 0L
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f
    private var printedAt = 0L
    private var spent = false
    /** The pill that is up is the unlocked one, among the link pills. */
    private var linked = false

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    /**
     * Shows it under the Glyph pill, or among the link pills when [linked] (the phone is
     * unlocked), adding the window if it is not up, or moves it there.
     */
    fun show(linked: Boolean) {
        val bubble = bubble() ?: return
        // The two differ in width and place: the other one goes first, with its track.
        if (this.linked != linked) hide()
        this.linked = linked
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            ((if (linked) PrintPillView.LINKED_WINDOW_W_DP else PrintPillView.WINDOW_W_DP) * dp).toInt(), (PrintPillView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = PrintPillView(service, linked).also {
            it.onTap = { pressedAt -> pillTapped(pressedAt) }
            it.alpha = alpha
            it.printedAt = printedAt
            it.spent = spent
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

    /** Keeps it in its place as the button moves, or as a pill above it comes or goes, and its open track with it. */
    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(p, bubble)) wm.updateViewLayout(v, p)
        val t = track ?: return
        val tp = trackParams ?: return
        positionTrack(tp, bubble, p)
        wm.updateViewLayout(t, tp)
    }

    /** Re-adds it over the windows that were just added or raised over it, and its open track over it. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
        val t = track ?: return
        val tp = trackParams ?: return
        wm.removeViewImmediate(t)
        wm.addView(t, tp)
    }

    /** Fades it with the other pills when they dim. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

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
            // Outside touches are reported (to close the track) and still reach what is under it.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionTrack(p, bubble, pill)
        // Set one by one, not in an apply: there "handler" would be the view's own.
        val t = PrintTrackView(service, options)
        t.onTouch = {
            // Never closed under a finger: the count starts again when the touch ends without a pick.
            handler.removeCallbacks(closeTrack)
            onActivity()
        }
        t.onLost = { scheduleClose(IDLE_MS) }
        t.onCommit = { stop ->
            // Once this touch is dealt with the track's window goes at once, and only then is the
            // stop acted on: Snap's viewfinder opens over where the track was.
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
            showFeedback(PrintStops.CANCELLED, FEEDBACK_MS)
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
     * reader reaches the stops through its own menu and never touches the track.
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

    /** A label went out at [now]: the check, the gold edge and the drain, and a buzz. */
    fun printed(now: Long) {
        printedAt = now
        view?.printedAt = now
        view?.buzz()
    }

    /** Whether the prints allowed before an unlock are used up: the pill shows dim. */
    fun spent(spent: Boolean) {
        this.spent = spent
        view?.spent = spent
    }

    /** True while the drain after the last print still runs: a tap then does nothing. */
    fun busy(now: Long): Boolean = drainLeft(now, printedAt) > 0f

    /**
     * How far its window reaches past the bottom of the button's window, for the button's bounds:
     * the lower of its two places, so the button does not move as the phone locks or unlocks.
     */
    fun below(): Int {
        val h = (PrintPillView.WINDOW_H_DP * dp).toInt()
        return maxOf(layout().printBelow(drawnBelow(), h), layout().linkBelow(linkTop(), h))
    }

    /** True when [p] moved. */
    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val spot = if (linked) layout().linkPill(bubble.x, bubble.y, p.width, p.height, linkTop(), screenW, screenH)
        else layout().printPill(bubble.x, bubble.y, p.width, p.height, drawnBelow(), screenW, screenH)
        val x = spot.x + slide()
        if (x == p.x && spot.y == p.y) return false
        p.x = x
        p.y = spot.y
        return true
    }

    companion object {
        /** After a print the pill takes no tap for this long, while its gold line drains. */
        const val LOCKOUT_MS = 2000L
        /** How long the line about the print shows beside the cluster. */
        const val FEEDBACK_MS = 2500L
        /** The line while a label is on its way: Fridge Labels may take a while to reach the printer. */
        const val WORKING_MS = 15_000L
        /** The line with how the print ended, which can be long. */
        const val RESULT_MS = 4000L
        /** An open track closes itself after this long untouched, like the other tracks. */
        const val IDLE_MS = 6000L

        /**
         * How the phone stands for the Print pill: true locked (prints are counted), false
         * unlocked (they are not), and null just after an unlock ([unlockSeen]) while the
         * keyguard still reads locked, when the pill is away and nothing prints.
         */
        fun lock(keyguardLocked: Boolean, unlockSeen: Boolean): Boolean? = when {
            !keyguardLocked -> false
            unlockSeen -> null
            else -> true
        }

        /**
         * Whether the Print pill shows: with its setting on and Fridge Labels installed, when
         * the cluster is open the way the Hide pill is (not hidden, not tucked away, no popup
         * open over it), locked or not, but not in between ([lock] null).
         */
        fun shows(
            enabled: Boolean, installed: Boolean, clusterHidden: Boolean, tucked: Boolean,
            popupsOpen: Boolean, locked: Boolean?,
        ): Boolean = enabled && installed && locked != null && !clusterHidden && !tucked && !popupsOpen

        /**
         * The part of the drain line left at [now] after a print at [printedAt]: 1 right after
         * it, 0 once [LOCKOUT_MS] has passed, and 0 with no print yet ([printedAt] 0).
         */
        fun drainLeft(now: Long, printedAt: Long): Float {
            if (printedAt <= 0L) return 0f
            val gone = now - printedAt
            if (gone < 0L || gone >= LOCKOUT_MS) return 0f
            return 1f - gone.toFloat() / LOCKOUT_MS
        }
    }
}
