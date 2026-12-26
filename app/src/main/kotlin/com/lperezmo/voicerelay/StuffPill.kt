package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
 * The Stuff pill: a small camera and "Stuff". On the lock screen it sits under the Print pill,
 * as narrow as it; unlocked it is the link pill under Print ([linked]), drawn like the Settings
 * and Screenshot pills. A tap opens its track ([StuffTrackView]); the pill itself opens
 * nothing, so a stray touch cannot open Where Is My Stuff's camera ([Stuff]).
 */
class StuffPillView(context: Context, private val linked: Boolean = false) : View(context) {

    /** A tap; it is told when the finger went down (uptime, ms). */
    var onTap: ((pressedAt: Long) -> Unit)? = null
    /** When the finger of the touch being lifted went down, so [performClick] can pass it on. */
    private var pressedAt = 0L

    private val dp = context.resources.displayMetrics.density
    private val skin = PillSkin(dp)
    private val body = RectF()
    private val box = RectF()
    private val bump = Path()
    private var downX = 0f
    private var downY = 0f

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = Stuff.DESCRIPTION
    }

    override fun onDraw(canvas: Canvas) {
        if (linked) return skin.drawLinkPill(canvas, width, height, Stuff.LABEL) { cx, cy -> drawCamera(canvas, cx, cy) }
        // Alone under the Print pill: as narrow as it, the icon and the word centred.
        val w = minOf(PillLayout.PRINT_PILL_W_DP * dp, width - 2f * dp)
        val h = PillLayout.PRINT_PILL_H_DP * dp
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        skin.drawFill(canvas, body)
        skin.drawEdge(canvas, body)
        val icon = PillSkin.ICON_DP * dp
        val gap = PillSkin.ICON_GAP_DP * dp
        val startX = body.centerX() - (icon + gap + skin.text.measureText(Stuff.LABEL)) / 2f
        val cy = body.centerY()
        drawCamera(canvas, startX + icon / 2f, cy)
        canvas.drawText(Stuff.LABEL, startX + icon + gap, skin.baseline(cy), skin.text)
    }

    /** A small camera in the 12 dp icon box around ([cx], [cy]): the body, the lens and the bump on top. */
    private fun drawCamera(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp
        box.set(cx - 5f * u, cy - 2.6f * u, cx + 5f * u, cy + 4.4f * u)
        canvas.drawRoundRect(box, 1.3f * u, 1.3f * u, skin.icon)
        canvas.drawCircle(cx, cy + 0.9f * u, 1.9f * u, skin.icon)
        bump.reset()
        bump.moveTo(cx - 2.2f * u, cy - 2.6f * u)
        bump.lineTo(cx - 1.3f * u, cy - 4.4f * u)
        bump.lineTo(cx + 1.3f * u, cy - 4.4f * u)
        bump.lineTo(cx + 2.2f * u, cy - 2.6f * u)
        canvas.drawPath(bump, skin.icon)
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
        /** The window: the drawn pill with room around it for a finger, the Print pill's sizes. */
        const val WINDOW_W_DP = PrintPillView.WINDOW_W_DP
        const val WINDOW_H_DP = PrintPillView.WINDOW_H_DP
        const val LINKED_WINDOW_W_DP = PrintPillView.LINKED_WINDOW_W_DP
    }
}

/**
 * The Stuff pill's track: Camera when Where Is My Stuff has its camera screen, and Open for the
 * app itself ([Stuff.available]). Taps do nothing: Where Is My Stuff opens only with a V drawn
 * on the track, like the other tracks; the gesture and the drawing are [VTrackView]'s. No stop
 * is ever "on".
 */
class StuffTrackView(context: Context, private val options: List<StuffStop>) :
    VTrackView(context, TrackStops.target(options.size)) {

    var onCommit: ((StuffStop) -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 1.4f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val box = RectF()
    private val path = Path()

    init {
        contentDescription = Stuff.trackDescription(options)
        // A screen reader cannot draw the V: each stop is also an action of the track.
        for (stop in options) {
            ViewCompat.addAccessibilityAction(this, stop.spoken) { _, _ ->
                onCommit?.invoke(stop)
                true
            }
        }
    }

    override fun label(i: Int) = options[i].label
    override fun color(i: Int) = Tuck.SAGE
    override fun picked(i: Int) { onCommit?.invoke(options[i]) }
    override fun drawInStop(canvas: Canvas, i: Int, cx: Float, cy: Float) = when (options[i]) {
        StuffStop.CAMERA -> drawCamera(canvas, cx, cy)
        StuffStop.OPEN -> drawOpen(canvas, cx, cy)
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

    /** An app being opened: a box with its top right corner cut away, and an arrow leaving through it. */
    private fun drawOpen(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp
        path.reset()
        path.moveTo(cx - 0.5f * u, cy - 4.5f * u)
        path.lineTo(cx - 5f * u, cy - 4.5f * u)
        path.lineTo(cx - 5f * u, cy + 5f * u)
        path.lineTo(cx + 4.5f * u, cy + 5f * u)
        path.lineTo(cx + 4.5f * u, cy + 0.5f * u)
        canvas.drawPath(path, line)
        canvas.drawLine(cx - 0.5f * u, cy + 0.5f * u, cx + 5.5f * u, cy - 5.5f * u, line)
        canvas.drawLine(cx + 2f * u, cy - 5.5f * u, cx + 5.5f * u, cy - 5.5f * u, line)
        canvas.drawLine(cx + 5.5f * u, cy - 5.5f * u, cx + 5.5f * u, cy - 2f * u, line)
    }
}

/**
 * Shows, places and takes down the [StuffPillView] window and its track for the service, the
 * way [PrintPill] does for its pill. On the lock screen it goes under the Print pill, or in its
 * place when that is not there ([printShown]); [drawnBelow] is how far what is drawn under the
 * button (the Glyph pill) reaches past the bottom of its window. Unlocked it goes among the
 * link pills, its drawn top [linkTop] past the bottom of the button's window
 * ([PillLayout.linkTop]). A tap opens the track with [stops] as they stand then, unless
 * [onOpen] says no; the track goes the way the screenshot track does ([ScreenshotPill]).
 * Everything runs on the main thread.
 */
class StuffPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    /** How far the open rail is slid sideways now, in px: the pill goes with it. */
    private val slide: () -> Int = { 0 },
    private val drawnBelow: () -> Int,
    /** Whether the Print pill has its place on the lock screen: this pill then sits a row lower. */
    private val printShown: () -> Boolean,
    private val linkTop: () -> Int,
    private val stops: () -> List<StuffStop>,
    /** The pill was tapped with the track shut: close what else is open. False keeps the track shut. */
    private val onOpen: () -> Boolean,
    /** A V was completed on a stop. The track's window is gone by now. */
    private val onPick: (StuffStop) -> Unit,
    /** The track opened or closed. */
    private val onTrackChanged: () -> Unit,
    private val onActivity: () -> Unit,
    private val showFeedback: (String, Long) -> Unit,
) {
    private var view: StuffPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var track: StuffTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private val closeTrack = Runnable { hideTrack() }
    /** A press on the pill closes an open track through its outside touch first; [TrackReopen] keeps that same press from reopening it. */
    private var closedOutsideAt = 0L
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f
    /** The pill that is up is the unlocked one, among the link pills. */
    private var linked = false

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)
    private val windowH get() = (StuffPillView.WINDOW_H_DP * dp).toInt()

    /** Shows it under the Print pill, or among the link pills when [linked] (the phone is unlocked), or moves it there. */
    fun show(linked: Boolean) {
        val bubble = bubble() ?: return
        // The two differ in width and place: the other one goes first, with its track.
        if (this.linked != linked) hide()
        this.linked = linked
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            ((if (linked) StuffPillView.LINKED_WINDOW_W_DP else StuffPillView.WINDOW_W_DP) * dp).toInt(), windowH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = StuffPillView(service, linked).also {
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
        // Installed, but with neither a camera screen nor anything to open: say so.
        if (options.isEmpty()) return showFeedback(Stuff.NOT_OPENED, Stuff.FEEDBACK_MS)
        val p = WindowManager.LayoutParams(
            (VTrackView.W_DP * dp).toInt(), (VTrackView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Outside touches are reported (to close the track) and still reach what is under it.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionTrack(p, bubble, pill)
        // Set one by one, not in an apply: there "handler" would be the view's own.
        val t = StuffTrackView(service, options)
        t.onTouch = {
            // Never closed under a finger: the count starts again when the touch ends without a pick.
            handler.removeCallbacks(closeTrack)
            onActivity()
        }
        t.onLost = { scheduleClose(IDLE_MS) }
        t.onCommit = { stop ->
            // Once this touch is dealt with the track's window goes at once, and only then is the
            // stop acted on: the camera opens over where the track was.
            handler.post {
                if (track === t) {
                    takeDownTrack(immediate = true)
                    onPick(stop)
                }
            }
        }
        t.onTap = {
            showFeedback(ScreenshotStops.TAPS, TRACK_FEEDBACK_MS)
            scheduleClose(IDLE_MS)
        }
        t.onCancel = {
            showFeedback(Stuff.CANCELLED, TRACK_FEEDBACK_MS)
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

    /**
     * How far its window reaches past the bottom of the button's window, for the button's bounds:
     * the lower of its two places, so the button does not move as the phone locks or unlocks.
     */
    fun below(): Int {
        val l = layout()
        return maxOf(l.printBelow(l.stuffUnder(drawnBelow(), windowH, printShown()), windowH), l.linkBelow(linkTop(), windowH))
    }

    /** True when [p] moved. */
    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val l = layout()
        val spot = if (linked) l.linkPill(bubble.x, bubble.y, p.width, p.height, linkTop(), screenW, screenH)
        else l.printPill(bubble.x, bubble.y, p.width, p.height, l.stuffUnder(drawnBelow(), p.height, printShown()), screenW, screenH)
        val x = spot.x + slide()
        if (x == p.x && spot.y == p.y) return false
        p.x = x
        p.y = spot.y
        return true
    }

    companion object {
        /** How long the track's own lines (taps do nothing, cancelled) show, like the other tracks'. */
        private const val TRACK_FEEDBACK_MS = 2000L
        /** An open track closes itself after this long untouched, like the other tracks. */
        private const val IDLE_MS = 6000L

        /** Whether Where Is My Stuff is installed, and not turned off. */
        fun installed(context: Context): Boolean = try {
            context.packageManager.getApplicationInfo(Stuff.PKG, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        /** Where Is My Stuff's camera screen: it takes the photos, asks for the place and reads them itself. */
        fun cameraIntent(): Intent = Intent(Stuff.CAPTURE_ACTION)
            .setClassName(Stuff.PKG, Stuff.CAPTURE_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** True when the installed Where Is My Stuff has the camera screen and lets other apps open it. */
        fun cameraAnswers(context: Context): Boolean = try {
            val found = context.packageManager.resolveActivity(cameraIntent(), 0)?.activityInfo
            found != null && found.exported && found.enabled && found.packageName == Stuff.PKG
        } catch (_: Exception) {
            false
        }

        /** The app itself, for the Open stop; null when it cannot be opened. */
        fun appIntent(context: Context): Intent? =
            context.packageManager.getLaunchIntentForPackage(Stuff.PKG)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
