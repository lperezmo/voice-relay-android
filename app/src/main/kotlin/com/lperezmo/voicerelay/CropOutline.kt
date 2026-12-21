package com.lperezmo.voicerelay

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * A freehand outline on Snap many's photo, the other way to pick what goes to Claude besides
 * the [CropRect] box: the points of one finger stroke, as fractions 0..1 of the photo's width
 * and height (origin top-left), always closed from the last point back to the first. Inside is
 * the nonzero winding rule, the same rule Android's Path uses, so what the screen leaves bright
 * is what is sent. Like Ask the Page's lenses ([com.lperezmo.voicerelay.glyph.PageImages.lens]),
 * only what is inside goes: the rest is black and the picture is cut to the outline's bounds.
 * No Android in here.
 */
data class CropOutline(val points: List<Point>) {

    data class Point(val x: Float, val y: Float)

    /** Is the stroke an outline worth keeping? [TOO_SHORT] is a tap or a flick, said nothing about. */
    enum class Verdict { OK, TOO_SHORT, TOO_SMALL }

    val left: Float get() = points.minOf { it.x }
    val top: Float get() = points.minOf { it.y }
    val right: Float get() = points.maxOf { it.x }
    val bottom: Float get() = points.maxOf { it.y }

    /** Whether ([x], [y]) (fractions) is inside, by the nonzero winding rule over the closed polygon. */
    fun contains(x: Float, y: Float): Boolean = winding(x, y) != 0

    private fun winding(x: Float, y: Float): Int {
        if (points.size < 3) return 0
        var wn = 0
        var j = points.size - 1
        for (i in points.indices) {
            val a = points[j]
            val b = points[i]
            if (a.y <= y) {
                if (b.y > y && cross(a, b, x, y) > 0f) wn++
            } else if (b.y <= y && cross(a, b, x, y) < 0f) {
                wn--
            }
            j = i
        }
        return wn
    }

    /** Which side of the line a to b the point is on: positive when left of it. */
    private fun cross(a: Point, b: Point, x: Float, y: Float): Float = (b.x - a.x) * (y - a.y) - (x - a.x) * (b.y - a.y)

    /**
     * How much of the photo, as a share of its whole area, is inside: sampled on a [grid] x
     * [grid] lattice over the outline's bounds, so a figure eight counts both lobes and a line
     * drawn out and straight back counts almost nothing.
     */
    fun insideShare(grid: Int = GRID): Float {
        if (points.size < 3) return 0f
        val l = left
        val t = top
        val w = right - l
        val h = bottom - t
        if (w <= 0f || h <= 0f) return 0f
        var inside = 0
        for (row in 0 until grid) {
            val y = t + (row + 0.5f) * h / grid
            for (col in 0 until grid) {
                if (contains(l + (col + 0.5f) * w / grid, y)) inside++
            }
        }
        return inside.toFloat() / (grid * grid) * w * h
    }

    /**
     * This outline's bounds in a [w] x [h] px photo, as (x, y, width, height): rounded outwards,
     * inside the photo, at least 1 px each way.
     */
    fun pixels(w: Int, h: Int): IntArray {
        val x = floor(left * w).toInt().coerceIn(0, maxOf(0, w - 1))
        val y = floor(top * h).toInt().coerceIn(0, maxOf(0, h - 1))
        val r = ceil(right * w).toInt().coerceIn(x + 1, maxOf(x + 1, w))
        val b = ceil(bottom * h).toInt().coerceIn(y + 1, maxOf(y + 1, h))
        return intArrayOf(x, y, r - x, b - y)
    }

    companion object {
        /** Fewer points than this is a tap or a short flick, never an outline. */
        const val MIN_POINTS = 8
        /** The lattice [insideShare] samples on. */
        const val GRID = 32
        /** The most points kept; a longer stroke keeps every other one, and so on. */
        const val MAX_POINTS = 1200

        /**
         * What to make of a finished stroke [points] (fractions of the photo) shown at [viewW] x
         * [viewH] px on screen: [Verdict.TOO_SHORT] for a tap, a flick or a stroke shorter than
         * [minSide]; [Verdict.TOO_SMALL] when its bounds are under [minSide] px either way or less
         * than [minArea] square px of the photo is inside it (a line, a scribble); else [Verdict.OK].
         */
        fun verdict(points: List<Point>, viewW: Float, viewH: Float, minSide: Float, minArea: Float): Verdict {
            if (points.size < MIN_POINTS || viewW <= 0f || viewH <= 0f) return Verdict.TOO_SHORT
            var length = 0f
            for (i in 1 until points.size) {
                length += hypot((points[i].x - points[i - 1].x) * viewW, (points[i].y - points[i - 1].y) * viewH)
            }
            if (length < minSide) return Verdict.TOO_SHORT
            val o = CropOutline(points)
            if ((o.right - o.left) * viewW < minSide || (o.bottom - o.top) * viewH < minSide) return Verdict.TOO_SMALL
            if (o.insideShare() * viewW * viewH < minArea) return Verdict.TOO_SMALL
            return Verdict.OK
        }

        /**
         * [points] with ([x], [y]) added, clamped into the photo, when it is at least [stepX],
         * [stepY] (fractions) away from the last one either way; past [MAX_POINTS], every other
         * point is dropped first, so a long, slow stroke keeps its whole shape. Each thinning
         * thins the older points again, so the start ends up coarser than the end; that takes
         * thousands of dp of drawing, and even then the start keeps its shape.
         */
        fun extend(points: MutableList<Point>, x: Float, y: Float, stepX: Float, stepY: Float) {
            val p = Point(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            val last = points.lastOrNull()
            if (last != null && kotlin.math.abs(p.x - last.x) < stepX && kotlin.math.abs(p.y - last.y) < stepY) return
            if (points.size >= MAX_POINTS) {
                val kept = points.filterIndexed { i, _ -> i % 2 == 0 || i == points.size - 1 }
                points.clear()
                points.addAll(kept)
            }
            points.add(p)
        }
    }
}
