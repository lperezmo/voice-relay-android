package com.lperezmo.voicerelay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Snap, from the Print pill's track: a plain viewfinder that opens over the lock screen, with
 * one big shutter (or either volume key) and a cancel X. The photo is taken into memory only,
 * shrunk to [SnapImage.LONG_EDGE] px and handed to the floating button's service
 * ([WhisperAccessibilityService.snapTaken]), which asks Claude for the dish's name and prints the
 * label. Nothing is written to storage, and the viewfinder closes right after the shot.
 *
 * The system camera app cannot hand a photo to another app while the phone is locked, so the
 * camera is opened here (CameraX). The camera permission is asked for in the app; without it
 * the track has no Snap stop and this closes at once.
 *
 * The service counted the print when Snap was picked; it is told exactly once how the
 * viewfinder ended ([report]), so a cancel or a failure gives the print back. [EXTRA_TICKET]
 * ties this viewfinder to that print.
 */
class SnapActivity : AppCompatActivity() {

    private var ticket = 0
    /** The service was told how this viewfinder ended. */
    private var reported = false
    /** The shutter was pressed: a photo is on its way, and leaving now does not cancel it. */
    private var shooting = false
    private var capture: ImageCapture? = null
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var shutter: ShutterView
    private lateinit var preview: PreviewView
    /** Left open and untouched, the viewfinder gives up, so the camera and the screen do not stay on. */
    private val giveUp = Runnable { if (!shooting) cancel() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ticket = intent.getIntExtra(EXTRA_TICKET, 0)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            report(null, PrintStops.NO_CAMERA)
            finish()
            return
        }
        setContentView(buildViews())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancel()
        })
        startCamera()
        status.postDelayed(giveUp, IDLE_MS)
    }

    /**
     * Snap picked again while this viewfinder is still open (singleTask brings this one back):
     * the service now waits on the new [EXTRA_TICKET], so this viewfinder reports to it.
     * With a photo already on its way the new one is given back at once.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val next = intent.getIntExtra(EXTRA_TICKET, 0)
        if (next == 0 || next == ticket) return
        if (shooting || reported) {
            WhisperAccessibilityService.instance?.snapCancelled(next, PrintStops.BUSY)
            return
        }
        ticket = next
        status.removeCallbacks(giveUp)
        status.postDelayed(giveUp, IDLE_MS)
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun buildViews(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // What is drawn over the picture keeps clear of the status bar and the gesture bar.
        val over = FrameLayout(this)
        root.addView(over, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(over) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        status = TextView(this).apply {
            text = HINT
            textSize = 14f
            setTextColor(PillSkin.COLOR_TEXT)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(PillSkin.COLOR_PANEL)
                setStroke(dp(1f), PillSkin.COLOR_GOLD)
            }
        }
        over.addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(20f)
        })

        val close = TextView(this).apply {
            text = "✕"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_TEXT)
            contentDescription = "Cancel, print nothing"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(PillSkin.COLOR_PANEL)
            }
            setOnClickListener { cancel() }
        }
        over.addView(close, FrameLayout.LayoutParams(dp(48f), dp(48f)).apply {
            gravity = Gravity.TOP or Gravity.START
            topMargin = dp(12f)
            marginStart = dp(12f)
        })

        shutter = ShutterView(this).apply {
            contentDescription = "Take the photo and print its label"
            setOnClickListener { shoot() }
        }
        over.addView(shutter, FrameLayout.LayoutParams(dp(ShutterView.SIZE_DP), dp(ShutterView.SIZE_DP)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(40f)
        })
        return root
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                val provider = future.get()
                val frames = Preview.Builder().build()
                frames.setSurfaceProvider(preview.surfaceProvider)
                // A modest picture is plenty for a name and quick to take; it is shrunk again after.
                val size = ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
                val shot = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(size)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, frames, shot)
                capture = shot
            } catch (e: Exception) {
                Log.w(TAG, "camera did not open: ${e.javaClass.simpleName}")
                fail(PrintStops.NO_CAMERA)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** The shutter or a volume key: takes the one photo this viewfinder is for. */
    private fun shoot() {
        if (shooting || reported) return
        val shot = capture ?: return
        shooting = true
        val takenAt = LocalDateTime.now()
        shutter.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        shutter.isEnabled = false
        status.text = "Got it"
        shot.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val jpeg = try {
                    SnapImage.jpeg(image)
                } catch (e: Exception) {
                    Log.w(TAG, "photo not readable: ${e.javaClass.simpleName}")
                    null
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "photo too big to shrink")
                    null
                } finally {
                    image.close()
                }
                runOnUiThread { taken(jpeg, takenAt) }
                cameraExecutor.shutdown()
            }

            override fun onError(exception: ImageCaptureException) {
                Log.w(TAG, "photo failed: ${exception.imageCaptureError}")
                runOnUiThread { fail(PrintStops.NO_CAMERA) }
                cameraExecutor.shutdown()
            }
        })
    }

    private fun taken(jpeg: ByteArray?, takenAt: LocalDateTime) {
        status.removeCallbacks(giveUp)
        if (jpeg == null) return fail(PrintStops.NO_CAMERA)
        report(Shot(jpeg, takenAt), null)
        status.text = "Got it. Naming the dish…"
        // A moment to see it was taken, then back to the lock screen, where the line by the button tells the rest.
        status.postDelayed({ finish() }, CLOSE_AFTER_SHOT_MS)
    }

    private fun cancel() {
        report(null, PrintStops.SNAP_CANCELLED)
        finish()
    }

    private fun fail(message: String) {
        report(null, message)
        finish()
    }

    /** Tells the service, once, what came of this viewfinder: a [shot], or none and why. */
    private fun report(shot: Shot?, message: String?) {
        if (reported) return
        reported = true
        val service = WhisperAccessibilityService.instance
        if (service == null) {
            Toast.makeText(applicationContext, "Voice Relay's button is off. Nothing printed", Toast.LENGTH_SHORT).show()
            return
        }
        if (shot != null) service.snapTaken(ticket, shot.jpeg, shot.takenAt)
        else service.snapCancelled(ticket, message ?: PrintStops.SNAP_CANCELLED)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) shoot()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(keyCode, event)

    /** The screen went off, or something else came to the front: nothing is printed, unless the photo was already taken. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !shooting) {
            report(null, PrintStops.SNAP_CANCELLED)
            finish()
        }
    }

    override fun onDestroy() {
        if (::status.isInitialized) status.removeCallbacks(giveUp)
        // A shot under way still needs the executor for its answer, and shuts it down itself.
        if (!shooting) {
            cameraExecutor.shutdown()
            report(null, PrintStops.SNAP_CANCELLED)
        }
        super.onDestroy()
    }

    private class Shot(val jpeg: ByteArray, val takenAt: LocalDateTime)

    /** The shutter: a white ring around a gold disc, which shrinks a little under the finger. */
    private class ShutterView(context: Context) : View(context) {
        private val dp = context.resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * dp
            color = 0xFFFFFFFF.toInt()
        }
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PillSkin.COLOR_GOLD }
        private val oval = RectF()

        init {
            isClickable = true
            isFocusable = true
            isHapticFeedbackEnabled = true
        }

        override fun onDraw(canvas: Canvas) {
            val r = minOf(width, height) / 2f
            canvas.drawCircle(width / 2f, height / 2f, r - ring.strokeWidth, ring)
            val inner = (r - 9f * dp) * (if (isPressed) 0.9f else 1f)
            disc.alpha = if (isEnabled) 255 else 110
            oval.set(width / 2f - inner, height / 2f - inner, width / 2f + inner, height / 2f + inner)
            canvas.drawOval(oval, disc)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val handled = super.onTouchEvent(event)
            invalidate()
            return handled
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        companion object {
            const val SIZE_DP = 78f
        }
    }

    companion object {
        private const val TAG = "Snap"
        const val EXTRA_TICKET = "com.lperezmo.voicerelay.SNAP_TICKET"
        const val HINT = "Point at the food, then tap the circle"
        private const val CLOSE_AFTER_SHOT_MS = 700L
        /** How long the viewfinder waits for the shutter before it closes, printing nothing. */
        const val IDLE_MS = 60_000L

        fun intent(context: Context, ticket: Int): Intent = Intent(context, SnapActivity::class.java)
            .putExtra(EXTRA_TICKET, ticket)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/** The photo for Claude: upright, at most [LONG_EDGE] px on its long edge, as a JPEG, in memory only. */
object SnapImage {
    /** Plenty to tell one dish from another; a small upload. */
    const val LONG_EDGE = 1024
    const val QUALITY = 85

    /** The size [width] x [height] shrinks to so its long edge is at most [longEdge]; never grown. */
    fun fit(width: Int, height: Int, longEdge: Int = LONG_EDGE): Pair<Int, Int> {
        val long = maxOf(width, height)
        if (long <= longEdge || long <= 0) return width to height
        val scale = longEdge.toDouble() / long
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    /** [image] (as CameraX took it) as an upright, shrunk JPEG. */
    fun jpeg(image: ImageProxy): ByteArray {
        val full = image.toBitmap()
        val (w, h) = fit(full.width, full.height)
        val matrix = Matrix().apply {
            postScale(w.toFloat() / full.width, h.toFloat() / full.height)
            postRotate(image.imageInfo.rotationDegrees.toFloat())
        }
        val upright = Bitmap.createBitmap(full, 0, 0, full.width, full.height, matrix, true)
        if (upright !== full) full.recycle()
        return ByteArrayOutputStream().use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            upright.recycle()
            out.toByteArray()
        }
    }
}
