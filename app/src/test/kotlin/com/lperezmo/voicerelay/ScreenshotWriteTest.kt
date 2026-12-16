package com.lperezmo.voicerelay

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScreenshotWriteTest {

    /** An album that notes each step asked of it, with the answers the test gives. */
    private class FakeAlbum(
        private val place: String? = "picture",
        private val filled: Boolean = true,
        private val published: Int = 1,
        private val createFails: Throwable? = null,
        private val fillFails: Throwable? = null,
        private val publishFails: Throwable? = null,
        private val removeFails: Throwable? = null,
    ) : ScreenshotWrite.Album<String> {
        val steps = mutableListOf<String>()

        override fun create(): String? {
            steps += "create"
            createFails?.let { throw it }
            return place
        }

        override fun fill(place: String): Boolean {
            steps += "fill $place"
            fillFails?.let { throw it }
            return filled
        }

        override fun publish(place: String): Int {
            steps += "publish $place"
            publishFails?.let { throw it }
            return published
        }

        override fun remove(place: String) {
            steps += "remove $place"
            removeFails?.let { throw it }
        }
    }

    @Test fun `a written and published picture is saved`() {
        val album = FakeAlbum()
        assertEquals("picture", ScreenshotWrite.save(album))
        assertEquals(listOf("create", "fill picture", "publish picture"), album.steps)
    }

    @Test fun `a picture that was not published is not saved and is removed`() {
        val album = FakeAlbum(published = 0)
        assertThrows(IOException::class.java) { ScreenshotWrite.save(album) }
        assertEquals(listOf("create", "fill picture", "publish picture", "remove picture"), album.steps)
    }

    @Test fun `a publish that did not reach the album is not saved`() {
        val album = FakeAlbum(published = -1)
        assertThrows(IOException::class.java) { ScreenshotWrite.save(album) }
        assertEquals("remove picture", album.steps.last())
    }

    @Test fun `a publish that fails is not saved and the picture is removed`() {
        val failure = IllegalStateException("no")
        val album = FakeAlbum(publishFails = failure)
        assertEquals(failure, assertThrows(IllegalStateException::class.java) { ScreenshotWrite.save(album) })
        assertEquals("remove picture", album.steps.last())
    }

    @Test fun `a picture that could not all be written is not published and is removed`() {
        val album = FakeAlbum(filled = false)
        assertThrows(IOException::class.java) { ScreenshotWrite.save(album) }
        assertEquals(listOf("create", "fill picture", "remove picture"), album.steps)
    }

    @Test fun `a write that fails is not published and the picture is removed`() {
        val failure = IOException("no")
        val album = FakeAlbum(fillFails = failure)
        assertEquals(failure, assertThrows(IOException::class.java) { ScreenshotWrite.save(album) })
        assertEquals(listOf("create", "fill picture", "remove picture"), album.steps)
    }

    @Test fun `a write that runs out of memory is not published and the picture is removed`() {
        val failure = OutOfMemoryError("no")
        val album = FakeAlbum(fillFails = failure)
        assertEquals(failure, assertThrows(OutOfMemoryError::class.java) { ScreenshotWrite.save(album) })
        assertEquals(listOf("create", "fill picture", "remove picture"), album.steps)
    }

    @Test fun `with no place for the picture nothing is written or removed`() {
        val album = FakeAlbum(place = null)
        assertThrows(IOException::class.java) { ScreenshotWrite.save(album) }
        assertEquals(listOf("create"), album.steps)
    }

    @Test fun `when asking for a place fails nothing is written or removed`() {
        val failure = IllegalStateException("no")
        val album = FakeAlbum(createFails = failure)
        assertEquals(failure, assertThrows(IllegalStateException::class.java) { ScreenshotWrite.save(album) })
        assertEquals(listOf("create"), album.steps)
    }

    @Test fun `a picture that cannot be removed still is not saved`() {
        val album = FakeAlbum(published = 0, removeFails = IllegalStateException("no"))
        assertThrows(IOException::class.java) { ScreenshotWrite.save(album) }
        assertEquals("remove picture", album.steps.last())
    }
}
