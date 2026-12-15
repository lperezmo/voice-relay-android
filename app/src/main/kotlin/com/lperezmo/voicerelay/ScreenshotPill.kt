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
import android.view.WindowManager
import kotlin.math.abs

/**
 * The small Screenshot pill under the Settings pill: a camera and "Screenshot", drawn like the
 * Settings pill. A tap saves a picture of the screen, with no sound and without the side buttons.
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
        contentDescription = "Take a screenshot"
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
 * Shows, places and takes down the [ScreenshotPillView] window for the service. [bubble] reads
 * the button's window as it is now, [drawnBelow] how far what is drawn above this pill (the
 * Glyph pill, the Settings pill) reaches past the button's window. Not shown while the phone is
 * locked. Everything runs on the main thread.
 */
class ScreenshotPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val drawnBelow: () -> Int,
    private val onTap: () -> Unit,
) {
    private var view: ScreenshotPillView? = null
    private var params: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f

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
            it.onTap = onTap
            it.alpha = alpha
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

    /** Keeps it under the button as the button moves, or as a pill above it comes or goes. */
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

    /** Fades it with the other pills when they dim, and out of a screenshot. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().settingsBelow(drawnBelow(), (ScreenshotPillView.WINDOW_H_DP * dp).toInt())

    /** True when [p] moved. */
    private fun position(p: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams): Boolean {
        val spot = layout().settingsPill(bubble.x, bubble.y, p.width, p.height, drawnBelow(), screenW, screenH)
        if (spot.x == p.x && spot.y == p.y) return false
        p.x = spot.x
        p.y = spot.y
        return true
    }

    companion object {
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
