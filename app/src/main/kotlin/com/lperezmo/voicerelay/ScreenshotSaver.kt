package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
 * pictures through MediaStore, which needs no storage permission; it is not logged. It goes
 * nowhere else unless the stop picked on the screenshot track hands it to another app on the
 * phone ([pass]).
 */
class ScreenshotSaver(private val service: AccessibilityService) {

    private val main = Handler(Looper.getMainLooper())

    /**
     * [captured] runs once on the main thread as soon as the picture is taken, or could not be:
     * whatever was hidden for it can come back. It answers whether the picture is still wanted;
     * when it is not, nothing is saved and [done] is not called. Otherwise [done] runs once on
     * the main thread after that, with the saved picture, or with null and what to tell the user.
     */
    fun take(captured: () -> Boolean, done: (saved: Uri?, error: String?) -> Unit) {
        val capturedOnce = AtomicBoolean(false)
        val doneOnce = AtomicBoolean(false)
        val wanted: () -> Boolean = { capturedOnce.compareAndSet(false, true) && captured() }
        val finish: (Uri?, String?) -> Unit = { saved, error ->
            if (doneOnce.compareAndSet(false, true)) main.post { done(saved, error) }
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
                            val bitmap = read(result)
                            val saved = bitmap?.let { save(it) }
                            finish(
                                saved,
                                when {
                                    bitmap == null -> ScreenshotFile.NOT_TAKEN
                                    saved == null -> ScreenshotFile.NOT_SAVED
                                    else -> null
                                },
                            )
                        }.start()
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "Screenshot: failed, code $errorCode")
                        if (!wanted()) return
                        finish(
                            null,
                            if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) ScreenshotFile.TOO_SOON
                            else ScreenshotFile.NOT_TAKEN,
                        )
                    }
                },
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not ask for one", t)
            if (wanted()) finish(null, ScreenshotFile.NOT_TAKEN)
        }
    }

    /** Where [bitmap] was saved, or null when it could not be written or published. Recycles it either way. */
    private fun save(bitmap: Bitmap): Uri? {
        return try {
            write(bitmap)
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not save", t)
            null
        } finally {
            bitmap.recycle()
        }
    }

    /** Whether [stop] can be offered: Save always, the others when their app's share target answers. */
    fun offers(stop: ScreenshotStop): Boolean {
        val send = sendIntent(stop, null) ?: return true
        return try {
            service.packageManager.queryIntentActivities(send, 0).isNotEmpty()
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not look for ${stop.app}", t)
            false
        }
    }

    /**
     * Hands the saved picture [saved] to [stop]'s app, with leave to read that one picture.
     * True when there was nothing to hand over ([ScreenshotStop.SAVE]) or the app was started.
     */
    fun pass(stop: ScreenshotStop, saved: Uri): Boolean {
        val send = sendIntent(stop, saved) ?: return true
        return try {
            service.startActivity(send)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Screenshot: could not start ${stop.app}", t)
            false
        }
    }

    /** The share of [saved] addressed to [stop]'s share target and to nothing else; null for [ScreenshotStop.SAVE]. */
    private fun sendIntent(stop: ScreenshotStop, saved: Uri?): Intent? {
        val pkg = stop.pkg ?: return null
        val activity = stop.activity ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            setClassName(pkg, activity)
            type = ScreenshotFile.MIME
            if (saved != null) {
                putExtra(Intent.EXTRA_STREAM, saved)
                clipData = ClipData.newRawUri(null, saved)
                // Makes this share differ from the last one, so Android starts it instead of
                // bringing back a share to the same app that has not closed yet.
                identifier = saved.toString()
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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

    /**
     * Writes [bitmap] as a new picture in the screenshots album and answers where it is, once
     * MediaStore has published it ([ScreenshotWrite]); MediaStore is asked to remove the new
     * picture if writing or publishing it fails.
     */
    private fun write(bitmap: Bitmap): Uri {
        val resolver = service.contentResolver
        return ScreenshotWrite.save(object : ScreenshotWrite.Album<Uri> {
            override fun create(): Uri? {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, ScreenshotFile.name(LocalDateTime.now()))
                    put(MediaStore.Images.Media.MIME_TYPE, ScreenshotFile.MIME)
                    put(MediaStore.Images.Media.RELATIVE_PATH, ScreenshotFile.folder(Build.MANUFACTURER))
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                return resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            }

            override fun fill(place: Uri): Boolean {
                val out = resolver.openOutputStream(place) ?: throw IOException("could not open the new picture")
                return out.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }

            override fun publish(place: Uri): Int {
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                return resolver.update(place, ready, null, null)
            }

            override fun remove(place: Uri) {
                resolver.delete(place, null, null)
            }
        })
    }

    private companion object {
        const val TAG = "VoiceRelay"
    }
}
