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
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * The target pill under the button: where dictation is typed. It reads "Phone" with a small
 * phone, or a paired computer's name with a small screen and a violet edge. A tap switches
 * between the phone and the computer used last; holding it goes to the next computer.
 * Drawn like the Settings pill, which it sits under.
 */
class TargetPillView(context: Context) : View(context) {

    var onTap: (() -> Unit)? = null
    var onHold: (() -> Unit)? = null

    /** The word on the pill, and whether it names a computer. */
    fun show(label: String, computer: Boolean) {
        if (label == this.label && computer == this.computer) return
        this.label = label
        this.computer = computer
        contentDescription = if (computer) "Dictation types on $label. Tap for this phone." else "Dictation types on this phone. Tap for the computer."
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
    private var held = false
    private val hold = Runnable {
        held = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onHold?.invoke()
    }

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = "Dictation types on this phone. Tap for the computer."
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
        if (computer) {
            // A screen on a short stand.
            icon.set(start, cy - 4.5f * dp, start + iconW, cy + 2.5f * dp)
            canvas.drawRoundRect(icon, 1.2f * dp, 1.2f * dp, line)
            canvas.drawLine(start + 2.5f * dp, cy + 5f * dp, start + iconW - 2.5f * dp, cy + 5f * dp, line)
        } else {
            // An upright phone.
            icon.set(start + 2f * dp, cy - 5.5f * dp, start + iconW - 2f * dp, cy + 5.5f * dp)
            canvas.drawRoundRect(icon, 1.6f * dp, 1.6f * dp, line)
        }
        canvas.drawText(label, start + iconW + gap, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                held = false
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (abs(event.rawX - downX) + abs(event.rawY - downY) >= Tuck.TAP_SLOP_DP * dp) removeCallbacks(hold)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                val moved = abs(event.rawX - downX) + abs(event.rawY - downY)
                if (!held && moved < Tuck.TAP_SLOP_DP * dp) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
        }
        return true
    }

    /** A tap, or a screen reader's double tap. */
    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }

    companion object {
        /** The window: wide enough for a computer's name, with room around the pill for a finger. */
        const val WINDOW_W_DP = 116
        const val WINDOW_H_DP = 36
    }
}

/**
 * Shows, places and takes down the [TargetPillView] window for the service, the way
 * [SettingsPill] does for its pill. [drawnBelow] is how far what is drawn above it (the Glyph
 * pill, the Settings pill) reaches past the button's window. Everything runs on the main thread.
 */
class TargetPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val drawnBelow: () -> Int,
    private val onTap: () -> Unit,
    private val onHold: () -> Unit,
) {
    private var view: TargetPillView? = null
    private var params: WindowManager.LayoutParams? = null
    private var alpha = 1f
    private var label = "Phone"
    private var computer = false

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
            it.onTap = onTap
            it.onHold = onHold
            it.alpha = alpha
            it.show(label, computer)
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

    fun place(bubble: WindowManager.LayoutParams) {
        val v = view ?: return
        val p = params ?: return
        if (position(p, bubble)) wm.updateViewLayout(v, p)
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

    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val spot = layout().settingsPill(bubble.x, bubble.y, p.width, p.height, drawnBelow(), screenW, screenH)
        if (spot.x == p.x && spot.y == p.y) return false
        p.x = spot.x
        p.y = spot.y
        return true
    }
}
