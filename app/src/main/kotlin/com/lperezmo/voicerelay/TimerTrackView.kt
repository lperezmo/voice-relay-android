package com.lperezmo.voicerelay

import android.content.Context
import android.graphics.Canvas
import androidx.core.content.ContextCompat

/**
 * The timer track at the bottom of the timer panel ([TimerPanel]): stops for 5, 10, 15
 * and 30 minutes and "Own", and with [say] a sixth, "Say". Like the volume track, taps do
 * nothing: a timer starts only with a V drawn on it (the gesture and the drawing are
 * [VTrackView]'s). Picking "Own" calls [onOwn], "Say" calls [onSay]; any other stop calls
 * [onStart] with its minutes.
 */
class TimerTrackView(context: Context, say: Boolean = false) :
    VTrackView(context, if (say) TrackStops.TIMER_SAY else TrackStops.TIMER) {

    var onStart: ((minutes: Int) -> Unit)? = null
    var onOwn: (() -> Unit)? = null
    var onSay: (() -> Unit)? = null

    private val stops = TimerText.trackStops(say)
    private val mic = ContextCompat.getDrawable(context, R.drawable.ic_timer_mic)?.mutate()?.apply {
        setTint(ButtonRing.BLUE)
    }

    init {
        contentDescription = if (say) "Timer presets. Hold, dip down, slide to a time or to Say, then rise to start."
        else "Timer presets. Hold, dip down, slide to a time, then rise to start."
    }

    override fun label(i: Int) = TimerText.trackLabel(stops[i])
    override fun color(i: Int) = if (stops[i] == TimerText.SAY_STOP) ButtonRing.BLUE else PillSkin.COLOR_TIMER
    override fun picked(i: Int) {
        when (val minutes = stops[i]) {
            0 -> onOwn?.invoke()
            TimerText.SAY_STOP -> onSay?.invoke()
            else -> onStart?.invoke(minutes)
        }
    }

    /** The Say stop carries a small microphone. */
    override fun drawInStop(canvas: Canvas, i: Int, cx: Float, cy: Float) {
        if (stops[i] != TimerText.SAY_STOP) return
        val half = (MIC_DP * dp / 2f).toInt()
        mic?.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        mic?.draw(canvas)
    }

    private companion object {
        const val MIC_DP = 14f
    }
}
