package com.lperezmo.voicerelay

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The back camera for a viewfinder over the lock screen ([SnapActivity], [ManyActivity]): its
 * picture in [preview], and still photos taken into memory only, about [size] (CameraX picks the
 * nearest it has). Tied to [activity]'s lifecycle, so the camera lets go when it stops.
 *
 * A photo under way when the viewfinder closes still finishes and is handed over: [close]
 * shuts the camera thread down only once that photo is done.
 */
class SnapCamera(private val activity: AppCompatActivity, private val preview: PreviewView, private val size: Size) {

    private var capture: ImageCapture? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    /** A photo is being taken or read. Main thread. */
    var taking = false
        private set
    private var closed = false

    /** True once the camera is open and can take a photo. */
    val ready: Boolean get() = capture != null && !closed

    /** Opens the back camera; [failed] runs on the main thread if it cannot. */
    fun start(failed: () -> Unit) {
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (closed || activity.isFinishing || activity.isDestroyed) return@addListener
            try {
                val provider = future.get()
                val frames = Preview.Builder().build()
                frames.setSurfaceProvider(preview.surfaceProvider)
                val selector = ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
                val shot = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(selector)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, frames, shot)
                capture = shot
            } catch (e: Exception) {
                Log.w(TAG, "camera did not open: ${e.javaClass.simpleName}")
                failed()
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    /**
     * Takes one photo. [read] turns it into what is wanted on the camera thread (it may throw,
     * or run out of memory: both count as no photo); [done] gets that, or null, on the main
     * thread. False, and nothing happens, while the camera is not ready or a photo is under way.
     */
    fun <T : Any> take(read: (ImageProxy) -> T, done: (T?) -> Unit): Boolean {
        val shot = capture ?: return false
        if (taking || closed) return false
        taking = true
        try {
            shot.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val out = try {
                        read(image)
                    } catch (e: Exception) {
                        Log.w(TAG, "photo not readable: ${e.javaClass.simpleName}")
                        null
                    } catch (e: OutOfMemoryError) {
                        Log.w(TAG, "photo too big to read")
                        null
                    } finally {
                        image.close()
                    }
                    main.post { ended(out, done) }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.w(TAG, "photo failed: ${exception.imageCaptureError}")
                    main.post { ended(null, done) }
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "photo not started: ${e.javaClass.simpleName}")
            taking = false
            return false
        }
        return true
    }

    private fun <T> ended(out: T?, done: (T?) -> Unit) {
        taking = false
        if (closed) executor.shutdown()
        done(out)
    }

    /** The viewfinder is closing: no more photos. One under way still ends and is handed over. */
    fun close() {
        if (closed) return
        closed = true
        capture = null
        if (!taking) executor.shutdown()
    }

    private companion object {
        const val TAG = "Snap"
    }
}
