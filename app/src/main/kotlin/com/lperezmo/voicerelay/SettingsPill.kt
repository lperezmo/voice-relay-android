package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The small Settings pill under the button and its pills: a gear and "Settings", the first of
 * the link pills ([PillSkin.drawLinkPill]). A tap opens Voice Relay.
 */
class SettingsPillView(context: Context) : View(context) {

    var onTap: (() -> Unit)? = null

    private val dp = context.resources.displayMetrics.density
    private val skin = PillSkin(dp)
    private var downX = 0f
    private var downY = 0f

    init {
        isHapticFeedbackEnabled = true
        isClickable = true
        contentDescription = "Settings"
    }

    override fun onDraw(canvas: Canvas) =
        skin.drawLinkPill(canvas, width, height, "Settings") { cx, cy -> drawGear(canvas, cx, cy) }

    /** A small gear: a ring with eight short teeth around it, in the 12 dp icon box. */
    private fun drawGear(canvas: Canvas, cx: Float, cy: Float) {
        val line = skin.icon
        canvas.drawCircle(cx, cy, 2.6f * dp, line)
        val inner = 3.6f * dp
        val outer = 5f * dp
        for (i in 0 until 8) {
            val a = i * Math.PI / 4
            val dx = cos(a).toFloat()
            val dy = sin(a).toFloat()
            canvas.drawLine(cx + dx * inner, cy + dy * inner, cx + dx * outer, cy + dy * outer, line)
        }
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
 * Shows, places and takes down the [SettingsPillView] window for the service. [bubble] reads
 * the button's window as it is now, [linkTop] where the pill's drawn top goes, past the bottom
 * of the button's window ([PillLayout.linkTop]). [onLockChanged] fires when the phone locks or
 * unlocks, since the pill is not shown while it is locked. Everything runs on the main thread.
 */
class SettingsPill(
    private val service: AccessibilityService,
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    /** How far the open rail is slid sideways now, in px: the pill goes with it. */
    private val slide: () -> Int = { 0 },
    private val linkTop: () -> Int,
    private val onTap: () -> Unit,
    private val onLockChanged: () -> Unit,
) {
    private var view: SettingsPillView? = null
    private var params: WindowManager.LayoutParams? = null
    /** What [fade] last asked for, so a pill shown while the others are dimmed starts dimmed. */
    private var alpha = 1f

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLockChanged()
    }
    private var watching = false

    /** Starts watching for the phone locking and unlocking. Call once, when the service connects. */
    fun start() {
        if (watching) return
        watching = true
        ContextCompat.registerReceiver(
            service, lockReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** The service is going away. */
    fun stop() {
        if (!watching) return
        watching = false
        try { service.unregisterReceiver(lockReceiver) } catch (_: IllegalArgumentException) {}
        hide()
    }

    /** Shows it under the button, adding the window if it is not up, or moves it there. */
    fun show() {
        val bubble = bubble() ?: return
        if (view != null) return place(bubble)
        val p = WindowManager.LayoutParams(
            (SettingsPillView.WINDOW_W_DP * dp).toInt(), (SettingsPillView.WINDOW_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position(p, bubble)
        val v = SettingsPillView(service).also {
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

    /** Fades it with the other pills when they dim. */
    fun fade(alpha: Float, durationMs: Long) {
        this.alpha = alpha
        view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
    }

    /** How far its window reaches past the bottom of the button's window, for the button's bounds. */
    fun below(): Int = layout().linkBelow(linkTop(), (SettingsPillView.WINDOW_H_DP * dp).toInt())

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
        /**
         * Whether the Settings pill shows: with its setting on, whenever the button's cluster is
         * open the way the Hide pill is (not hidden, not tucked away, no popup open over it),
         * and never while the phone is locked, where opening the app would only wait behind
         * the lock screen.
         */
        fun shows(enabled: Boolean, clusterHidden: Boolean, tucked: Boolean, popupsOpen: Boolean, locked: Boolean): Boolean =
            enabled && !clusterHidden && !tucked && !popupsOpen && !locked

        /**
         * Opens Voice Relay's settings screen: brings the one already open forward (MainActivity
         * is singleTop, and anything opened over it is cleared) rather than stacking another.
         */
        fun openAppIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
