package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * The Print pill under the Glyph pill, shown only on the lock screen: a gold printer and
 * "Print". One tap prints a fridge date label at once. After a print the pill shows a check
 * and a gold edge while a gold line drains for [PrintPill.LOCKOUT_MS], and takes no second tap
 * until it has drained. With no prints left before an unlock it shows dim.
 */
class PrintPillView(context: Context) : View(context) {

    var onTap: (() -> Unit)? = null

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
        val w = minOf(PillLayout.PRINT_PILL_W_DP * dp, width - 2f * dp)
        val h = PillLayout.PRINT_PILL_H_DP * dp
        body.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        val left = PrintPill.drainLeft(SystemClock.uptimeMillis(), printedAt)
        val printing = left > 0f
        skin.drawFill(canvas, body)
        if (printing) skin.drawDrain(canvas, body, left)
        skin.drawEdge(canvas, body, if (printing) PillSkin.COLOR_GOLD else PillSkin.COLOR_EDGE)

        val colour = if (spent && !printing) PillSkin.COLOR_TEXT_DIM else PillSkin.COLOR_GOLD
        val box = PillSkin.ICON_DP * dp
        val gap = PillSkin.ICON_GAP_DP * dp
        val label = skin.text
        label.color = if (spent && !printing) PillSkin.COLOR_TEXT_DIM else PillSkin.COLOR_TEXT
        val textW = label.measureText(LABEL)
        val startX = body.centerX() - (box + gap + textW) / 2f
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
                if (moved < Tuck.TAP_SLOP_DP * dp) performClick()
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

    /** A short buzz for a print that went out. */
    fun buzz() = performHapticFeedback(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)

    companion object {
        const val LABEL = "Print"
        const val DESCRIPTION = "Print a date label"
        const val SPENT_DESCRIPTION = "No date labels left. Unlock the phone to print more."
        /** The window: the drawn pill with room around it for a finger. */
        const val WINDOW_W_DP = 64
        const val WINDOW_H_DP = 36
    }
}

/**
 * Shows, places and takes down the [PrintPillView] window for the service. [bubble] reads the
 * button's window as it is now, [drawnBelow] how far what is drawn under the button (the Glyph
 * pill) reaches past the bottom of its window ([PillLayout.printPill]). Its window goes over
 * the lower part of the Glyph pill's touch window, so it is added after it and raised with it.
 * Everything runs on the main thread.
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
    private val onTap: () -> Unit,
) {
    private var view: PrintPillView? = null
    private var params: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f
    private var printedAt = 0L
    private var spent = false

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    /** Shows it under the Glyph pill, adding the window if it is not up, or moves it there. */
    fun show() {
        val bubble = bubble() ?: return
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            (PrintPillView.WINDOW_W_DP * dp).toInt(), (PrintPillView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = PrintPillView(service).also {
            it.onTap = onTap
            it.alpha = alpha
            it.printedAt = printedAt
            it.spent = spent
        }
        wm.addView(v, p)
        view = v
        params = p
    }

    fun hide() {
        val v = view ?: return
        v.animate().cancel()
        wm.removeView(v)
        view = null
        params = null
    }

    /** Keeps it under the Glyph pill as the button moves, or as the Glyph pill comes or goes. */
    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(p, bubble)) wm.updateViewLayout(v, p)
    }

    /** Re-adds it over the windows that were just added or raised over it. */
    fun raise() {
        val v = view ?: return
        val p = params ?: return
        wm.removeViewImmediate(v)
        wm.addView(v, p)
    }

    /** Fades it with the other pills when they dim. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** A print went out at [now]: the check, the gold edge and the drain, and a buzz. */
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

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().printBelow(drawnBelow(), (PrintPillView.WINDOW_H_DP * dp).toInt())

    /** True when [p] moved. */
    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val spot = layout().printPill(bubble.x, bubble.y, p.width, p.height, drawnBelow(), screenW, screenH)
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

        /**
         * Whether the Print pill shows: with its setting on and Fridge Labels installed, only
         * while the phone is locked, and only when the cluster is open the way the Hide pill is
         * (not hidden, not tucked away, no popup open over it).
         */
        fun shows(
            enabled: Boolean, installed: Boolean, clusterHidden: Boolean, tucked: Boolean,
            popupsOpen: Boolean, locked: Boolean,
        ): Boolean = enabled && installed && locked && !clusterHidden && !tucked && !popupsOpen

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
