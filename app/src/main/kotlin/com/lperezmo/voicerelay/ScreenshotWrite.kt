package com.lperezmo.voicerelay

import java.io.IOException

/**
 * The steps that save one new picture to an album of the phone's shared pictures, and what
 * counts as saved: the picture has a place, all of it was written, and the album made it
 * visible to the phone's other apps. Nothing here touches Android; [ScreenshotSaver] gives
 * the steps over MediaStore.
 */
object ScreenshotWrite {

    /** The album one new picture goes to. [T] says where a picture is. */
    interface Album<T : Any> {
        /** A place for a new picture that the phone's other apps do not see yet, or null when there is none. */
        fun create(): T?

        /** Writes the picture to [place]; false when it could not all be written. */
        fun fill(place: T): Boolean

        /** Makes the picture at [place] visible to the phone's other apps, and answers how many pictures that changed. */
        fun publish(place: T): Int

        /** Removes whatever is at [place]. */
        fun remove(place: T)
    }

    /**
     * Saves one picture to [album] and answers where it is. Throws when a step fails, and when
     * publishing changed no picture: the picture is then not saved. Once the picture has a
     * place, the album is asked to remove whatever is there when a later step fails.
     */
    fun <T : Any> save(album: Album<T>): T {
        val place = album.create() ?: throw IOException("no place to save the picture")
        try {
            if (!album.fill(place)) throw IOException("could not write the picture")
            val published = album.publish(place)
            if (published < 1) throw IOException("the picture was not published (the album answered $published)")
            return place
        } catch (t: Throwable) {
            try { album.remove(place) } catch (_: Throwable) {}
            throw t
        }
    }
}
