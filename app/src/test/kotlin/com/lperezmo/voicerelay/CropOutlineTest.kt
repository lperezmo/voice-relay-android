package com.lperezmo.voicerelay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class CropOutlineTest {

    private fun p(x: Float, y: Float) = CropOutline.Point(x, y)

    /** A circle of [n] points around ([cx], [cy]) with radius [r], in fractions; not closed, like a stroke. */
    private fun circle(cx: Float, cy: Float, r: Float, n: Int = 40, turn: Double = 2 * PI * 0.97) =
        (0 until n).map { i ->
            val a = turn * i / n
            p(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
        }

    @Test fun `a drawn circle is kept, its ends joined by themselves`() {
        val o = CropOutline(circle(0.5f, 0.5f, 0.3f))
        assertTrue(o.contains(0.5f, 0.5f))
        assertTrue(o.contains(0.75f, 0.5f))
        assertFalse(o.contains(0.05f, 0.05f))
        assertFalse(o.contains(0.95f, 0.5f))
        assertEquals(CropOutline.Verdict.OK, CropOutline.verdict(o.points, 1000f, 1000f, 56f, 1600f))
    }

    @Test fun `an outline left open on one side still closes with a straight line`() {
        // Three sides of a square: the fourth is the line back to the start.
        val pts = listOf(p(0.2f, 0.2f), p(0.5f, 0.2f), p(0.8f, 0.2f), p(0.8f, 0.5f), p(0.8f, 0.8f), p(0.5f, 0.8f), p(0.2f, 0.8f), p(0.2f, 0.75f))
        val o = CropOutline(pts)
        assertTrue(o.contains(0.5f, 0.5f))
        assertTrue(o.contains(0.21f, 0.5f))
        assertFalse(o.contains(0.1f, 0.5f))
    }

    @Test fun `either way round counts the same, and a figure eight keeps both lobes`() {
        val cw = CropOutline(circle(0.5f, 0.5f, 0.3f))
        val ccw = CropOutline(cw.points.reversed())
        assertTrue(ccw.contains(0.5f, 0.5f))
        assertEquals(cw.insideShare(), ccw.insideShare(), 1e-6f)
        val eight = CropOutline(listOf(p(0.1f, 0.1f), p(0.5f, 0.5f), p(0.9f, 0.1f), p(0.9f, 0.9f), p(0.5f, 0.5f), p(0.1f, 0.9f)))
        assertTrue(eight.contains(0.2f, 0.5f))
        assertTrue(eight.contains(0.8f, 0.5f))
        assertFalse(eight.contains(0.5f, 0.15f))
    }

    @Test fun `the share inside is close to the shape's area`() {
        val square = CropOutline(listOf(p(0.25f, 0.25f), p(0.75f, 0.25f), p(0.75f, 0.75f), p(0.25f, 0.75f)))
        assertEquals(0.25f, square.insideShare(), 0.01f)
        val round = CropOutline(circle(0.5f, 0.5f, 0.4f, n = 200, turn = 2 * PI))
        assertEquals((PI * 0.16).toFloat(), round.insideShare(), 0.02f)
    }

    @Test fun `a tap, a flick or a short stroke is said nothing about`() {
        assertEquals(CropOutline.Verdict.TOO_SHORT, CropOutline.verdict(listOf(p(0.5f, 0.5f)), 1000f, 1000f, 56f, 1600f))
        val flick = (0 until 10).map { p(0.5f + it * 0.002f, 0.5f) }
        assertEquals(CropOutline.Verdict.TOO_SHORT, CropOutline.verdict(flick, 1000f, 1000f, 56f, 1600f))
        assertEquals(CropOutline.Verdict.TOO_SHORT, CropOutline.verdict(circle(0.5f, 0.5f, 0.3f), 0f, 1000f, 56f, 1600f))
    }

    @Test fun `a line out and back, or a loop too small to hold anything, is too small`() {
        val line = (0..20).map { p(0.1f + it * 0.04f, 0.5f) } + (20 downTo 0).map { p(0.1f + it * 0.04f, 0.502f) }
        assertEquals(CropOutline.Verdict.TOO_SMALL, CropOutline.verdict(line, 1000f, 1000f, 56f, 1600f))
        // A diagonal out and back: its bounds are big, so only the area inside it says it is too small.
        val diagonal = (0..20).map { p(0.1f + it * 0.04f, 0.1f + it * 0.04f) } + (20 downTo 0).map { p(0.102f + it * 0.04f, 0.1f + it * 0.04f) }
        // The minimum is set far above what a 1 px strip could ever sample to, whichever lattice points it grazes.
        assertEquals(CropOutline.Verdict.TOO_SMALL, CropOutline.verdict(diagonal, 1000f, 1000f, 56f, 100_000f))
        // A long thin loop (a row of cups) with plenty inside is kept with a small side minimum.
        val thin = listOf(p(0.1f, 0.45f), p(0.5f, 0.45f), p(0.9f, 0.45f), p(0.9f, 0.5f), p(0.9f, 0.55f), p(0.5f, 0.55f), p(0.1f, 0.55f), p(0.1f, 0.5f))
        assertEquals(CropOutline.Verdict.OK, CropOutline.verdict(thin, 1000f, 1000f, 24f, 1600f))
        // 30 px across on screen: under the 56 px smallest.
        val tiny = circle(0.5f, 0.5f, 0.015f)
        assertEquals(CropOutline.Verdict.TOO_SMALL, CropOutline.verdict(tiny, 1000f, 1000f, 56f, 1600f))
        // The same circle on a bigger screen is big enough.
        assertEquals(CropOutline.Verdict.OK, CropOutline.verdict(tiny, 6000f, 6000f, 56f, 1600f))
    }

    @Test fun `its pixels are its bounds rounded outwards, inside the photo, at least 1 px`() {
        val o = CropOutline(listOf(p(0.101f, 0.2f), p(0.5f, 0.2f), p(0.5f, 0.699f), p(0.101f, 0.699f)))
        assertArrayEquals(intArrayOf(101, 40, 399, 100), o.pixels(1000, 200))
        val edge = CropOutline(listOf(p(0f, 0f), p(1f, 0f), p(1f, 1f), p(0f, 1f)))
        assertArrayEquals(intArrayOf(0, 0, 640, 480), edge.pixels(640, 480))
        val thin = CropOutline(listOf(p(1f, 1f), p(1f, 1f), p(1f, 1f)))
        val px = thin.pixels(640, 480)
        assertTrue(px[0] + px[2] <= 640 && px[1] + px[3] <= 480)
        assertTrue(px[2] >= 1 && px[3] >= 1)
    }

    @Test fun `a stroke keeps points a step apart, inside the photo, and thins itself past the most`() {
        val pts = ArrayList<CropOutline.Point>()
        CropOutline.extend(pts, -0.2f, 1.4f, 0.01f, 0.01f)
        assertEquals(p(0f, 1f), pts.single())
        CropOutline.extend(pts, 0.005f, 0.995f, 0.01f, 0.01f)
        assertEquals(1, pts.size)
        CropOutline.extend(pts, 0.02f, 1f, 0.01f, 0.01f)
        assertEquals(2, pts.size)
        val long = ArrayList<CropOutline.Point>()
        for (i in 0 until 5000) CropOutline.extend(long, (i % 1000) / 1000f, i / 5000f, 0f, 0f)
        assertTrue(long.size <= CropOutline.MAX_POINTS)
        assertEquals(p(999 / 1000f, 4999 / 5000f), long.last())
        assertEquals(p(0f, 0f), long.first())
    }
}
