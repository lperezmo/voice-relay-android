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
import androidx.camera.core.ImageProxy
import androidx.camera.view.PreviewView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime

/**
 * Snap, from the Print pill's track: a plain viewfinder that opens over the lock screen too, with
 * one big shutter (or either volume key), a cancel X and Done. It keeps shooting: each photo is
 * taken into memory only, shrunk to [SnapImage.LONG_EDGE] px and handed to the floating
 * button's service ([WhisperAccessibilityService.snapTaken]), which asks Claude for the dish's
 * name and prints its label, one label per photo, in order. A counter says how many were sent,
 * and the line at the top how the last one went. Nothing is written to storage.
 *
 * While the phone is locked each shot counts against the lock screen's labels and photos ([PrintGate.shoot]); with either
 * used up the shutter dims and says to unlock. ✕, back, Done, a minute without a shot, or the
 * screen going off close it. The system camera app cannot hand a photo to another app while the
 * phone is locked, so the camera is opened here ([SnapCamera]). The camera permission is asked
 * for in the app; without it the track has no Snap stop and this closes at once.
 *
 * [EXTRA_TICKET] ties this viewfinder to the one the service opened ([PrintGate.openSnap]); the
 * service is told exactly once that it closed ([close]).
 */
class SnapActivity : AppCompatActivity() {

    private var ticket = 0
    /** The service was told this viewfinder closed. */
    private var closed = false
    /** Photos taken and handed over to be named and printed. */
    private var sent = 0
    private var camera: SnapCamera? = null
    private lateinit var status: TextView
    private lateinit var counter: TextView
    private lateinit var done: TextView
    private lateinit var shutter: ShutterView
    private lateinit var preview: PreviewView
    /** Left open without a shot, the viewfinder gives up, so the camera and the screen do not stay on. */
    private val giveUp = Runnable { if (camera?.taking != true) close(PrintStops.SNAP_CANCELLED) }
    /** What the service says about each label, shown in [status]; a label given back may light the shutter again. */
    private val lines: (String) -> Unit = { text ->
        if (!closed && ::status.isInitialized) {
            status.text = text
            refreshShutter(sayWhy = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ticket = intent.getIntExtra(EXTRA_TICKET, 0)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            close(PrintStops.NO_CAMERA)
            return
        }
        setContentView(buildViews())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = close(PrintStops.SNAP_CANCELLED)
        })
        sink = lines
        camera = SnapCamera(this, preview, Size(1600, 1200)).also { it.start { close(PrintStops.NO_CAMERA) } }
        refreshShutter()
        status.postDelayed(giveUp, IDLE_MS)
    }

    /** Snap picked again while this viewfinder is open cannot happen (the service is busy until it closes); nothing to do. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun panel() = GradientDrawable().apply {
        cornerRadius = dp(18f).toFloat()
        setColor(PillSkin.COLOR_PANEL)
        setStroke(dp(1f), PillSkin.COLOR_GOLD)
    }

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
            maxLines = 3
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_TEXT)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            background = panel()
        }
        over.addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(20f)
            marginStart = dp(68f)
            marginEnd = dp(68f)
        })

        val x = TextView(this).apply {
            text = "✕"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_TEXT)
            contentDescription = "Close the viewfinder"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(PillSkin.COLOR_PANEL)
            }
            setOnClickListener { close(PrintStops.SNAP_CANCELLED) }
        }
        over.addView(x, FrameLayout.LayoutParams(dp(48f), dp(48f)).apply {
            gravity = Gravity.TOP or Gravity.START
            topMargin = dp(12f)
            marginStart = dp(12f)
        })

        shutter = ShutterView(this).apply {
            contentDescription = "Take a photo and print its label"
            setOnClickListener { shoot() }
        }
        over.addView(shutter, FrameLayout.LayoutParams(dp(ShutterView.SIZE_DP), dp(ShutterView.SIZE_DP)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(40f)
        })

        counter = TextView(this).apply {
            textSize = 14f
            setTextColor(PillSkin.COLOR_GOLD)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(PillSkin.COLOR_PANEL)
            }
            visibility = View.INVISIBLE
        }
        over.addView(counter, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            bottomMargin = dp(62f)
            marginStart = dp(20f)
        })

        done = TextView(this).apply {
            text = "Done"
            textSize = 16f
            setTextColor(PillSkin.COLOR_ON_GOLD)
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(PillSkin.COLOR_GOLD)
            }
            contentDescription = "Done, close the viewfinder"
            visibility = View.INVISIBLE
            setOnClickListener { close(PrintStops.SNAP_CANCELLED) }
        }
        over.addView(done, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            bottomMargin = dp(56f)
            marginEnd = dp(20f)
        })
        return root
    }

    /** The shutter or a volume key: one more photo, if the lock screen allows another. */
    private fun shoot() {
        val cam = camera ?: return
        if (closed || !cam.ready || cam.taking) return
        val service = WhisperAccessibilityService.instance ?: return close(PrintStops.SNAP_CANCELLED)
        val shot = when (val s = service.snapShoot(ticket)) {
            is PrintGate.Shot.Refuse -> {
                status.text = s.message
                refreshShutter()
                return
            }
            is PrintGate.Shot.Go -> s
        }
        val takenAt = LocalDateTime.now()
        shutter.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        status.removeCallbacks(giveUp)
        status.text = "Got it"
        val started = cam.take({ image -> SnapImage.jpeg(image) }) { jpeg ->
            val svc = WhisperAccessibilityService.instance
            if (jpeg == null) {
                svc?.snapShotFailed(shot)
                if (!closed) status.text = PHOTO_FAILED
            } else if (svc == null) {
                Toast.makeText(applicationContext, "Voice Relay's button is off. Nothing printed", Toast.LENGTH_SHORT).show()
            } else {
                sent++
                svc.snapTaken(shot, jpeg, takenAt)
                if (!closed) {
                    counter.text = PrintStops.sent(sent)
                    counter.visibility = View.VISIBLE
                    done.visibility = View.VISIBLE
                }
            }
            if (!closed) {
                refreshShutter()
                status.removeCallbacks(giveUp)
                status.postDelayed(giveUp, IDLE_MS)
            }
        }
        if (!started) {
            service.snapShotFailed(shot)
            status.text = PHOTO_FAILED
            status.postDelayed(giveUp, IDLE_MS)
        }
        refreshShutter()
    }

    /** The shutter takes a photo when the camera is free and the lock screen allows another; dimmed, it says to unlock. */
    private fun refreshShutter(sayWhy: Boolean = true) {
        if (closed || !::shutter.isInitialized) return
        val left = WhisperAccessibilityService.instance?.snapShotsLeft() ?: 0
        val taking = camera?.taking == true
        shutter.isEnabled = left > 0 && !taking
        shutter.spent = left <= 0
        if (sayWhy && left <= 0 && !taking) status.text = PrintStops.UNLOCK_FOR_MORE
    }

    /** Tells the service, once, that this viewfinder closed ([message] when no photo was sent), and goes. */
    private fun close(message: String) {
        if (!closed) {
            closed = true
            if (::status.isInitialized) status.removeCallbacks(giveUp)
            // A photo still on its way counts as sent: its label prints, so "No photo taken" would be wrong.
            val shots = sent + if (camera?.taking == true) 1 else 0
            camera?.close()
            if (sink === lines) sink = null
            val service = WhisperAccessibilityService.instance
            if (service == null) {
                if (shots == 0) Toast.makeText(applicationContext, "Voice Relay's button is off. Nothing printed", Toast.LENGTH_SHORT).show()
            } else {
                service.snapClosed(ticket, shots, message)
            }
        }
        if (!isFinishing) finish()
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

    /** The screen went off, or something else came to the front: the viewfinder closes. A photo already taken still prints. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) close(PrintStops.SNAP_CANCELLED)
    }

    override fun onDestroy() {
        close(PrintStops.SNAP_CANCELLED)
        super.onDestroy()
    }

    /** The shutter: a white ring around a gold disc, which shrinks a little under the finger. */
    class ShutterView(context: Context) : View(context) {
        private val dp = context.resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * dp
            color = 0xFFFFFFFF.toInt()
        }
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PillSkin.COLOR_GOLD }

        /** No shots left before an unlock: drawn grey, not gold. */
        var spent = false
            set(value) {
                if (field == value) return
                field = value
                alpha = if (value) 0.45f else 1f
                invalidate()
            }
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
        const val EXTRA_TICKET = "com.lperezmo.voicerelay.SNAP_TICKET"
        const val HINT = "Point at the food, then tap the circle"
        const val PHOTO_FAILED = "That photo did not come out. Nothing printed for it"
        /** How long the viewfinder waits for the next shot before it closes. */
        const val IDLE_MS = 60_000L

        /** The open viewfinder's status line, for the service's word on each label. Main thread. */
        var sink: ((String) -> Unit)? = null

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
        val upright = upright(image, LONG_EDGE)
        return jpeg(upright).also { upright.recycle() }
    }

    /** [image] (as CameraX took it) upright, at most [longEdge] px on its long edge. */
    fun upright(image: ImageProxy, longEdge: Int): Bitmap {
        val full = image.toBitmap()
        val (w, h) = fit(full.width, full.height, longEdge)
        val matrix = Matrix().apply {
            postScale(w.toFloat() / full.width, h.toFloat() / full.height)
            postRotate(image.imageInfo.rotationDegrees.toFloat())
        }
        val upright = Bitmap.createBitmap(full, 0, 0, full.width, full.height, matrix, true)
        if (upright !== full) full.recycle()
        return upright
    }

    /** [bitmap] as a JPEG, in memory. */
    fun jpeg(bitmap: Bitmap, quality: Int = QUALITY): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        out.toByteArray()
    }
}
