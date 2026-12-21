package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Snap many's photo with a freehand outline over it, the Draw choice beside the box
 * ([CropView]): one finger draws around what to label, and on lifting it the outline closes by
 * itself and the rest of the photo dims, as Ask the Page's lit loops do. Drawing again replaces
 * it; a tap, a flick or an outline too small or too flat to hold anything keeps the one there
 * ([onTooSmall] is told about the last two). [onChange] null shows it without taking touches.
 * The math is [CropOutline]'s.
 */
@SuppressLint("ViewConstructor")
class OutlineView(
    context: Context,
    private val bitmap: Bitmap,
    start: CropOutline?,
    private val onChange: ((CropOutline) -> Unit)?,
    private val onTooSmall: (() -> Unit)? = null,
) : View(context) {
    private val dp = context.resources.displayMetrics.density
    private var outline = start
    /** The stroke under the finger, in fractions of the photo; null between strokes. */
    private var drawing: MutableList<CropOutline.Point>? = null
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * dp
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = PillSkin.COLOR_GOLD
    }
    /** A dark line under the gold one, so the outline shows on a pale photo too. */
    private val under = Paint(edge).apply {
        strokeWidth = 5f * dp
        color = 0x80000000.toInt()
    }
    private val image = RectF()
    private val path = Path()

    init {
        contentDescription = if (onChange == null) "The photo, with the outline drawn" else "The photo: draw around what to label"
    }

    private fun frame() = FitFrame.of(bitmap.width, bitmap.height, width.toFloat(), height.toFloat())

    /**
     * Keeps Android's back swipe off the middle of each side, as the Glyph canvas does: a stroke
     * that starts at the photo's edge (to go round something at its side) would otherwise close
     * Snap many and lose the photo. Android honors at most 200 dp of each side.
     */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (onChange == null) return
        val w = right - left
        val mid = (bottom - top) / 2
        val band = (EXCLUDE_HALF_DP * dp).toInt()
        val edge = (EXCLUDE_EDGE_DP * dp).toInt()
        systemGestureExclusionRects = listOf(Rect(0, mid - band, edge, mid + band), Rect(w - edge, mid - band, w, mid + band))
    }

    /** [points] as a path in view pixels, through [f]; closed when [close]. */
    private fun pathOf(points: List<CropOutline.Point>, f: FitFrame, close: Boolean): Path {
        path.rewind()
        points.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(f.toViewX(p.x), f.toViewY(p.y)) else path.lineTo(f.toViewX(p.x), f.toViewY(p.y))
        }
        if (close) path.close()
        return path
    }

    override fun onDraw(canvas: Canvas) {
        if (bitmap.isRecycled) return
        val f = frame()
        image.set(f.left, f.top, f.left + f.width, f.top + f.height)
        canvas.drawBitmap(bitmap, null, image, null)
        val live = drawing
        // A tap leaves the old outline showing: it goes once a new line is under way.
        if (live != null && live.size > 1) {
            // While drawing, only the new line: the old outline goes once this one is kept.
            val p = pathOf(live, f, close = false)
            canvas.drawPath(p, under)
            canvas.drawPath(p, edge)
            return
        }
        val shape = outline ?: return
        val p = pathOf(shape.points, f, close = true)
        // Dim what is left out: the same winding rule as the picture that is sent.
        p.fillType = Path.FillType.INVERSE_WINDING
        canvas.save()
        canvas.clipRect(image)
        canvas.drawPath(p, shade)
        canvas.restore()
        p.fillType = Path.FillType.WINDING
        canvas.drawPath(p, under)
        canvas.drawPath(p, edge)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onChange == null) return false
        val f = frame()
        if (f.width <= 0f || f.height <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointer = event.getPointerId(0)
                drawing = ArrayList<CropOutline.Point>().also { add(it, f, event.x, event.y) }
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val live = drawing ?: return true
                val i = event.findPointerIndex(pointer)
                if (i < 0) return true
                for (h in 0 until event.historySize) add(live, f, event.getHistoricalX(i, h), event.getHistoricalY(i, h))
                add(live, f, event.getX(i), event.getY(i))
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // The drawing finger lifted while another stays down: the stroke ends there.
                val i = event.actionIndex
                if (event.getPointerId(i) == pointer) {
                    drawing?.let { add(it, f, event.getX(i), event.getY(i)) }
                    finish(f)
                }
            }
            MotionEvent.ACTION_UP -> {
                val i = event.findPointerIndex(pointer)
                if (i >= 0) drawing?.let { add(it, f, event.getX(i), event.getY(i)) }
                finish(f)
            }
            MotionEvent.ACTION_CANCEL -> {
                drawing = null
                pointer = MotionEvent.INVALID_POINTER_ID
                invalidate()
            }
        }
        return true
    }

    private fun add(points: MutableList<CropOutline.Point>, f: FitFrame, x: Float, y: Float) =
        CropOutline.extend(points, f.toImageX(x), f.toImageY(y), STEP_DP * dp / f.width, STEP_DP * dp / f.height)

    /** The stroke ended: kept as the outline when it holds something, else the old one stays. */
    private fun finish(f: FitFrame) {
        val live = drawing ?: return
        drawing = null
        pointer = MotionEvent.INVALID_POINTER_ID
        when (CropOutline.verdict(live, f.width, f.height, MIN_SIDE_DP * dp, MIN_AREA_DP * MIN_AREA_DP * dp * dp)) {
            CropOutline.Verdict.OK -> {
                val kept = CropOutline(live.toList())
                outline = kept
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                onChange?.invoke(kept)
            }
            CropOutline.Verdict.TOO_SMALL -> onTooSmall?.invoke()
            CropOutline.Verdict.TOO_SHORT -> Unit
        }
        invalidate()
    }

    private companion object {
        /** A point is kept once the finger has moved this far from the last one. */
        const val STEP_DP = 2f
        /**
         * The outline's bounds are at least this big either way, on screen; [MIN_AREA_DP] does the
         * rest, so a long thin loop (a row of cups, a baguette) is still kept.
         */
        const val MIN_SIDE_DP = 24f
        /** At least this square, on screen, is inside the outline. */
        const val MIN_AREA_DP = 40f
        /** The back-swipe guard: this wide on each side, this far above and below the middle. */
        const val EXCLUDE_EDGE_DP = 28f
        const val EXCLUDE_HALF_DP = 100f
    }
}

/** The part of a photo inside an outline, as Snap many sends it. */
object OutlineImage {
    /**
     * The part of [photo] inside [outline], black everywhere outside it, cut to the outline's
     * bounds and sized for the model ([ClaudeImage.fit]). A new bitmap; [photo] is left as it is.
     */
    fun cut(photo: Bitmap, outline: CropOutline): Bitmap {
        val px = outline.pixels(photo.width, photo.height)
        val (w, h) = ClaudeImage.fit(px[2], px[3])
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        canvas.scale(w.toFloat() / px[2], h.toFloat() / px[3])
        canvas.translate(-px[0].toFloat(), -px[1].toFloat())
        val path = Path()
        outline.points.forEachIndexed { i, p ->
            val x = p.x * photo.width
            val y = p.y * photo.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.clipPath(path)
        canvas.drawBitmap(photo, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
