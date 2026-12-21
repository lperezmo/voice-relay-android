package com.lperezmo.voicerelay

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What Snap many sends for an outline: only the photo inside it, black outside, cut to its bounds. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutlineImageTest {

    private fun p(x: Float, y: Float) = CropOutline.Point(x, y)

    @Test fun `the picture is the outline's bounds, the photo inside the line and black outside it`() {
        val photo = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        // A triangle over the photo's left half: its bounds are x 0..100, y 0..100.
        val outline = CropOutline(listOf(p(0f, 0f), p(0.5f, 0f), p(0f, 1f)))
        val out = OutlineImage.cut(photo, outline)
        try {
            assertEquals(100, out.width)
            assertEquals(100, out.height)
            // Near the triangle's corner at the top left: inside.
            assertEquals(Color.RED, out.getPixel(10, 10))
            // The bottom right of the bounds is past the triangle's long side: black.
            assertEquals(Color.BLACK, out.getPixel(90, 90))
            // The photo is left as it was.
            assertEquals(Color.RED, photo.getPixel(150, 50))
        } finally {
            out.recycle()
            photo.recycle()
        }
    }

    @Test fun `a big photo is sized for the model, as the box crop is`() {
        val photo = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val outline = CropOutline(listOf(p(0f, 0f), p(1f, 0f), p(1f, 1f), p(0f, 1f)))
        val out = OutlineImage.cut(photo, outline)
        try {
            assertEquals(ClaudeImage.fit(4000, 3000), out.width to out.height)
            assertEquals(Color.GREEN, out.getPixel(out.width / 2, out.height / 2))
        } finally {
            out.recycle()
            photo.recycle()
        }
    }
}
