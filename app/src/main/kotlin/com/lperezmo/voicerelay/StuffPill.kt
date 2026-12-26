package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * The Stuff pill: a small camera and "Stuff". On the lock screen it sits under the Print pill,
 * as narrow as it; unlocked it is the link pill under Print ([linked]), drawn like the Settings
 * and Screenshot pills. A tap opens Where Is My Stuff's camera ([Stuff]).
 */
class StuffPillView(context: Context, private val linked: Boolean = false) : View(context) {

    var onTap: (() -> Unit)? = null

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
        /** The window: the drawn pill with room around it for a finger, the Print pill's sizes. */
        const val WINDOW_W_DP = PrintPillView.WINDOW_W_DP
        const val WINDOW_H_DP = PrintPillView.WINDOW_H_DP
        const val LINKED_WINDOW_W_DP = PrintPillView.LINKED_WINDOW_W_DP
    }
}

/**
 * Shows, places and takes down the [StuffPillView] window for the service, the way [PrintPill]
 * does for its pill. On the lock screen it goes under the Print pill, or in its place when that
 * is not there ([printShown]); [drawnBelow] is how far what is drawn under the button (the
 * Glyph pill) reaches past the bottom of its window. Unlocked it goes among the link pills, its
 * drawn top [linkTop] past the bottom of the button's window ([PillLayout.linkTop]).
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
    private val onTap: () -> Unit,
) {
    private var view: StuffPillView? = null
    private var params: WindowManager.LayoutParams? = null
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
        // The two differ in width and place: the other one goes first.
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

    /** Keeps it in its place as the button moves, or as a pill above it comes or goes. */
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

        /** The app itself, for a Where Is My Stuff without the camera screen; null when it cannot be opened. */
        fun appIntent(context: Context): Intent? =
            context.packageManager.getLaunchIntentForPackage(Stuff.PKG)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
