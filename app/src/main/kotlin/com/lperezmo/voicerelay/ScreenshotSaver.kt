package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.Display
import java.io.IOException
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Takes one screenshot with the accessibility service and saves it as a PNG in the phone's
 * screenshots folder ([ScreenshotFile]). Android's accessibility screenshot plays no sound and
 * shows nothing on the screen, and Android limits how often one can be taken. The picture goes to the phone's shared
 * pictures through MediaStore, which needs no storage permission; it is not logged and goes
 * nowhere else.
 */
class ScreenshotSaver(private val service: AccessibilityService) {

    private val main = Handler(Looper.getMainLooper())

    /**
     * [captured] runs once on the main thread as soon as the picture is taken, or could not be:
     * whatever was hidden for it can come back. It answers whether the picture is still wanted;
     * when it is not, nothing is saved and [done] is not called. Otherwise [done] runs once on
     * the main thread after that, with null when the file is saved, else what to tell the user.
     */
    fun take(captured: () -> Boolean, done: (error: String?) -> Unit) {
        val capturedOnce = AtomicBoolean(false)
        val doneOnce = AtomicBoolean(false)
        val wanted: () -> Boolean = { capturedOnce.compareAndSet(false, true) && captured() }
        val finish: (String?) -> Unit = { error ->
            if (doneOnce.compareAndSet(false, true)) main.post { done(error) }
        }
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        if (!wanted()) {
                            try { result.hardwareBuffer.close() } catch (_: Throwable) {}
                            return
                        }
                        // Copying and compressing a full screen takes a moment: off the main thread.
                        Thread {
                            finish(save(result))
                        }.start()
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "Screenshot: failed, code $errorCode")
                        if (!wanted()) return
                        finish(
                            if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) ScreenshotFile.TOO_SOON
                            else ScreenshotFile.NOT_TAKEN
                        )
                    }
                },
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not ask for one", t)
            if (wanted()) finish(ScreenshotFile.NOT_TAKEN)
        }
    }

    /** Null when saved, else what to tell the user. */
    private fun save(result: AccessibilityService.ScreenshotResult): String? {
        val bitmap = read(result) ?: return ScreenshotFile.NOT_TAKEN
        return try {
            write(bitmap)
            null
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not save", t)
            ScreenshotFile.NOT_SAVED
        } finally {
            bitmap.recycle()
        }
    }

    /** The screenshot as a bitmap that can be compressed, or null. Closes the screenshot's buffer either way. */
    private fun read(result: AccessibilityService.ScreenshotResult): Bitmap? {
        val buffer = result.hardwareBuffer
        try {
            val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return null
            try {
                return hw.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                hw.recycle()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not read the picture", t)
            return null
        } finally {
            try { buffer.close() } catch (_: Throwable) {}
        }
    }

    /** Writes [bitmap] as a new picture in the screenshots album; the half-written file is removed if that fails. */
    private fun write(bitmap: Bitmap) {
        val resolver = service.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, ScreenshotFile.name(LocalDateTime.now()))
            put(MediaStore.Images.Media.MIME_TYPE, ScreenshotFile.MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, ScreenshotFile.folder(Build.MANUFACTURER))
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("no place to save the picture")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("could not open the new picture")
            out.use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("could not write the picture") }
            val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, ready, null, null)
        } catch (t: Throwable) {
            try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
            throw t
        }
    }

    private companion object {
        const val TAG = "VoiceRelay"
    }
}
