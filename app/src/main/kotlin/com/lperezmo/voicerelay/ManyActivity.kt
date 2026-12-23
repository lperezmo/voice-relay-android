package com.lperezmo.voicerelay

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.util.Size
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.camera.view.PreviewView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Snap many, from the Print pill's track: one photo of several things, then a crop (a box to
 * drag, or an outline drawn around what to label: [CropView], [OutlineView]), then
 * Claude Sonnet lists what is in the crop ([ManyNamer]), then a review where each item can be
 * switched off, renamed, set to more copies, and seen as Fridge Labels will print it (a real
 * preview, which never prints). "Print N labels" asks for an unlock first if the phone is
 * locked, and only then sends them, in order, saying how each went. ✕ prints nothing.
 *
 * Opens over the lock screen and opens nothing else: no gallery, no share, no settings; text
 * fields have no share or assist actions. The photo is kept in memory only; only the cropped
 * part, sized for the model ([ClaudeImage.fit]), goes to Claude. The Claude call counts toward
 * the photos allowed before an unlock while the phone is locked ([WhisperAccessibilityService.manyFind]);
 * printing needs the unlock, so it takes nothing from the lock screen's labels.
 *
 * Left alone while locked it closes (a minute in the viewfinder, three elsewhere), and so does
 * the screen going off while locked.
 */
class ManyActivity : AppCompatActivity() {

    private enum class Stage { CAMERA, CROP, FINDING, REVIEW, PRINTING, DONE }

    private var stage = Stage.CAMERA
    private lateinit var frame: FrameLayout
    private var camera: SnapCamera? = null
    /** The whole photo, upright; dropped once the review shows. */
    private var photo: Bitmap? = null
    /** The part sent to Claude, at the size sent: the review draws its boxes on it. */
    private var sentImage: Bitmap? = null
    private var takenAt: LocalDateTime = LocalDateTime.now()
    private var crop = CropRect.START
    /** The outline drawn on this photo, kept while the box is picked so Draw brings it back. */
    private var outline: CropOutline? = null
    /** Draw an outline instead of dragging the box: the last choice made on this screen. */
    private var drawMode = false
    private lateinit var settings: AppSettings
    private var rows: List<ManyRow> = emptyList()
    private val rowViews = ArrayList<RowViews>()
    /** Bumped when a Claude answer would be stale (cancelled, retaken). */
    private var findToken = 0
    private val work = Executors.newSingleThreadExecutor()
    private val previews = Executors.newSingleThreadExecutor()
    private val printing = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private var visible = false
    /** The unlock prompt is up: leaving the screen for it does not close this. */
    private var awaitingUnlock = false
    @Volatile private var stopRun = false
    private var status: TextView? = null
    private var printButton: TextView? = null
    private var boxes: BoxesView? = null
    private var selected = -1
    private var shutter: SnapActivity.ShutterView? = null
    private val idle = Runnable { idleOut() }

    private val keyguard: KeyguardManager? get() = getSystemService(KeyguardManager::class.java)
    private val locked: Boolean get() = keyguard?.isKeyguardLocked != false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened with the phone unlocked, the photo and the names must not turn up over the lock screen later.
        setShowWhenLocked(locked)
        current = this
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            close(PrintStops.NO_CAMERA)
            return
        }
        settings = AppSettings(this)
        drawMode = settings.manyDraw
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        frame = FrameLayout(this)
        root.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelPressed()
        })
        showCamera()
    }

    // --- 1. the viewfinder ---

    private fun showCamera() {
        stage = Stage.CAMERA
        frame.removeAllViews()
        val preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        frame.addView(preview, match())
        val hint = statusView(HINT_CAMERA)
        frame.addView(hint, FrameLayout.LayoutParams(wrap(), wrap()).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(20f)
            marginStart = dp(68f)
            marginEnd = dp(68f)
        })
        status = hint
        frame.addView(closeButton(), FrameLayout.LayoutParams(dp(48f), dp(48f)).apply {
            gravity = Gravity.TOP or Gravity.START
            topMargin = dp(12f)
            marginStart = dp(12f)
        })
        val s = SnapActivity.ShutterView(this).apply {
            contentDescription = "Take the photo"
            setOnClickListener { shoot() }
        }
        shutter = s
        frame.addView(s, FrameLayout.LayoutParams(dp(SnapActivity.ShutterView.SIZE_DP), dp(SnapActivity.ShutterView.SIZE_DP)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(40f)
        })
        camera?.close()
        camera = SnapCamera(this, preview, Size(2560, 1920)).also { it.start { close(PrintStops.NO_CAMERA) } }
        poke()
    }

    private fun shoot() {
        val cam = camera ?: return
        if (stage != Stage.CAMERA || closed || !cam.ready || cam.taking) return
        shutter?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        shutter?.isEnabled = false
        status?.text = "Got it"
        val at = LocalDateTime.now()
        val started = cam.take({ image -> SnapImage.upright(image, ClaudeImage.HIGH_RES_EDGE) }) { bitmap ->
            if (closed || stage != Stage.CAMERA) {
                bitmap?.recycle()
                return@take
            }
            if (bitmap == null) {
                shutter?.isEnabled = true
                status?.text = PHOTO_FAILED
                return@take
            }
            cam.close()
            camera = null
            photo = bitmap
            takenAt = at
            crop = CropRect.START
            outline = null
            showCrop(null)
        }
        if (!started) {
            shutter?.isEnabled = true
            status?.text = PHOTO_FAILED
        }
    }

    // --- 2. the crop ---

    private fun showCrop(message: String?) {
        val bitmap = photo ?: return close(null)
        stage = Stage.CROP
        frame.removeAllViews()
        // One finger at a time: a second one tapping Find items or the switch mid-stroke would act on the old outline.
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isMotionEventSplittingEnabled = false
        }
        column.addView(topBar(message ?: if (drawMode) HINT_DRAW else HINT_CROP), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        val view = if (drawMode) {
            OutlineView(this, bitmap, outline, { outline = it; status?.text = HINT_DRAW }) { status?.text = DRAW_BIGGER }
        } else {
            CropView(this, bitmap, crop) { crop = it }
        }
        column.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // On a row of its own: beside Retake and Find items it would squeeze them on a narrow phone.
        column.addView(modeSwitch(), LinearLayout.LayoutParams(wrap(), wrap()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10f)
        })
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(14f))
        }
        bar.addView(plainButton("Retake") { retake() }, LinearLayout.LayoutParams(wrap(), wrap()))
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(goldButton("Find items") { find() }, LinearLayout.LayoutParams(wrap(), wrap()))
        column.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        frame.addView(column, match())
        poke()
    }

    /** Box or Draw, side by side; the one in use in gold. A tap on the other switches and is remembered. */
    private fun modeSwitch(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = GradientDrawable().apply {
                cornerRadius = dp(22f).toFloat()
                setColor(PillSkin.COLOR_PANEL)
                setStroke(dp(1f), PillSkin.COLOR_EDGE)
            }
        }
        for ((draw, label) in listOf(false to "Box", true to "Draw")) {
            val on = draw == drawMode
            row.addView(TextView(this).apply {
                isClickable = true
                isFocusable = true
                // Read as one of two choices, saying which is picked.
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = on
                    }
                }
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(if (on) PillSkin.COLOR_ON_GOLD else PillSkin.COLOR_TEXT)
                setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
                contentDescription = if (draw) "Draw around what to label" else "Drag a box around what to label"
                if (on) {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(19f).toFloat()
                        setColor(PillSkin.COLOR_GOLD)
                    }
                }
                setOnClickListener { pickMode(draw) }
            }, LinearLayout.LayoutParams(wrap(), wrap()))
        }
        return row
    }

    private fun pickMode(draw: Boolean) {
        if (stage != Stage.CROP || draw == drawMode) return
        drawMode = draw
        settings.manyDraw = draw
        showCrop(null)
    }

    private fun retake() {
        if (stage != Stage.CROP) return
        findToken++
        photo?.recycle()
        photo = null
        showCamera()
    }

    /** "Find items": the cropped part, sized for the model, goes to Claude through the service. */
    private fun find() {
        val bitmap = photo ?: return
        if (closed || stage != Stage.CROP) return
        // Draw picked but nothing drawn yet: the box is not used behind its back.
        val shape = if (drawMode) outline else null
        if (drawMode && shape == null) {
            status?.text = DRAW_FIRST
            return
        }
        stage = Stage.FINDING
        val token = ++findToken
        frame.removeAllViews()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(topBar(FINDING), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        val box = FrameLayout(this)
        box.addView(if (shape != null) OutlineView(this, bitmap, shape, null) else CropView(this, bitmap, crop, null), match())
        box.addView(
            ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(PillSkin.COLOR_GOLD) },
            FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.CENTER),
        )
        column.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(column, match())
        val area = crop
        try {
            work.execute { cropAndSize(token, bitmap, area, shape) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closing.
        }
    }

    /**
     * On [work]: the crop of [bitmap], sized for the model, and its JPEG; handed to [cropped].
     * With [shape], what is inside that outline, black around it ([OutlineImage.cut]); else [area].
     */
    private fun cropAndSize(token: Int, bitmap: Bitmap, area: CropRect, shape: CropOutline?) {
        val made = try {
            val own = if (shape != null) {
                // Always a new bitmap: the whole photo stays for the crop screen.
                OutlineImage.cut(bitmap, shape)
            } else {
                val px = area.pixels(bitmap.width, bitmap.height)
                val part = Bitmap.createBitmap(bitmap, px[0], px[1], px[2], px[3])
                val (w, h) = ClaudeImage.fit(part.width, part.height)
                val sized = if (w == part.width && h == part.height) part else Bitmap.createScaledBitmap(part, w, h, true)
                // The whole photo stays for the crop screen; the review keeps its own copy of what was sent.
                if (sized === bitmap) sized.copy(Bitmap.Config.ARGB_8888, false) else sized
            }
            // Only the crop leaves: what is outside it (the box, or the outline) is never sent.
            own to SnapImage.jpeg(own)
        } catch (e: Exception) {
            Log.w(TAG, "crop failed: ${e.javaClass.simpleName}")
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "crop too big")
            null
        }
        main.post { cropped(token, made, shape != null) }
    }

    private fun cropped(token: Int, made: Pair<Bitmap, ByteArray>?, outlined: Boolean) {
        if (closed || token != findToken || stage != Stage.FINDING) {
            made?.first?.recycle()
            return
        }
        if (made == null) return showCrop("That crop did not work. Try again")
        val (image, jpeg) = made
        val service = WhisperAccessibilityService.instance
        if (service == null) {
            image.recycle()
            return showCrop(BUTTON_OFF)
        }
        val refused = service.manyFind(jpeg, image.width, image.height, outlined) { answer -> answered(token, image, answer) }
        if (refused != null) {
            image.recycle()
            showCrop(refused)
        }
    }

    private fun answered(token: Int, image: Bitmap, answer: OpenAiClient.Result) {
        if (closed || token != findToken || stage != Stage.FINDING) {
            image.recycle()
            return
        }
        val items = ManyNamer.parse(answer.text, image.width, image.height)
        when {
            items == null -> {
                image.recycle()
                Log.i(TAG, "no items (${if (answer.error != null) "error ${answer.httpCode}" else "unreadable answer"})")
                showCrop(PrintStops.findingFailed(answer.error))
            }
            items.isEmpty() -> {
                image.recycle()
                showCrop(PrintStops.NOTHING_FOUND)
            }
            else -> {
                sentImage?.recycle()
                sentImage = image
                photo?.recycle()
                photo = null
                rows = ManyPlan.rows(items)
                showReview()
            }
        }
    }

    // --- 3. the review ---

    private fun showReview() {
        val image = sentImage ?: return close(null)
        stage = Stage.REVIEW
        frame.removeAllViews()
        rowViews.clear()
        selected = -1
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val found = if (rows.size == 1) "1 item found" else "${rows.size} items found"
        column.addView(topBar("$found. Check them, then print"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        val b = BoxesView(this, image, rows.map { it.box }) { i -> select(i, scroll = true) }
        boxes = b
        column.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.34f).toInt()))
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }
        val scroll = ScrollView(this).apply { addView(list) }
        for ((i, row) in rows.withIndex()) {
            val v = rowView(i, row)
            rowViews.add(v)
            list.addView(v.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()).apply { bottomMargin = dp(8f) })
        }
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(6f), dp(16f), dp(14f))
        }
        val line = TextView(this).apply {
            textSize = 13f
            maxLines = 3
            setTextColor(PillSkin.COLOR_TEXT_DIM)
            gravity = Gravity.CENTER
            text = if (locked) "Printing asks you to unlock first" else ""
        }
        status = line
        bottom.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()).apply { bottomMargin = dp(6f) })
        val print = goldButton("") { printPressed() }.apply { gravity = Gravity.CENTER }
        printButton = print
        bottom.addView(print, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        column.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        frame.addView(column, match())
        refreshTotal()
        rowViews.forEach { schedulePreview(it, 0L) }
        poke()
    }

    /** The views of one row, and the preview asked for last (later answers win). */
    private inner class RowViews(
        val row: ManyRow, val root: LinearLayout, val toggle: SwitchCompat, val name: EditText, val kind: TextView,
        val minus: TextView, val copies: TextView, val plus: TextView, val thumb: ImageView, val note: TextView, val result: TextView,
    ) {
        var generation = 0
        val refresh = Runnable { requestPreview(this) }
    }

    private fun rowView(i: Int, row: ManyRow): RowViews {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = rowBackground(false)
        }
        val number = TextView(this).apply {
            text = row.number.toString()
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_ON_GOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(PillSkin.COLOR_GOLD)
            }
        }
        root.addView(number, LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { marginEnd = dp(6f) })
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val toggle = SwitchCompat(this).apply {
            isChecked = row.on
            contentDescription = "Print item ${row.number}"
            thumbTintList = ColorStateList(states, intArrayOf(PillSkin.COLOR_GOLD, 0xFF9E9E9E.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0x80F2C46D.toInt(), 0x55FFFFFF))
        }
        root.addView(toggle, LinearLayout.LayoutParams(wrap(), wrap()))

        val middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val name = EditText(this).apply {
            setText(row.name)
            textSize = 16f
            setTextColor(PillSkin.COLOR_TEXT)
            setHintTextColor(PillSkin.COLOR_TEXT_DIM)
            hint = "Name"
            isSingleLine = true
            // No suggestions: a spell-check popup's "Add to dictionary" would open Settings.
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(DishNamer.MAX_CHARS))
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            backgroundTintList = ColorStateList.valueOf(PillSkin.COLOR_GOLD)
            // Over the lock screen nothing may lead out of the app or into the owner's clipboard:
            // no selection or insertion menu at all (no share, assist, cut, copy or paste).
            isLongClickable = false
            customSelectionActionModeCallback = NoMenu
            customInsertionActionModeCallback = NoMenu
            setOnFocusChangeListener { _, focus -> if (focus) select(i, scroll = false) }
        }
        middle.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val kind = chip(kindText(row.opened))
        controls.addView(kind, LinearLayout.LayoutParams(wrap(), wrap()).apply { marginEnd = dp(10f) })
        val minus = stepButton("−", "One copy fewer")
        val copies = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_TEXT)
        }
        val plus = stepButton("+", "One copy more")
        controls.addView(minus, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        controls.addView(copies, LinearLayout.LayoutParams(dp(30f), wrap()))
        controls.addView(plus, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        middle.addView(controls, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()).apply { topMargin = dp(2f) })
        ManyPlan.foundNote(row)?.let { note ->
            middle.addView(TextView(this).apply {
                text = note
                textSize = 12f
                setTextColor(PillSkin.COLOR_TEXT_DIM)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        }
        val result = TextView(this).apply {
            textSize = 13f
            setTextColor(PillSkin.COLOR_GOLD)
            visibility = View.GONE
        }
        middle.addView(result, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap()))
        root.addView(middle, LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(4f) })

        val side = FrameLayout(this)
        val thumb = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Label preview"
        }
        side.addView(thumb, FrameLayout.LayoutParams(dp(92f), wrap(), Gravity.CENTER))
        val note = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(PillSkin.COLOR_TEXT_DIM)
            text = "…"
        }
        side.addView(note, FrameLayout.LayoutParams(dp(92f), wrap(), Gravity.CENTER))
        root.addView(side, LinearLayout.LayoutParams(dp(96f), wrap()).apply { marginStart = dp(6f) })

        val v = RowViews(row, root, toggle, name, kind, minus, copies, plus, thumb, note, result)
        copies.text = row.copies.toString()
        root.setOnClickListener { select(i, scroll = false) }
        toggle.setOnCheckedChangeListener { _, on ->
            row.on = on
            row.edited = true
            select(i, scroll = false)
            dim(v)
            refreshTotal()
        }
        name.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                if (text == row.name) return
                poke()
                row.name = text
                refreshTotal()
                schedulePreview(v, PREVIEW_DEBOUNCE_MS)
            }
        })
        kind.setOnClickListener {
            if (stage != Stage.REVIEW) return@setOnClickListener
            row.opened = !row.opened
            row.edited = true
            kind.text = kindText(row.opened)
            select(i, scroll = false)
            schedulePreview(v, PREVIEW_DEBOUNCE_MS)
        }
        minus.setOnClickListener { step(v, -1) }
        plus.setOnClickListener { step(v, +1) }
        dim(v)
        return v
    }

    private fun step(v: RowViews, by: Int) {
        if (stage != Stage.REVIEW) return
        val next = (v.row.copies + by).coerceIn(1, ManyPlan.MAX_COPIES)
        if (next == v.row.copies) return
        v.row.copies = next
        v.row.edited = true
        v.copies.text = next.toString()
        dim(v)
        refreshTotal()
    }

    private fun dim(v: RowViews) {
        val a = if (v.row.on) 1f else 0.45f
        v.name.alpha = a
        v.kind.alpha = a
        v.copies.alpha = a
        v.thumb.alpha = a
        v.minus.alpha = if (v.row.copies > 1) a else 0.35f
        v.plus.alpha = if (v.row.copies < ManyPlan.MAX_COPIES) a else 0.35f
    }

    private fun kindText(opened: Boolean) = ManyPlan.kindText(opened)

    private fun select(i: Int, scroll: Boolean) {
        if (i !in rowViews.indices) return
        if (selected in rowViews.indices) rowViews[selected].root.background = rowBackground(false)
        selected = i
        val root = rowViews[i].root
        root.background = rowBackground(true)
        boxes?.selected = i
        if (scroll) root.requestRectangleOnScreen(android.graphics.Rect(0, 0, root.width, root.height))
    }

    private fun refreshTotal() {
        val n = ManyPlan.labels(rows)
        printButton?.text = ManyPlan.printButton(n)
        printButton?.alpha = if (n > 0) 1f else 0.45f
    }

    // --- previews: Fridge Labels draws each label; nothing prints ---

    private fun schedulePreview(v: RowViews, delayMs: Long) {
        main.removeCallbacks(v.refresh)
        main.postDelayed(v.refresh, delayMs)
    }

    private fun requestPreview(v: RowViews) {
        if (closed) return
        val gen = ++v.generation
        val spec = ManyPlan.spec(v.row, takenAt, copies = 1)
        if (spec == null) {
            v.thumb.setImageDrawable(null)
            v.note.text = "Needs a name"
            v.note.visibility = View.VISIBLE
            return
        }
        v.note.text = "…"
        v.note.visibility = if (v.thumb.drawable == null) View.VISIBLE else View.GONE
        val app = applicationContext
        try {
            previews.execute {
                val png = FridgeLabels.preview(app, spec)
                val bitmap = png.getOrNull()?.let { bytes ->
                    try {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                }
                val why = png.exceptionOrNull()?.message
                main.post {
                    if (closed || gen != v.generation) return@post
                    if (bitmap != null) {
                        v.thumb.setImageBitmap(bitmap)
                        v.note.visibility = View.GONE
                    } else {
                        v.thumb.setImageDrawable(null)
                        v.note.text = "No preview"
                        v.note.visibility = View.VISIBLE
                        // Say why, when it is Fridge Labels itself that is not ready.
                        if (stage == Stage.REVIEW && (why == FridgeLabels.NOT_INSTALLED || why == FridgeLabels.NOT_ALLOWED)) status?.text = why
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closing.
        }
    }

    // --- 4. printing: unlocked only ---

    private fun printPressed() {
        if (stage == Stage.DONE) return close(null)
        if (stage != Stage.REVIEW || awaitingUnlock) return
        if (ManyPlan.labels(rows) == 0) return
        currentFocus?.clearFocus()
        val km = keyguard
        if (km != null && km.isKeyguardLocked) {
            awaitingUnlock = true
            status?.text = "Unlock to print"
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    awaitingUnlock = false
                    // The keyguard can still read locked for a moment after an unlock: the callback is the word.
                    if (!closed) startPrint(unlocked = true)
                }

                override fun onDismissCancelled() = unlockFailed()
                override fun onDismissError() = unlockFailed()
            })
        } else {
            startPrint()
        }
    }

    private fun unlockFailed() {
        awaitingUnlock = false
        if (closed) return
        if (!visible) return close(null)
        status?.text = STILL_LOCKED
        poke()
    }

    /** [unlocked]: the unlock prompt just said the phone is unlocked, whatever the keyguard reads this moment. */
    private fun startPrint(unlocked: Boolean = false) {
        if (stage != Stage.REVIEW || closed) return
        if (!unlocked && locked) {
            status?.text = STILL_LOCKED
            return
        }
        val specs = ManyPlan.printing(rows).mapNotNull { row -> ManyPlan.spec(row, takenAt)?.let { row to it } }
        if (specs.isEmpty()) return
        stage = Stage.PRINTING
        stopRun = false
        lockInputs(true)
        status?.text = "Checking the printer…"
        printButton?.text = "Printing…"
        printButton?.alpha = 0.45f
        val app = applicationContext
        printing.execute { printRun(app, specs) }
    }

    /** The print run, on its own thread: Fridge Labels' status first, then each label in order. */
    private fun printRun(app: Context, specs: List<Pair<ManyRow, org.json.JSONObject>>) {
        val asked = FridgeLabels.status(app)
        val s = asked.getOrNull()
        val refusal = when {
            s == null -> "Not printed: ${asked.exceptionOrNull()?.message ?: FridgeLabels.NO_ANSWER}"
            !s.paired -> NOT_PAIRED
            else -> ManyPlan.fit(specs.size, s.held, printerOff = s.held > 0)
        }
        if (refusal != null || s == null) {
            main.post { backToReview(refusal ?: FridgeLabels.NO_ANSWER) }
            return
        }
        // Labels Fridge Labels keeps, as the run counts them: those before it and those it got back kept.
        var counted = s.held
        var stillPrinting = 0
        var inFlight = 0
        val outcomes = ArrayList<LabelOutcome>()
        var notSent = 0
        var stopLine: String? = null
        for ((i, pair) in specs.withIndex()) {
            val (row, spec) = pair
            if (stopRun) {
                notSent = specs.size - i
                main.post { specs.drop(i).forEach { line(it.first, ManyPlan.NOT_SENT) } }
                break
            }
            main.post {
                status?.text = "Printing ${i + 1} of ${specs.size}…"
                line(row, "Printing…")
            }
            val outcome = FridgeLabels.print(app, spec)
            outcomes.add(outcome)
            main.post { line(row, ManyPlan.result(outcome)) }
            when (outcome) {
                is LabelOutcome.Held -> counted++
                LabelOutcome.Pending -> stillPrinting++
                else -> {}
            }
            inFlight = ManyPlan.inFlight(outcome, inFlight)
            val rest = specs.size - i - 1
            if (ManyPlan.recheck(outcome, stillPrinting, rest)) {
                // Labels that came back still printing may be kept without the run hearing of it.
                val queue = ManyPlan.queueNow(FridgeLabels.status(app).getOrNull()?.held, counted, stillPrinting, inFlight)
                val stop = ManyPlan.afterOutcome(outcome, rest, queue)
                if (stop != null) {
                    notSent = rest
                    stopLine = stop
                    main.post { specs.drop(i + 1).forEach { line(it.first, ManyPlan.NOT_SENT) } }
                    break
                }
            }
        }
        Log.i(TAG, "run: ${outcomes.size} sent, ${outcomes.count { it.went }} went, $notSent not sent")
        val summary = ManyPlan.summary(outcomes, notSent)
        main.post { finished(if (stopLine != null) "$summary. $stopLine" else summary) }
    }

    private fun line(row: ManyRow, text: String) {
        val v = rowViews.firstOrNull { it.row === row } ?: return
        v.result.text = text
        v.result.visibility = View.VISIBLE
    }

    private fun backToReview(message: String) {
        if (closed) return
        stage = Stage.REVIEW
        lockInputs(false)
        status?.text = message
        refreshTotal()
        poke()
    }

    private fun finished(summary: String) {
        if (closed) return
        stage = Stage.DONE
        status?.text = summary
        printButton?.text = "Done"
        printButton?.alpha = 1f
        poke()
    }

    private fun lockInputs(lock: Boolean) {
        for (v in rowViews) {
            v.toggle.isEnabled = !lock
            v.name.isEnabled = !lock
            v.kind.isEnabled = !lock
            v.minus.isEnabled = !lock
            v.plus.isEnabled = !lock
        }
    }

    // --- leaving ---

    private fun cancelPressed() {
        when (stage) {
            Stage.REVIEW -> if (rows.any { it.edited }) {
                AlertDialog.Builder(this)
                    .setMessage("Throw away these labels? Nothing prints.")
                    .setPositiveButton("Throw away") { _, _ -> close(null) }
                    .setNegativeButton("Keep editing", null)
                    .show()
            } else {
                close(null)
            }
            Stage.PRINTING -> {
                // The label printing now finishes; the rest are not sent.
                stopRun = true
                status?.text = "Stopping after this label…"
            }
            else -> close(null)
        }
    }

    /** Left alone while locked, or done: nothing more prints, and the photo goes. */
    private fun idleOut() {
        if (closed) return
        if (awaitingUnlock || stage == Stage.PRINTING) return poke()
        if (stage == Stage.CAMERA || stage == Stage.DONE || locked) close(null) else poke()
    }

    /**
     * A touch, a key, a new screen: the idle close starts over. The screen is kept on only in
     * the viewfinder and while locked (where the idle close ends it); unlocked, it times out
     * as usual.
     */
    private fun poke() {
        main.removeCallbacks(idle)
        if (closed) return
        if (stage == Stage.CAMERA || locked) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        main.postDelayed(idle, if (stage == Stage.CAMERA) SnapActivity.IDLE_MS else IDLE_MS)
    }

    /**
     * Many picked again while this one is still around (singleTask brings it back, for example
     * after Home from a review): it starts over at the viewfinder, unless labels are printing.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (closed || stage == Stage.PRINTING) return
        findToken++
        awaitingUnlock = false
        rows = emptyList()
        rowViews.clear()
        boxes = null
        printButton = null
        sentImage = null
        photo = null
        showCamera()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) poke()
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (stage == Stage.CAMERA && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.repeatCount == 0) shoot()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        (stage == Stage.CAMERA && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) ||
            super.onKeyUp(keyCode, event)

    override fun onStart() {
        super.onStart()
        visible = true
    }

    /** The screen went off or something else came up while locked: nothing prints, and the photo goes. */
    override fun onStop() {
        super.onStop()
        visible = false
        // Left while unlocked (the screen can go off a while before the phone locks): what is kept stays behind the lock.
        if (!locked) setShowWhenLocked(false)
        if (isChangingConfigurations || awaitingUnlock || stage == Stage.PRINTING) return
        if (stage == Stage.CAMERA || stage == Stage.DONE || locked) close(null)
    }

    override fun onDestroy() {
        if (current === this) current = null
        close(null)
        super.onDestroy()
    }

    /** Ends it, printing nothing more; [message] goes on the line beside the button. */
    private fun close(message: String?) {
        if (!closed) {
            closed = true
            stopRun = true
            findToken++
            main.removeCallbacksAndMessages(null)
            camera?.close()
            camera = null
            work.shutdown()
            previews.shutdownNow()
            // A label already sent finishes; none after it starts.
            printing.shutdown()
            // Not recycled: the crop may still be reading it; dropped, it goes with the activity.
            photo = null
            if (message != null) WhisperAccessibilityService.instance?.manyClosed(message)
        }
        if (!isFinishing) finish()
    }

    // --- small views in Voice Relay's dark and gold ---

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun wrap() = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun match() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    private fun statusView(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        maxLines = 4
        gravity = Gravity.CENTER
        setTextColor(PillSkin.COLOR_TEXT)
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        background = GradientDrawable().apply {
            cornerRadius = dp(18f).toFloat()
            setColor(PillSkin.COLOR_PANEL)
            setStroke(dp(1f), PillSkin.COLOR_GOLD)
        }
    }

    private fun closeButton() = TextView(this).apply {
        text = "✕"
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(PillSkin.COLOR_TEXT)
        contentDescription = "Cancel, print nothing"
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(PillSkin.COLOR_PANEL)
        }
        setOnClickListener { cancelPressed() }
    }

    /** ✕ and a line of text. */
    private fun topBar(text: String): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        bar.addView(closeButton(), LinearLayout.LayoutParams(dp(44f), dp(44f)))
        val line = TextView(this).apply {
            this.text = text
            textSize = 14f
            maxLines = 3
            setTextColor(PillSkin.COLOR_TEXT)
            setPadding(dp(12f), 0, 0, 0)
        }
        status = line
        bar.addView(line, LinearLayout.LayoutParams(0, wrap(), 1f))
        return bar
    }

    private fun goldButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setTextColor(PillSkin.COLOR_ON_GOLD)
        setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
        background = GradientDrawable().apply {
            cornerRadius = dp(22f).toFloat()
            setColor(PillSkin.COLOR_GOLD)
        }
        setOnClickListener { onClick() }
    }

    private fun plainButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setTextColor(PillSkin.COLOR_TEXT)
        setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        background = GradientDrawable().apply {
            cornerRadius = dp(22f).toFloat()
            setColor(PillSkin.COLOR_PANEL)
            setStroke(dp(1f), PillSkin.COLOR_EDGE)
        }
        setOnClickListener { onClick() }
    }

    private fun chip(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(PillSkin.COLOR_GOLD)
        setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
        contentDescription = ManyPlan.KIND_SPOKEN
        background = GradientDrawable().apply {
            cornerRadius = dp(12f).toFloat()
            setStroke(dp(1f), PillSkin.COLOR_GOLD)
        }
    }

    private fun stepButton(text: String, spoken: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(PillSkin.COLOR_TEXT)
        contentDescription = spoken
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(PillSkin.COLOR_PANEL)
            setStroke(dp(1f), PillSkin.COLOR_EDGE)
        }
    }

    private fun rowBackground(on: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(14f).toFloat()
        setColor(PillSkin.COLOR_PANEL)
        setStroke(dp(if (on) 2f else 1f), if (on) PillSkin.COLOR_GOLD else PillSkin.COLOR_EDGE)
    }

    /** No text menu at all: nothing that leads out of the app (share, search, assist), and no way into the clipboard. */
    private object NoMenu : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = false
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = false
        override fun onDestroyActionMode(mode: ActionMode) {}
    }

    companion object {
        /** The one Many there is, if any. Main thread only. */
        private var current: ManyActivity? = null

        /**
         * Many was picked on the lock screen: one left behind it could not come up there, so it
         * goes and a new one opens. One still printing is kept, and may show how that goes.
         */
        fun makeWayOverLock() {
            val left = current ?: return
            if (left.stage == Stage.PRINTING) left.setShowWhenLocked(true) else left.close(null)
        }

        private const val TAG = "SnapMany"
        const val HINT_CAMERA = "Get everything to label in the picture, then tap the circle"
        const val HINT_CROP = "Drag the box's corners around what to label; the rest is left out"
        const val HINT_DRAW = "Draw around what to label; the rest is left out. Draw again to redo it"
        const val DRAW_FIRST = "Draw around what to label first, or tap Box"
        const val DRAW_BIGGER = "Draw all the way around what to label, a bit bigger"
        const val FINDING = "Finding items…"
        const val PHOTO_FAILED = "That photo did not come out. Try again"
        const val BUTTON_OFF = "Voice Relay's button is off. Nothing printed"
        const val STILL_LOCKED = "Still locked. Nothing printed"
        const val NOT_PAIRED = "No printer is paired: open Fridge Labels and tap Pair"
        /** Left alone this long while locked, outside the viewfinder, it closes. */
        const val IDLE_MS = 3 * 60_000L
        private const val PREVIEW_DEBOUNCE_MS = 600L

        fun intent(context: Context): Intent = Intent(context, ManyActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/**
 * Snap many's photo with the crop rectangle over it: corners to drag, the inside to move, the
 * rest dimmed. [onChange] null shows it without taking touches. The math is [CropRect]'s.
 */
@SuppressLint("ViewConstructor")
class CropView(context: Context, private val bitmap: Bitmap, start: CropRect, private val onChange: ((CropRect) -> Unit)?) : View(context) {
    private val dp = context.resources.displayMetrics.density
    private var rect = start
    private var part = CropRect.Part.NONE
    private var lastX = 0f
    private var lastY = 0f
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dp
        color = PillSkin.COLOR_GOLD
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * dp
        strokeCap = Paint.Cap.ROUND
        color = PillSkin.COLOR_GOLD
    }
    private val image = RectF()
    private val box = RectF()

    private fun frame() = FitFrame.of(bitmap.width, bitmap.height, width.toFloat(), height.toFloat())

    override fun onDraw(canvas: Canvas) {
        if (bitmap.isRecycled) return
        val f = frame()
        image.set(f.left, f.top, f.left + f.width, f.top + f.height)
        canvas.drawBitmap(bitmap, null, image, null)
        box.set(f.toViewX(rect.left), f.toViewY(rect.top), f.toViewX(rect.right), f.toViewY(rect.bottom))
        canvas.drawRect(image.left, image.top, image.right, box.top, shade)
        canvas.drawRect(image.left, box.bottom, image.right, image.bottom, shade)
        canvas.drawRect(image.left, box.top, box.left, box.bottom, shade)
        canvas.drawRect(box.right, box.top, image.right, box.bottom, shade)
        canvas.drawRect(box, edge)
        val l = 18f * dp
        corner(canvas, box.left, box.top, 1f, 1f, l)
        corner(canvas, box.right, box.top, -1f, 1f, l)
        corner(canvas, box.left, box.bottom, 1f, -1f, l)
        corner(canvas, box.right, box.bottom, -1f, -1f, l)
    }

    private fun corner(canvas: Canvas, x: Float, y: Float, sx: Float, sy: Float, l: Float) {
        canvas.drawLine(x, y, x + sx * l, y, handle)
        canvas.drawLine(x, y, x, y + sy * l, handle)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val listener = onChange ?: return false
        val f = frame()
        if (f.width <= 0f || f.height <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                part = rect.hit(f.toImageX(event.x), f.toImageY(event.y), SLOP_DP * dp / f.width, SLOP_DP * dp / f.height)
                lastX = event.x
                lastY = event.y
                if (part != CropRect.Part.NONE) parent?.requestDisallowInterceptTouchEvent(true)
                return part != CropRect.Part.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (part == CropRect.Part.NONE) return false
                val dx = (event.x - lastX) / f.width
                val dy = (event.y - lastY) / f.height
                lastX = event.x
                lastY = event.y
                rect = rect.dragged(part, dx, dy, MIN_DP * dp / f.width, MIN_DP * dp / f.height)
                listener(rect)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> part = CropRect.Part.NONE
        }
        return true
    }

    private companion object {
        /** How far from a corner a finger still takes hold of it. */
        const val SLOP_DP = 32f
        /** The smallest the crop gets, on screen. */
        const val MIN_DP = 56f
    }
}

/**
 * The cropped photo as it went to Claude, with each item's box and number; the [selected] one
 * in gold. A tap on a box picks its row ([onPick]).
 */
@SuppressLint("ViewConstructor")
class BoxesView(context: Context, private val bitmap: Bitmap, private val boxes: List<ManyNamer.Box?>, private val onPick: (Int) -> Unit) : View(context) {
    private val dp = context.resources.displayMetrics.density
    var selected = -1
        set(value) {
            field = value
            invalidate()
        }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tag = Paint(Paint.ANTI_ALIAS_FLAG)
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, context.resources.displayMetrics)
        isFakeBoldText = true
    }
    private val image = RectF()
    private val r = RectF()
    private var downX = 0f
    private var downY = 0f

    private fun frame() = FitFrame.of(bitmap.width, bitmap.height, width.toFloat(), height.toFloat())

    override fun onDraw(canvas: Canvas) {
        if (bitmap.isRecycled) return
        val f = frame()
        image.set(f.left, f.top, f.left + f.width, f.top + f.height)
        canvas.drawBitmap(bitmap, null, image, null)
        // The picked one last, so it is on top.
        val order = boxes.indices.sortedBy { if (it == selected) 1 else 0 }
        for (i in order) {
            val b = boxes[i] ?: continue
            val on = i == selected
            r.set(f.toViewX(b.left), f.toViewY(b.top), f.toViewX(b.right), f.toViewY(b.bottom))
            line.strokeWidth = (if (on) 3f else 1.5f) * dp
            line.color = if (on) PillSkin.COLOR_GOLD else 0xCCFFFFFF.toInt()
            canvas.drawRect(r, line)
            val s = 18f * dp
            tag.color = if (on) PillSkin.COLOR_GOLD else 0xE61C1C1E.toInt()
            canvas.drawRoundRect(r.left, r.top, r.left + s, r.top + s, 4f * dp, 4f * dp, tag)
            number.color = if (on) PillSkin.COLOR_ON_GOLD else 0xFFFFFFFF.toInt()
            canvas.drawText((i + 1).toString(), r.left + s / 2f, r.top + s / 2f - (number.descent() + number.ascent()) / 2f, number)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_UP -> {
                if (abs(event.x - downX) + abs(event.y - downY) > 12f * dp) return true
                val f = frame()
                val fx = f.toImageX(event.x)
                val fy = f.toImageY(event.y)
                // The smallest box under the finger: a jar inside the box around a whole shelf.
                val hit = boxes.indices.filter { boxes[it]?.contains(fx, fy) == true }.minByOrNull { boxes[it]!!.area }
                if (hit != null) onPick(hit)
            }
        }
        return true
    }
}
