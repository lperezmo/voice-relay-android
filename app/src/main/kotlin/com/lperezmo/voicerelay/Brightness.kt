package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.util.Log
import android.view.View
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The five stops on the brightness track. [slider] is how far along Android's own brightness
 * slider the stop sits (0 to 1), null for [AUTO], which turns adaptive brightness on and leaves
 * the level to Android. Every other stop turns adaptive brightness off.
 */
enum class BrightnessStop(val short: String, val label: String, val color: Int, val slider: Float?) {
    MIN("Min", "Lowest", 0xFF7A8499.toInt(), 0f),
    LOW("Low", "Low", 0xFF9DB4CF.toInt(), 0.25f),
    MED("Med", "Medium", 0xFFC4D6EA.toInt(), 0.5f),
    FULL("Full", "Full", 0xFFFFFFFF.toInt(), 1f),
    AUTO("Auto", "Adaptive", 0xFF8FE3D6.toInt(), null),
}

/**
 * What the brightness pill shows: the stop the screen is on, or null with the level as a
 * percentage of Android's slider when it was set by hand and matches no stop. [dnd] is set
 * when the screen is at its lowest while the volume is on Silent + DND, which set it there.
 */
data class BrightnessLevel(val stop: BrightnessStop?, val percent: Int, val dnd: Boolean = false) {
    val short: String get() = stop?.short ?: "$percent%"
    val label: String get() = stop?.label ?: "$percent%"
    val color: Int get() = when {
        dnd -> VolumePreset.DND.color
        stop != null -> stop.color
        else -> COLOR_BY_HAND
    }

    companion object {
        /** A level set by hand that matches no stop. */
        const val COLOR_BY_HAND = 0xFF6B6E75.toInt()
    }
}

/**
 * Brightness arithmetic, kept free of Android so it can be unit tested. Android keeps the level
 * as a whole number from [RAW_MIN] to [RAW_MAX], and its slider moves along a gamma curve over
 * it (the HLG curve in AOSP's BrightnessUtils), so the middle of the slider is far below the
 * middle of the numbers. The stops are places on the slider, like the user's own thumb.
 */
object BrightnessMath {
    const val RAW_MIN = 1
    const val RAW_MAX = 255
    private const val R = 0.5f
    private const val A = 0.17883277f
    private const val B = 0.28466892f
    private const val C = 0.55991073f
    /** The curve's linear range runs from 0 to this. */
    private const val SPAN = 12f

    /** The raw level for slider position [slider] (0 to 1). */
    fun rawFor(slider: Float): Int {
        val v = slider.coerceIn(0f, 1f)
        val linear = if (v <= R) (v / R) * (v / R) else exp((v - C) / A) + B
        return (RAW_MIN + (RAW_MAX - RAW_MIN) * (linear / SPAN)).roundToInt().coerceIn(RAW_MIN, RAW_MAX)
    }

    /** Where [raw] sits on the slider, 0 to 1. */
    fun sliderFor(raw: Int): Float {
        val norm = (raw - RAW_MIN).toFloat() / (RAW_MAX - RAW_MIN) * SPAN
        if (norm <= 0f) return 0f
        val v = if (norm <= 1f) sqrt(norm) * R else A * ln(norm - B) + C
        return v.coerceIn(0f, 1f)
    }

    /** The raw level a stop sets; [BrightnessStop.AUTO] sets none. */
    fun rawFor(stop: BrightnessStop): Int? = stop.slider?.let { rawFor(it) }

    /**
     * Reads the phone's level back as a [BrightnessLevel]. Adaptive on is [BrightnessStop.AUTO]
     * whatever the level. Otherwise a level within one step of a stop's is that stop; the lowest
     * stop also takes anything under the halfway point to the next, since a phone may hold its
     * floor a step or two above [RAW_MIN]. [dndOn] marks a lowest screen under Silent + DND.
     */
    fun classify(raw: Int, adaptive: Boolean, dndOn: Boolean = false): BrightnessLevel {
        val percent = (sliderFor(raw) * 100).roundToInt()
        if (adaptive) return BrightnessLevel(BrightnessStop.AUTO, percent)
        val min = rawFor(BrightnessStop.MIN)!!
        val low = rawFor(BrightnessStop.LOW)!!
        if (raw * 2 < min + low) return BrightnessLevel(BrightnessStop.MIN, percent, dnd = dndOn)
        val stop = listOf(BrightnessStop.LOW, BrightnessStop.MED, BrightnessStop.FULL)
            .firstOrNull { kotlin.math.abs(raw - rawFor(it)!!) <= 1 }
        return BrightnessLevel(stop, percent)
    }
}

/**
 * Sets the screen's brightness through Android's system settings, which needs the "Modify
 * system settings" permission ([canWrite]). Nothing here puts an old level back: the level
 * stays where a stop or DND put it until it is changed again.
 */
class BrightnessController(private val context: Context) {

    private val resolver get() = context.contentResolver

    val canWrite: Boolean get() = Settings.System.canWrite(context)

    fun raw(): Int = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, BrightnessMath.RAW_MAX / 2)

    fun adaptive(): Boolean = Settings.System.getInt(
        resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
    ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    fun current(dndOn: Boolean = false): BrightnessLevel = BrightnessMath.classify(raw(), adaptive(), dndOn)

    /** Returns null on success, or a message saying what stopped it. */
    fun apply(stop: BrightnessStop): String? {
        val raw = BrightnessMath.rawFor(stop)
        val error = write(canWrite, raw) { name, value -> Settings.System.putInt(resolver, name, value) }
        if (error == null) Log.i(TAG, "Brightness ${stop.label}: ${raw ?: "adaptive"}")
        else Log.w(TAG, "Brightness ${stop.label}: $error")
        return error
    }

    companion object {
        private const val TAG = "VoiceRelay"
        const val GRANT = "Grant Modify system settings in Voice Relay to set brightness"
        private const val REFUSED = "Android refused the brightness change."

        /** A null level means Auto. A settings write can fail without throwing. */
        internal fun write(allowed: Boolean, raw: Int?, putInt: (String, Int) -> Boolean): String? {
            if (!allowed) return GRANT
            return try {
                val mode = if (raw == null) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                // Manual first, or adaptive brightness moves the level straight back.
                if (!putInt(Settings.System.SCREEN_BRIGHTNESS_MODE, mode)) return REFUSED
                if (raw != null && !putInt(Settings.System.SCREEN_BRIGHTNESS, raw)) return REFUSED
                null
            } catch (_: RuntimeException) {
                // Permission can be revoked between the check and either write.
                REFUSED
            }
        }

        /** DND itself succeeded; only report dimming if both brightness writes succeeded. */
        internal fun dimNote(error: String?): String = when (error) {
            null -> ", screen at lowest"
            GRANT -> ", screen not dimmed: allow Modify system settings"
            else -> ", couldn't set screen to lowest"
        }
    }
}

/**
 * The small oval above the volume pill (or in its place when the volume pill is off) that shows
 * the screen's brightness: a sun in the level's colour, then the stop's short name, or a
 * percentage for a level set by hand. Tapping it opens [BrightnessTrackView]. Without the
 * permission it is dimmed with a gold dot. Drawn like [VolumePillView]; the view is [H_DP] tall
 * and grows upward from the drawn pill.
 */
class BrightnessPillView(context: Context) : View(context) {

    private val dp = context.resources.displayMetrics.density
    private var level = BrightnessLevel(BrightnessStop.MED, 50)
    private var allowed = true

    private val skin = PillSkin(dp)
    private val text = skin.text
    private val sun = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = SUN_LINE_DP * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PillSkin.COLOR_GOLD }
    private val rect = RectF()

    init {
        isHapticFeedbackEnabled = true
    }

    fun update(new: BrightnessLevel, canWrite: Boolean) {
        level = new
        allowed = canWrite
        contentDescription = if (canWrite) "Brightness: ${new.label}. Tap to change."
        else "Brightness: ${new.label}. Modify system settings is not granted."
        invalidate()
    }

    /** The track is open: the edge takes the level's colour. */
    var open = false
        set(v) { field = v; invalidate() }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension((W_DP * dp).toInt(), (H_DP * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val w = VolumePillView.PILL_W_DP * dp
        val h = VolumePillView.PILL_H_DP * dp
        val left = (width - w) / 2f
        val top = height - VolumePillView.BOTTOM_PAD_DP * dp - h
        rect.set(left, top, left + w, top + h)
        skin.drawFill(canvas, rect)
        skin.drawEdge(canvas, rect, if (open) level.color else PillSkin.COLOR_EDGE)

        // Without the permission the sun and the name are dimmed; the gold dot says why.
        val alpha = if (allowed) 255 else DIM_ALPHA
        val box = ICON_DP * dp
        val gap = PillSkin.ICON_GAP_DP * dp
        val labelW = text.measureText(level.short)
        val x = left + (w - (box + gap + labelW)) / 2f
        val cy = top + h / 2f
        drawSun(canvas, x + box / 2f, cy, alpha)
        text.alpha = alpha
        canvas.drawText(level.short, x + box + gap, skin.baseline(cy), text)
        text.alpha = 255
        if (!allowed) {
            val r = DOT_R_DP * dp
            canvas.drawCircle(rect.right - r - 3f * dp, rect.top + r + 2f * dp, r, dot)
        }
    }

    /** A sun in a [ICON_DP] box: a small ring and eight short rays. */
    private fun drawSun(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        sun.color = level.color
        sun.alpha = alpha
        canvas.drawCircle(cx, cy, SUN_R_DP * dp, sun)
        for (i in 0 until 8) {
            val a = Math.PI / 4 * i
            val c = kotlin.math.cos(a).toFloat()
            val s = kotlin.math.sin(a).toFloat()
            val r0 = RAY_FROM_DP * dp
            val r1 = RAY_TO_DP * dp
            canvas.drawLine(cx + c * r0, cy + s * r0, cx + c * r1, cy + s * r1, sun)
        }
    }

    companion object {
        const val W_DP = VolumePillView.W_DP
        const val H_DP = VolumePillView.H_DP
        private const val ICON_DP = 12f
        private const val SUN_LINE_DP = 1.3f
        private const val SUN_R_DP = 2.4f
        private const val RAY_FROM_DP = 4f
        private const val RAY_TO_DP = 5.6f
        private const val DOT_R_DP = 2.5f
        /** Sun and name without the permission: about 45%. */
        private const val DIM_ALPHA = 115
    }
}

/**
 * The five-stop brightness track, opened from [BrightnessPillView]: Min, Low, Med, Full, Auto,
 * spaced like the timer track. Taps do nothing: a level is picked with a V drawn on the track;
 * the gesture and the drawing are [VTrackView]'s.
 */
@SuppressLint("ViewConstructor")
class BrightnessTrackView(context: Context) : VTrackView(context, TrackStops.TIMER) {

    var onCommit: ((BrightnessStop) -> Unit)? = null

    private val stops = BrightnessStop.entries

    init {
        contentDescription = "Brightness levels. Hold, dip down, slide to a level, then rise to apply."
    }

    override fun label(i: Int) = stops[i].short
    override fun color(i: Int) = stops[i].color
    override fun picked(i: Int) { onCommit?.invoke(stops[i]) }
}
