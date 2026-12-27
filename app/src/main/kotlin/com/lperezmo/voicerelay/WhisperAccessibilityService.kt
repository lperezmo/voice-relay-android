package com.lperezmo.voicerelay

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.os.SystemClock
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.lperezmo.voicerelay.DictationMachine.Fb
import com.lperezmo.voicerelay.DictationMachine.State
import com.lperezmo.voicerelay.glyph.Actions
import com.lperezmo.voicerelay.glyph.LockedCanvas
import kotlin.math.abs

/**
 * Hosts the floating dictation button. The dictation itself (idle, recording,
 * working, retry) is [DictationMachine]; this service gives it the microphone,
 * the network, the text field and the button through [DictationMachine.Effects].
 * The recording kept for a retry lives in [PendingRecording].
 *
 * The overlay is a TYPE_ACCESSIBILITY_OVERLAY window. The service follows which
 * text field is focused, and reads a field's text only to insert, fix or undo
 * (see [TextInjector]).
 */
class WhisperAccessibilityService : AccessibilityService() {

    companion object {
        var instance: WhisperAccessibilityService? = null
        private const val TAG = "VoiceRelay"
        /** Snap's naming waits this long at most: past it the label is better not printed than late. */
        private val DISH_HTTP = OpenAiClient.sharedHttp.newBuilder()
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        /** Many's listing: a bigger photo and a longer answer than Snap's, but still not forever. */
        private val MANY_HTTP = OpenAiClient.sharedHttp.newBuilder()
            .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        private const val BTN_DP = 44
        private const val MARGIN_DP = 8
        private const val TAP_THRESHOLD_DP = 10
        private const val RING_DP = 56
        /** How far above the middle the button starts. The right edge at mid-height is
         *  where chat apps put their send and voice buttons (an empty Claude chat centres
         *  its composer there), so the whole stack, the pill under the button included,
         *  has to end well above the middle. */
        private const val BUTTON_LIFT_DP = 200
        private const val FB_RADIUS_DP = 16f
        private const val FB_CHIP_RADIUS_DP = 18f
        private const val BADGE_DP = 20

        /** How faded the button and pills are while dimmed when idle. */
        private const val DIM_ALPHA = 0.45f
        private const val DIM_FADE_MS = 600L
        private const val WAKE_FADE_MS = 120L
        /** How long the button and pills have been invisible before a screenshot is taken: a few frames. */
        private const val SHOT_HIDE_MS = 150L
        /** A screenshot that has not come back by now is given up on, and the button and pills return. */
        private const val SHOT_GIVE_UP_MS = 4000L
        /** While something keeps the cluster awake, how often dimming is looked at again. */
        private const val DIM_RECHECK_MS = 1000L
        /** How often, at most, a touch asks the paired computers whether they are on. */
        private const val PROBE_EVERY_MS = 20_000L
        /** While the lock screen is up, how often it is looked at again. */
        private const val LOCK_RECHECK_MS = 1000L
        /** A touch this recent keeps the cluster open at unlock: longer than a double tap takes. */
        private const val UNLOCK_GRACE_MS = 1500L
        /** A finger seen down on a pill longer ago than this is taken to have lifted unseen. */
        private const val FINGER_STALE_MS = 10_000L
        private const val COLOR_FEEDBACK_BG = 0xEE1C1C1E.toInt()
        private const val COLOR_CONFIRM_BG = 0xEE991B1B.toInt()
    }

    /** The on-disk copy of the recording waiting for a retry, and of the recording being uploaded. */
    private lateinit var pending: PendingRecording

    private lateinit var settings: AppSettings
    private lateinit var secrets: SecretStore
    private val recentWriter = java.util.concurrent.Executors.newSingleThreadExecutor()
    private lateinit var injector: TextInjector
    private lateinit var usage: UsageStore

    private val machine = DictationMachine(DictationEffects(), ViewConfiguration.getDoubleTapTimeout().toLong())

    /**
     * Unlock resets the locked-recording count and Glyph's locked-print count; locking
     * mid-dictation caps the running recording. Each also looks again at whether the cluster
     * is held out for the lock screen ([Tuck.heldOut]).
     */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> {
                    machine.onUnlock()
                    val ranOut = printGate.shotsLeft() == 0
                    LockedCanvas.shared.onUnlock()
                    // An open viewfinder that ran out lights its shutter again.
                    if (ranOut) SnapActivity.sink?.invoke(SnapActivity.HINT)
                    unlockSeen = true
                }
                Intent.ACTION_SCREEN_OFF -> {
                    machine.onScreenOff()
                    pills.hidePopups()
                    if (::printPill.isInitialized) printPill.hideTrack()
                    if (::stuffPill.isInitialized) stuffPill.hideTrack()
                    unlockSeen = false
                    lookForFridgeLabels()
                    lookForStuffApp()
                }
            }
            refreshDim()
        }
    }

    private var overlayView: FrameLayout? = null
    /** What the ring around the button shows; [button] draws it. */
    private val ring = ButtonRing()
    private var button: ButtonRingView? = null
    private var retryBadge: ImageView? = null
    /** The rotate dot holds the screen ([refreshLock]). */
    private var lockBadge: RotateLockView? = null
    private var feedbackView: TextView? = null
    private lateinit var arrowPad: ArrowPad
    /** The volume and Glyph pills that ride with the button ([FloatingPills]). */
    private lateinit var pills: FloatingPills
    /** The tab on the screen edge for tuck away, and the handle beside the open button ([Tuck]). */
    private lateinit var edge: EdgeTab
    /** The grip beside the open rail that shoves it back into its edge ([Grip]). */
    private lateinit var grip: Grip
    private lateinit var settingsPill: SettingsPill
    /** The Screenshot pill under the Settings pill ([ScreenshotPill]), and what saves its pictures. */
    private lateinit var screenshotPill: ScreenshotPill
    private val screenshots = ScreenshotSaver(this)
    private lateinit var targetPill: TargetPill
    /** The Print pill: under the Glyph pill on the lock screen, under the Screenshot pill once unlocked ([PrintPill]). */
    private lateinit var printPill: PrintPill
    /** The Stuff pill, right under the Print pill, locked or not: a V on its track opens Where Is My Stuff's camera, or the app ([StuffPill]). */
    private lateinit var stuffPill: StuffPill
    /** The Print pill's prints, one at a time, and while locked counted with Glyph's locked prints. */
    private val printGate = PrintGate(LockedCanvas.shared)
    /** The Print pill's own prints, apart from Glyph's (FridgeLabels.worker), so they never wait behind those; and Snap's naming. */
    private val printWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** Many's Claude calls, apart from Snap's so a long one never holds up a Snap label. */
    private val manyWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /**
     * Set by an unlock and cleared once the keyguard reads unlocked or the screen goes off.
     * The keyguard can still read locked for a moment after an unlock, and the Print pill
     * must not print then ([PrintPill.lock]).
     */
    private var unlockSeen = false
    /** Whether Fridge Labels is installed, looked up at start, as the screen goes off and when the setting changes. */
    private var fridgeLabels = false
    /** Whether Where Is My Stuff is installed, looked up when Fridge Labels is. */
    private var stuffApp = false
    /** The paired computers, read when the service starts and whenever they or the target change ([refreshTarget]). */
    private var computers: List<Computer> = emptyList()
    /** The paired computers that answered the last look ([probeComputers]), by fingerprint. */
    private var reachable: Set<String> = emptySet()
    private var probing = false
    private var probedAt = 0L
    private var targetPillShown = false
    /** The Say stop on the timer track: the "hey timer" request without the phrase. Made the first time it is picked. */
    private var sayFlow: TimerVoiceFlow? = null
    /** The microphone in a timer's row ([TimerRenameVoice]). */
    private lateinit var renameVoice: TimerRenameVoice

    /** True while the dictate button records. */
    val dictating: Boolean get() = machine.state == State.RECORDING
    private var undoArrowDrawable: Drawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var feedbackLayoutParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    /** Glyph's "Flip the screen" and "Rotation back to auto" ([RotateForcer]). */
    val rotation = RotateForcer(this, handler)
    private val hideFeedback = Runnable {
        feedbackLayoutParams?.let { setFeedbackTouchable(it, false) }
        feedbackView?.setOnClickListener(null)
        feedbackView?.isClickable = false
        feedbackView?.animate()?.alpha(0f)?.setDuration(180)?.withEndAction {
            feedbackView?.visibility = View.GONE
        }?.start()
    }

    private val dp get() = resources.displayMetrics.density
    private val screenW get() = resources.displayMetrics.widthPixels
    private val screenH get() = resources.displayMetrics.heightPixels

    override fun onServiceConnected() {
        instance = this
        settings = AppSettings(this)
        secrets = SecretStore(this)
        injector = TextInjector(this)
        arrowPad = ArrowPad(this, settings, injector, handler) { text, ms -> showFeedback(text, ms) }
        usage = UsageStore(this)
        pending = PendingRecording(java.io.File(filesDir, "pending"))
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        edge = EdgeTab(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            drawnAbove = { pills.drawnAbove() },
            slide = { railDx() },
            onOpen = { setTucked(false) },
            onDrawerStart = { drawerStart() },
            onDrawer = { rawX -> drawerTo(rawX) },
            onDrawerEnd = { velocity -> slideEnd(velocity) },
            onHide = { tuckNow() },
            onTapHint = { showFeedback("Pull the tab inward to open", 2000) },
            onSlide = { dy -> slideTab(dy) },
            onSlideEnd = { tabSlideFrom = null; saveBubblePosition() },
        )
        grip = Grip(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            timerShown = { gripPastTimer() },
            onShoveStart = { shoveStart() },
            onShove = { dx -> shoveTo(dx) },
            onShoveEnd = { velocity -> slideEnd(velocity) },
            onTap = { tuckNow() },
        )
        pills = FloatingPills(
            this, settings, VolumeController(this).apply { resumeDndTimer() },
            // Android forgets alarms over a reboot or an update; this sets the timers' again.
            TimerController.get(this).apply { resume() }, handler,
            ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            buttonsHidden = { buttonsHidden || tucked },
            onPillAdded = { settleBubble(); raiseBubble(); refreshDim() },
            onFridgeLabelsChanged = { refreshPrintPill() },
            onStuffAppChanged = { refreshStuffPill() },
            showFeedback = { text, ms -> showFeedback(text, ms) },
            onTimers = { next, done ->
                ring.timers(next, done, SystemClock.uptimeMillis())
                button?.refresh()
                refreshDim()
            },
            onActivity = { touched() },
            openAiKeySet = { secrets.getApiKey().isNotBlank() },
            onRenameVoice = { id -> renameVoice.tap(id) },
            rotation = rotation,
            onSayTimer = { sayTimer() },
            onFinger = { down -> fingerOnPill(down) },
            slide = { railDx() },
        )
        rotation.addListener { refreshLock() }
        settingsPill = SettingsPill(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            linkTop = { linkTop(0) },
            onTap = { openSettings() },
            onLockChanged = { refreshDim() },
        )
        screenshotPill = ScreenshotPill(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            linkTop = { linkTop(if (settings.settingsPillEnabled) 1 else 0) },
            stops = {
                ScreenshotStops.available(
                    tidyFiles = screenshots.offers(ScreenshotStop.PC),
                    phoneRelay = screenshots.offers(ScreenshotStop.CLAUDE),
                )
            },
            onOpen = { screenshotTrackOpening() },
            onPick = { stop -> screenshotPicked(stop) },
            onTrackChanged = {
                showPrintPill()
                showStuffPill()
                showTargetPill()
            },
            onActivity = { touched() },
            showFeedback = { text, ms -> showFeedback(text, ms) },
        )
        targetPill = TargetPill(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            linkTop = { linkTop((if (settings.settingsPillEnabled) 1 else 0) + (if (settings.screenshotPillEnabled) 1 else 0) + (if (printPillOn()) 1 else 0) + (if (stuffPillOn()) 1 else 0)) },
            options = { Computers.options(computers, reachable, settings.typeOn).map { TargetOption(it) } },
            current = { settings.typeOn },
            onOpen = {
                pills.hidePopups()
                if (::printPill.isInitialized) printPill.hideTrack()
                if (::stuffPill.isInitialized) stuffPill.hideTrack()
                probeComputers(force = true)
            },
            onPick = { option -> pickTarget(option) },
            onActivity = { touched() },
            showFeedback = { text, ms -> showFeedback(text, ms) },
        )
        lookForFridgeLabels()
        printPill = PrintPill(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            drawnBelow = { pills.drawnBelow() },
            linkTop = { linkTop((if (settings.settingsPillEnabled) 1 else 0) + (if (settings.screenshotPillEnabled) 1 else 0)) },
            stops = { printStops() },
            onOpen = { printOpening() },
            onPick = { stop -> printPicked(stop) },
            onTrackChanged = {
                showStuffPill()
                showTargetPill()
            },
            onActivity = { touched() },
            showFeedback = { text, ms -> showFeedback(text, ms) },
        )
        lookForStuffApp()
        stuffPill = StuffPill(
            this, ringDp = RING_DP, buttonDp = BTN_DP, marginDp = MARGIN_DP,
            bubble = { layoutParams },
            slide = { railDx() },
            drawnBelow = { pills.drawnBelow() },
            printShown = { printPillOn() },
            linkTop = { linkTop((if (settings.settingsPillEnabled) 1 else 0) + (if (settings.screenshotPillEnabled) 1 else 0) + (if (printPillOn()) 1 else 0)) },
            stops = { stuffStops() },
            onOpen = { stuffOpening() },
            onPick = { stop -> stuffPicked(stop) },
            onTrackChanged = { showTargetPill() },
            onActivity = { touched() },
            showFeedback = { text, ms -> showFeedback(text, ms) },
        )
        renameVoice = TimerRenameVoice(
            this, settings, handler,
            openAiKey = { secrets.getApiKey() },
            dictating = { dictating },
            showFeedback = { text, ms -> showFeedback(text, ms) },
            onStage = { stage -> onTimerVoice(stage) },
            onDone = { onTimerVoiceDone() },
        )
        showOverlay()
        machine.restorePending()
        refreshJoystick()
        refreshVolumePill()
        refreshGlyphPill()
        refreshTimerPill()
        refreshRotateDot()
        ButtonsTileService.requestUpdate(this)
        pills.start()
        settingsPill.start()
        refreshTarget()
        // If a crash or an update left the arrows keyboard selected, undo that now.
        arrowPad.restorePreviousKeyboard()
        // Android rebinds this service after a reboot or an app update, which is the
        // one moment the wake word can come back without you opening the app. If
        // Android refuses the start, a notification offers to turn it back on.
        if (settings.anyWakeEnabled && !WakeWordService.running) {
            WakeWordService.start(this, "accessibility service connected")
        }
    }

    // --- Hide all buttons (screen recording) ---

    /**
     * True while every floating button is hidden, from the Quick Settings tile or a
     * Tasker intent. Not saved: a restart of the service brings the buttons back.
     */
    var buttonsHidden = false
        private set

    private val voicePress = ClaudeVoicePress.forService(this, handler, { buttonsHidden }, ::setButtonsHidden)

    /** After the wake word opens Claude on a new chat: presses its voice control ([ClaudeVoicePress]). */
    fun tapClaudeVoiceMode() = voicePress.start()

    /** Hides or shows the bubble and every pill at once. A running recording is finished first. */
    fun setButtonsHidden(hide: Boolean) {
        if (hide == buttonsHidden) return
        if (hide) machine.finishRecording()
        buttonsHidden = hide
        if (hide) {
            // The tab or the handle goes too; shown again, a tucked cluster comes back tucked.
            handler.removeCallbacks(checkTuck)
            stopSlide()
            edge.hide()
            grip.hide()
            settingsPill.hide()
            screenshotPill.hide()
            targetPill.hide()
            printPill.hide()
            stuffPill.hide()
            handler.removeCallbacks(hideFeedback)
            feedbackView?.visibility = View.GONE
            pills.hidePopups()
            arrowPad.hide()
            pills.hide()
            overlayView?.visibility = View.GONE
            // Hidden under a finger, the button may never see it lift.
            ring.pressed(false, SystemClock.uptimeMillis())
        } else {
            if (!tucked) {
                ring.touched(SystemClock.uptimeMillis())
                overlayView?.visibility = View.VISIBLE
            }
            refreshJoystick()
            refreshVolumePill()
            refreshGlyphPill()
            refreshTimerPill()
            refreshRotateDot()
            refreshDim()
        }
        Log.i(TAG, if (hide) "Buttons: hidden" else "Buttons: shown")
        ButtonsTileService.requestUpdate(this)
    }

    // --- Arrow joystick ---

    /** Shows or hides the arrow pad to match the setting. Safe to call at any time. */
    fun refreshJoystick() = arrowPad.refresh(buttonsHidden)

    // --- Volume and Glyph pills ---

    /** Shows or hides the volume pill to match the setting. Safe to call at any time. */
    fun refreshVolumePill() = pills.refreshVolume()

    /** The brightness pill was switched on or off: the button settles with the room the stack needs now. */
    fun refreshBrightnessPill() {
        pills.refreshVolume()
        settleBubble()
    }

    /** Shows the Glyph pill when the setting is on and Glyph is installed, else hides it. Safe to call at any time. */
    fun refreshGlyphPill() {
        pills.refreshGlyph()
        // The Settings pill sits under the Glyph pill: it moves up or down with it.
        if (::settingsPill.isInitialized) layoutParams?.let { settingsPill.place(it) }
        if (::screenshotPill.isInitialized) layoutParams?.let { screenshotPill.place(it) }
        if (::targetPill.isInitialized) layoutParams?.let { targetPill.place(it) }
        // The Print pill sits under it too. A Glyph pill added again raises the
        // Print pill back over it through onPillAdded.
        if (::printPill.isInitialized) layoutParams?.let { printPill.place(it) }
        if (::stuffPill.isInitialized) layoutParams?.let { stuffPill.place(it) }
    }

    /**
     * Shows or hides the timer pill to match the setting, or moves it after its position
     * setting changed; the button then settles with the room the pills need now.
     */
    fun refreshTimerPill() {
        pills.refreshTimer()
        settleBubble()
    }

    /** Shows or hides the rotate dot to match the setting; the button then settles with the room it needs. */
    fun refreshRotateDot() {
        pills.refreshRotateDot()
        settleBubble()
        refreshLock()
    }

    /**
     * The small amber lock on the button's outer top corner while the screen is held, from the
     * rotate dot or a Glyph shape. Shown only with the rotate dot on, which is where it is undone.
     */
    private fun refreshLock() {
        val lock = lockBadge ?: return
        val params = layoutParams ?: return
        val on = ::settings.isInitialized && settings.rotateDotEnabled && rotation.held != null
        lock.visibility = if (on) View.VISIBLE else View.GONE
        val onRight = params.x + (RING_DP * dp).toInt() / 2 > screenW / 2
        val lp = lock.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
        if (lp.gravity != gravity) {
            lp.gravity = gravity
            lock.layoutParams = lp
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::injector.isInitialized) return
        injector.onEvent(event)
        // Tapping into a text field means typing, so hand the keyboard back at
        // once instead of waiting for the idle timer.
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED &&
            event.source?.isEditable == true && !arrowPad.pinnedArrows
        ) arrowPad.restorePreviousKeyboard()
    }
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        destroyed = true
        recentWriter.shutdown() // what is queued still runs
        printWorker.shutdown()
        manyWorker.shutdown()
        try { unregisterReceiver(screenReceiver) } catch (_: IllegalArgumentException) {}
        pills.stop()
        renameVoice.cancel()
        sayFlow?.shutdown()
        sayFlow = null
        handler.removeCallbacks(checkTuck)
        handler.removeCallbacks(recheckLock)
        // Settled first: a finger still on the grip or the tab would otherwise start a new slide as its view goes.
        stopSlide()
        edge.hide()
        grip.hide()
        if (::settingsPill.isInitialized) settingsPill.stop()
        handler.removeCallbacks(shoot)
        handler.removeCallbacks(giveUpShot)
        if (::screenshotPill.isInitialized) screenshotPill.hide()
        if (::targetPill.isInitialized) targetPill.hide()
        if (::printPill.isInitialized) printPill.hide()
        if (::stuffPill.isInitialized) stuffPill.hide()
        // A recording in progress is kept for a retry instead of thrown away.
        machine.destroy()
        voicePress.cancel()
        arrowPad.destroy()
        pills.hide()
        removeOverlay()
        rotation.release()
        handler.removeCallbacks(checkDim)
        ButtonsTileService.requestUpdate(this)
        super.onDestroy()
    }

    // --- Dictation ---

    /** What [DictationMachine] does to the phone: microphone, network, text field and button. */
    private inner class DictationEffects : DictationMachine.Effects {
        override fun apiKey() = secrets.getApiKey()
        override fun isLocked() = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        override fun liveTranscriptionEnabled() = settings.liveTranscription

        override fun startLiveSession(apiKey: String): DictationMachine.LiveSession {
            val session = LiveTranscription(
                apiKey, settings.liveModel, settings.vocabulary, settings.languages,
                log = { Log.i(TAG, it) },
            ).also { it.start() }
            return object : DictationMachine.LiveSession {
                override var onDelta: ((String) -> Unit)?
                    get() = session.onDelta
                    set(value) { session.onDelta = value }
                override fun append(chunk: ByteArray, length: Int) = session.append(chunk, length)
                override fun finish() = session.finish()
                override fun cancel() = session.cancel()
            }
        }

        override fun newMic(
            maxSeconds: Int,
            onLimit: () -> Unit,
            onChunk: ((ByteArray, Int) -> Unit)?,
            onError: () -> Unit,
        ): DictationMachine.Mic {
            val rec = Recorder(maxSeconds, onLimit = onLimit, onChunk = onChunk, onError = onError)
            return object : DictationMachine.Mic {
                override fun start() = rec.start()
                override fun stop() = rec.stop()
                override val elapsedSeconds get() = rec.elapsedSeconds
                override val maxSeconds get() = rec.maxSeconds
                override fun capAt(seconds: Int) = rec.capAt(seconds)
            }
        }

        override fun prewarm(apiKey: String) = OpenAiClient(apiKey).prewarm()

        override fun encode(pcm: ByteArray, seconds: Double): OpenAiClient.Audio =
            AacEncoder.encode(pcm, Recorder.SAMPLE_RATE, cacheDir)?.let { OpenAiClient.Audio.m4a(it, seconds) }
                ?: OpenAiClient.Audio.wav(WavWriter.encode(pcm), seconds)

        override fun savePending(audio: OpenAiClient.Audio, locked: Boolean) = pending.save(audio, locked)
        override fun loadPending() = pending.load()
        override fun pendingLocked() = pending.locked()
        override fun clearPending() = pending.clear()

        override fun standardTranscriber(apiKey: String): DictationPipeline.Transcriber {
            val client = OpenAiClient(apiKey)
            val vocabulary = settings.vocabulary
            val languages = settings.languages
            val model = settings.transcriptionModel
            return DictationPipeline.Transcriber { audio ->
                client.transcribe(audio, model, vocabulary, languages).also {
                    // A clean response is billed even when it heard no speech.
                    if (it.error == null) usage.recordTranscription(model, audio.seconds)
                }
            }
        }

        override fun recordLiveUsage(seconds: Double) = usage.recordTranscription(settings.liveModel, seconds)

        override fun dictationCleaner() =
            if (settings.cleanupEnabled) TextService(settings, secrets, usage).cleaner(settings.cleanupPrompt) else null

        override fun grammarFix(): DictationMachine.GrammarFix {
            val service = TextService(settings, secrets, usage)
            return object : DictationMachine.GrammarFix {
                override fun missingKey() = service.missingKey()
                override fun cleaner() = service.cleaner(settings.fixPrompt)
            }
        }

        override fun rememberFocus() {
            // Dictation can't type into the rename card's field, so close it: the text goes to the app the user sees.
            pills.hideRenameCard()
            injector.rememberFocus()
        }
        override fun forgetSnapshot() = injector.forgetSnapshot()

        override fun beginDraft(): DictationMachine.Draft? {
            val draft = injector.beginDraft() ?: return null
            return object : DictationMachine.Draft {
                override val typed get() = draft.typed
                override fun update(text: String) = draft.update(text)
                override fun finish(text: String) = draft.finish(text)
            }
        }

        override fun readFixTarget(): DictationMachine.FixTarget? {
            val range = injector.readFocusedRange() ?: return null
            return object : DictationMachine.FixTarget {
                override val text get() = range.target
                override fun replace(replacement: String) = injector.replace(range, replacement)
            }
        }

        override suspend fun inject(text: String) = injector.inject(text)
        override fun copyToClipboard(text: String) = injector.copyToClipboard(text)
        override fun targetIsPassword() = injector.targetIsPassword()
        override fun remember(text: String, locked: Boolean) {
            if (!settings.keepRecent) return
            val entry = Dictation(text, System.currentTimeMillis(), locked)
            // Off the main thread (a Keystore write), one at a time so two dictations keep their order.
            // The store reads the switch again under its lock, in case it was turned off meanwhile.
            recentWriter.execute {
                try {
                    RecentStore(secrets, settings).add(entry)
                } catch (e: Exception) {
                    Log.w(TAG, "Recent dictation not kept: ${e.javaClass.simpleName}")
                }
            }
        }
        override fun computer(): DictationMachine.ComputerTarget? {
            val computer = Computers.target(computers, settings.typeOn) ?: return null
            return object : DictationMachine.ComputerTarget {
                override val name get() = computer.name
                override fun type(text: String) = ComputerClient(computer).type(text).also { error ->
                    // It did not take the text: look again, so the pill stops offering it if it is off.
                    if (error != null) handler.post { probeComputers(force = true) }
                }
            }
        }
        override val canUndo get() = injector.canUndo
        override fun undo() = injector.undo()

        override fun showState(state: DictationMachine.State) = this@WhisperAccessibilityService.showState(state)
        override fun showFeedback(text: String, durationMs: Long, style: Fb, onClick: (() -> Unit)?) =
            this@WhisperAccessibilityService.showFeedback(text, durationMs, style, onClick)
        override fun delivered() {
            ring.delivered(SystemClock.uptimeMillis())
            button?.refresh()
            refreshDim()
        }
        override fun haptic() {
            overlayView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        override fun post(block: Runnable) {
            handler.post(block)
        }
        override fun postDelayed(block: Runnable, delayMs: Long) {
            handler.postDelayed(block, delayMs)
        }
        override fun removeCallbacks(block: Runnable) = handler.removeCallbacks(block)
        override fun hasCallbacks(block: Runnable) = handler.hasCallbacks(block)

        override fun logInfo(message: String) {
            Log.i(TAG, message)
        }
        override fun logWarn(message: String) {
            Log.w(TAG, message)
        }
        override fun logError(message: String) {
            Log.e(TAG, message)
        }
    }

    /** Draws [state] on the button: the ring shows it ([ButtonRing]), the badge marks a retry. */
    private fun showState(new: DictationMachine.State) {
        ring.dictation(
            when (new) {
                State.IDLE -> ButtonRing.Dictation.IDLE
                State.RECORDING -> ButtonRing.Dictation.RECORDING
                State.WORKING -> ButtonRing.Dictation.WORKING
                State.RETRY -> ButtonRing.Dictation.FAILED
            },
            SystemClock.uptimeMillis(),
        )
        button?.refresh()
        retryBadge?.visibility = if (new == State.RETRY) View.VISIBLE else View.GONE
        button?.contentDescription = when (new) {
            State.RETRY -> "Retry transcription"
            State.RECORDING -> "Dictating. Tap to stop."
            State.WORKING -> "Transcribing"
            State.IDLE -> "Dictate"
        }
        refreshDim()
    }

    // --- The ring: wake words and "hey timer" ---

    /** A wake word was heard: the ring shows which one. Main thread. */
    fun onWake(timer: Boolean) {
        ring.wake(timer, SystemClock.uptimeMillis())
        button?.refresh()
        refreshDim()
    }

    /** A step of a "hey timer" request: listening, transcribing, thinking, speaking. Main thread. */
    fun onTimerVoice(stage: ButtonRing.Voice) {
        ring.voice(stage, SystemClock.uptimeMillis())
        button?.refresh()
        refreshDim()
    }

    /** "hey timer" stopped a ringing timer. Main thread. */
    fun onTimerStoppedByVoice() {
        ring.stoppedByVoice(SystemClock.uptimeMillis())
        button?.refresh()
        refreshDim()
    }

    /** The "hey timer" request is over. Main thread. */
    fun onTimerVoiceDone() {
        // A "hey timer" refused because the rename microphone holds the mic must not clear the rename's ring.
        if (::renameVoice.isInitialized && renameVoice.isBusy) return
        // Nor may it clear the ring of a Say request that is still going.
        if (sayFlow?.isRunning == true) return
        ring.voiceDone(SystemClock.uptimeMillis())
        button?.refresh()
        refreshDim()
    }

    // --- Dim when idle ---

    private var dimmed = false
    private val checkDim = Runnable { refreshDim() }

    private fun touched() {
        // Popups closing during onDestroy land here: no probe for a service that is going.
        if (destroyed) return
        val now = SystemClock.uptimeMillis()
        probeComputers(force = false)
        skipUnlockTuck(now)
        lastTouchAt = now
        ring.touched(now)
        refreshDim()
    }

    /** A finger went down on the button or came up: it stays bright while held or dragged. */
    private fun pressed(down: Boolean) {
        val now = SystemClock.uptimeMillis()
        skipUnlockTuck(now)
        lastTouchAt = now
        ring.pressed(down, now)
        refreshDim()
    }

    /** When a finger last went down on or came up from the button or a pill. */
    private var lastTouchAt = -UNLOCK_GRACE_MS
    /** When a finger went down on a pill and has not come up yet; null with none. */
    private var pillFingerAt: Long? = null

    /**
     * A finger went down on a pill or came up. The pills act on a touch only once it ends, so
     * this is how a tuck on unlock knows not to pull a pill out from under a finger.
     */
    private fun fingerOnPill(down: Boolean) {
        val now = SystemClock.uptimeMillis()
        skipUnlockTuck(now)
        lastTouchAt = now
        pillFingerAt = if (down) now else null
    }

    /**
     * True when the cluster may tuck away for the unlock that was just seen: nothing is going
     * on, no finger is on a pill, and nothing was touched in the last [UNLOCK_GRACE_MS] (a tap
     * just before the unlock was seen may be the first of a double tap).
     */
    private fun canTuckOnUnlock(now: Long): Boolean {
        val fingerOnPill = pillFingerAt?.let { now - it < FINGER_STALE_MS } == true
        return ring.canTuck(now) && !fingerOnPill && now - lastTouchAt >= UNLOCK_GRACE_MS
    }

    /**
     * A touch on the cluster is under way: if it is what first sees the unlock, it must not tuck
     * the cluster away under the finger (a pill would still open its panel over a tucked
     * cluster). The 30 seconds run from the touch instead.
     */
    private fun skipUnlockTuck(now: Long) {
        if (!::settings.isInitialized) return
        syncLockHold(now)
        tuckOnUnlock = false
    }

    /**
     * Fades the button and pills when [AppSettings.dimWhenIdle] is on and nothing has
     * happened for a few seconds, and brings them back at once otherwise. Safe to call at any time.
     */
    fun refreshDim() {
        // Popups closing during onDestroy land here: nothing may be shown again then.
        if (destroyed || !::settings.isInitialized || !::pills.isInitialized || overlayView == null) return
        handler.removeCallbacks(checkDim)
        val now = SystemClock.uptimeMillis()
        syncLockHold(now)
        // The keyguard can still read locked for a moment after an unlock, and a broadcast can be
        // missed: while the lock screen is up, look again every second until it goes.
        handler.removeCallbacks(recheckLock)
        if (lockScreenUp) handler.postDelayed(recheckLock, LOCK_RECHECK_MS)
        // Held out for the lock screen, the button and its pills show in full, not faded.
        val enabled = settings.dimWhenIdle && !buttonsHidden && !lockHeld
        val dim = ring.dimmed(now, enabled, pills.popupsOpen())
        if (dim != dimmed) {
            dimmed = dim
            // Invisible for a screenshot, they take this up when they come back ([hideForShot]).
            // A sliding rail fades by how far it is in; it takes this up when it settles ([endSlide]).
            if (!shotHiding && !railSliding) fadeCluster(if (dim) DIM_ALPHA else 1f, if (dim) DIM_FADE_MS else WAKE_FADE_MS)
        }
        // Only something that ends on its own needs a later look; every other change calls this itself.
        val due = ring.dimDueIn(now)
        if (enabled && !dim && due != null) handler.postDelayed(checkDim, due.coerceAtLeast(DIM_RECHECK_MS))
        drawRingTarget()
        refreshTuck()
        showSettingsPill()
    }

    /** Fades the button, its pills and the tuck handle to [alpha] over [ms]. */
    private fun fadeCluster(alpha: Float, ms: Long) {
        overlayView?.animate()?.alpha(alpha)?.setDuration(ms)?.start()
        pills.fade(alpha, ms)
        edge.fade(alpha, ms)
        grip.fade(alpha, ms)
        settingsPill.fade(alpha, ms)
        screenshotPill.fade(alpha, ms)
        targetPill.fade(alpha, ms)
        printPill.fade(alpha, ms)
        stuffPill.fade(alpha, ms)
    }

    // --- Settings pill ---

    /** Shows the Settings pill under the cluster whenever the Hide pill would show, unless the phone is locked. */
    private fun showSettingsPill() {
        // Closing popups as the service goes down must not bring the pills back.
        if (!::settingsPill.isInitialized || destroyed) return
        val shown = SettingsPill.shows(
            enabled = settings.settingsPillEnabled,
            clusterHidden = buttonsHidden || overlayView == null,
            tucked = tucked,
            popupsOpen = pills.popupsOpen(),
            locked = phoneLocked(),
        )
        if (shown) settingsPill.show() else settingsPill.hide()
        showPrintPill()
        showStuffPill()
        showScreenshotPill()
    }

    // --- Print pill: a date label, or a label naming a photographed dish, locked or not ---

    /** Whether the Print pill has a place under the button: its setting is on and Fridge Labels is installed. */
    private fun printPillOn() = settings.printPillEnabled && fridgeLabels

    /**
     * Shows the Print pill while the cluster is open: under the Glyph pill when the phone is
     * locked, dimmed once no prints are left, and under the Screenshot pill when it is not.
     */
    private fun showPrintPill() {
        if (!::printPill.isInitialized || destroyed) return
        val locked = printLock()
        val shown = PrintPill.shows(
            enabled = settings.printPillEnabled,
            installed = fridgeLabels,
            clusterHidden = buttonsHidden || overlayView == null,
            tucked = tucked,
            popupsOpen = pills.popupsOpen(),
            locked = locked,
        )
        printPill.spent(printGate.spent)
        // The open screenshot track lies where this pill would be, unless it had to open upward.
        val covered = ::screenshotPill.isInitialized && screenshotPill.trackOpen
        if (shown && !covered) printPill.show(linked = locked == false) else printPill.hide()
    }

    /**
     * The Print pill track's stops as things stand: Snap and Many only with a key, the camera
     * allowed and a camera; with the lock screen's labels used up, Many alone (it prints after an unlock).
     */
    private fun printStops(): List<PrintStop> = PrintStops.available(
        anthropicKey = secrets.getAnthropicKey().isNotBlank(),
        cameraAllowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        snapsLeft = printGate.snapsLeft(),
        spent = printGate.spent,
    )

    /**
     * The Print pill was tapped with its track shut: the track opens, and nothing prints yet.
     * Not while the drain from the last label still runs or a print is under way, nor with no
     * prints left before an unlock (that says so instead), nor in the moment after an unlock
     * while the keyguard still reads locked. What else is open closes first.
     */
    private fun printOpening(): Boolean {
        if (destroyed) return false
        val now = SystemClock.uptimeMillis()
        if (printLock() == null || printPill.busy(now)) return false
        if (printGate.busy(now)) return false.also { showFeedback(PrintStops.BUSY, PrintPill.FEEDBACK_MS) }
        if (printGate.spent && printStops().isEmpty()) return false.also { showFeedback(LockedCanvas.capMessage(), PrintPill.FEEDBACK_MS) }
        pills.hidePopups()
        stuffPill.hideTrack()
        targetPill.hideTrack()
        return true
    }

    /**
     * A V picked [stop] on the Print pill's track: while locked, Date is counted with Glyph's
     * locked prints ([PrintGate]) so the lock screen allows the same few before an unlock, and goes to Fridge
     * Labels; Snap opens its viewfinder, where each shot is counted. A print that does not go
     * out is given back. Unlocked, nothing is counted. Nothing happens in the moment after an
     * unlock while the keyguard still reads locked.
     */
    private fun printPicked(stop: PrintStop) {
        if (destroyed) return
        touched()
        val now = SystemClock.uptimeMillis()
        val locked = printLock() ?: return
        when (stop) {
            PrintStop.DATE -> when (val start = printGate.start(now, locked)) {
                PrintGate.Start.Busy -> showFeedback(PrintStops.BUSY, PrintPill.FEEDBACK_MS)
                is PrintGate.Start.Refuse -> showFeedback(start.message, PrintPill.FEEDBACK_MS)
                is PrintGate.Start.Go -> {
                    showFeedback(PrintStops.PRINTING_DATE, PrintPill.WORKING_MS)
                    FridgeLabels.printAsync(this, FridgeLabels.dateLabel(), printWorker) { outcome -> printEnded(start.ticket, outcome) }
                }
            }
            PrintStop.SNAP -> when (val start = printGate.openSnap(now, locked)) {
                PrintGate.Start.Busy -> showFeedback(PrintStops.BUSY, PrintPill.FEEDBACK_MS)
                is PrintGate.Start.Refuse -> showFeedback(start.message, PrintPill.FEEDBACK_MS)
                is PrintGate.Start.Go -> openSnap(start.ticket)
            }
            PrintStop.MANY -> openMany()
        }
        printPill.spent(printGate.spent)
    }

    /** The Date print [ticket] ended with [outcome]: counted for good or given back, and said beside the button. */
    private fun printEnded(ticket: Int, outcome: LabelOutcome) {
        printGate.finish(ticket, outcome.went)
        Log.i(TAG, "Print pill: date label ${outcome.javaClass.simpleName}")
        if (destroyed) return
        if (outcome.went) printPill.printed(SystemClock.uptimeMillis())
        printPill.spent(printGate.spent)
        showFeedback(PrintStops.result(outcome, null, printsLeftToSay()), PrintPill.RESULT_MS)
    }

    /** The labels left before an unlock, for the line about a print, or null when the phone is not locked. */
    private fun printsLeftToSay(): Int? = if (printLocked()) printGate.printsLeft else null

    /** Snap was picked: the viewfinder opens, over the lock screen too, and keeps shooting until it tells [snapClosed]. */
    private fun openSnap(ticket: Int) {
        try {
            startActivity(SnapActivity.intent(this, ticket))
        } catch (e: Exception) {
            Log.w(TAG, "Snap: viewfinder did not open: ${e.javaClass.simpleName}")
            snapClosed(ticket, 0, PrintStops.NO_CAMERA)
        }
    }

    /** The viewfinder's shutter was pressed: while locked one more label and photo are counted, or it is told why not. */
    fun snapShoot(ticket: Int): PrintGate.Shot {
        val shot = if (destroyed) PrintGate.Shot.Refuse(PrintStops.SNAP_CLOSED) else printGate.shoot(ticket, SystemClock.uptimeMillis(), phoneLocked())
        if (!destroyed) printPill.spent(printGate.spent)
        return shot
    }

    /** Shots the open viewfinder may still take before an unlock. Unlocked it never runs out: the look at the lock starts the count over. */
    fun snapShotsLeft(): Int {
        if (destroyed) return 0
        printLock()
        return printGate.shotsLeft()
    }

    /** The photo of [shot] did not come out: its label and its photo are given back. */
    fun snapShotFailed(shot: PrintGate.Shot.Go) {
        printGate.shotEnded(shot, went = false, photoSent = false, now = SystemClock.uptimeMillis())
        if (!destroyed) printPill.spent(printGate.spent)
    }

    /**
     * Viewfinder [ticket] closed after [shots] photos. With none, [message] says why nothing
     * printed; otherwise their labels are still on their way and say how they went.
     */
    fun snapClosed(ticket: Int, shots: Int, message: String) {
        printGate.closeSnap(ticket, SystemClock.uptimeMillis())
        if (destroyed) return
        printPill.spent(printGate.spent)
        if (shots == 0) showFeedback(message, PrintPill.RESULT_MS)
    }

    /** Many was picked: its viewfinder opens, over the lock screen too. It counts nothing until its photo goes to Claude ([manyFind]). */
    private fun openMany() {
        if (!printGate.snapsLeft()) return showFeedback(PrintStops.UNLOCK_TO_FIND, PrintPill.FEEDBACK_MS)
        try {
            if (phoneLocked()) ManyActivity.makeWayOverLock()
            startActivity(ManyActivity.intent(this))
        } catch (e: Exception) {
            Log.w(TAG, "Many: viewfinder did not open: ${e.javaClass.simpleName}")
            showFeedback(PrintStops.NO_CAMERA, PrintPill.RESULT_MS)
        }
    }

    /** Many closed early, and [message] says why nothing printed. */
    fun manyClosed(message: String) {
        if (!destroyed) showFeedback(message, PrintPill.RESULT_MS)
    }

    /**
     * Many's cropped photo, [jpeg] of [width] x [height] px, goes to Claude Sonnet to list its
     * items ([ManyNamer]); [done] gets the answer on the main thread. While the phone is locked
     * it counts as one of the photos allowed before an unlock, and is refused once they are used
     * up. Returns why it was not sent, or null. The photo is only in memory, and gone once this is done.
     */
    fun manyFind(jpeg: ByteArray, width: Int, height: Int, outlined: Boolean, done: (OpenAiClient.Result) -> Unit): String? {
        if (destroyed) return ManyActivity.BUTTON_OFF
        val key = secrets.getAnthropicKey()
        if (key.isBlank()) return PrintStops.NO_KEY_MANY
        if (printLocked()) {
            if (!printGate.snapsLeft()) return PrintStops.UNLOCK_TO_FIND
            printGate.countSnap()
        }
        val notes = settings.foodNotes
        manyWorker.execute {
            val answer = AnthropicClient(key, http = MANY_HTTP).findItems(jpeg, width, height, notes, outlined)
            handler.post {
                // Tokens are paid for whether or not items came of them.
                if (answer.inputTokens > 0) usage.recordText(ManyNamer.MODEL, answer.inputTokens, answer.outputTokens)
                done(answer)
            }
        }
        return null
    }

    /** A line about a Snap label: beside the button, and in the viewfinder while it is open. */
    private fun snapLine(text: String, ms: Long) {
        if (destroyed) return
        showFeedback(text, ms)
        SnapActivity.sink?.invoke(text)
    }

    /**
     * The viewfinder took [jpeg] at [takenAt] for [shot]: Claude Haiku names the dish
     * ([DishNamer]), and the label prints with that name and the photo's date and time, with
     * "Opened" before them for a packaged product just opened ([FridgeLabels.namedLabel]). With
     * no name (no food seen, no answer) nothing prints and the label is given back (the photo
     * stays counted). Shots are named and printed one after another, in the order taken. The
     * photo is only in memory, and gone once this is done.
     */
    fun snapTaken(shot: PrintGate.Shot.Go, jpeg: ByteArray, takenAt: java.time.LocalDateTime) {
        val key = secrets.getAnthropicKey()
        if (destroyed || key.isBlank()) {
            printGate.shotEnded(shot, went = false, photoSent = false, now = SystemClock.uptimeMillis())
            return snapLine(PrintStops.NO_KEY, PrintPill.RESULT_MS)
        }
        snapLine(PrintStops.NAMING, PrintPill.WORKING_MS)
        val app = applicationContext
        val notes = settings.foodNotes
        printWorker.execute {
            val answer = AnthropicClient(key, http = DISH_HTTP).nameDish(jpeg, notes)
            // Tokens are paid for whether or not a dish came of them.
            if (answer.inputTokens > 0) handler.post { usage.recordText(DishNamer.MODEL, answer.inputTokens, answer.outputTokens) }
            val named = DishNamer.parse(answer.text)
            if (named == null) {
                val why = if (answer.error != null) PrintStops.namingFailed(answer.error) else PrintStops.NO_FOOD
                Log.i(TAG, "Snap: no dish named (${if (answer.error != null) "error ${answer.httpCode}" else "no food"})")
                handler.post { snapEnded(shot, LabelOutcome.Failed(why), null, why) }
                return@execute
            }
            handler.post { snapLine(PrintStops.printingDish(named.name), PrintPill.WORKING_MS) }
            val outcome = FridgeLabels.print(app, FridgeLabels.namedLabel(named, takenAt))
            handler.post { snapEnded(shot, outcome, named.name, null) }
        }
    }

    /** A Snap shot's label ended with [outcome]: counted for good or given back, and said ([message] instead when there was no dish). */
    private fun snapEnded(shot: PrintGate.Shot.Go, outcome: LabelOutcome, dish: String?, message: String?) {
        printGate.shotEnded(shot, outcome.went, photoSent = true, now = SystemClock.uptimeMillis())
        Log.i(TAG, "Print pill: snap label ${outcome.javaClass.simpleName}")
        if (destroyed) return
        if (outcome.went) printPill.printed(SystemClock.uptimeMillis())
        printPill.spent(printGate.spent)
        snapLine(message ?: PrintStops.result(outcome, dish, printsLeftToSay()), PrintPill.RESULT_MS)
    }

    /** True while the phone is locked and no unlock has been seen since the screen went off. */
    private fun printLocked(): Boolean = printLock() == true

    /** How the phone stands for the Print pill ([PrintPill.lock]); seen unlocked, the lock screen's count starts over. */
    private fun printLock(): Boolean? {
        val lock = PrintPill.lock(phoneLocked(), unlockSeen)
        if (lock == false) {
            unlockSeen = false
            // A missed unlock broadcast must not leave the count, and the pill, used up.
            LockedCanvas.shared.onUnlock()
        }
        return lock
    }

    /** Looks Fridge Labels up again; the button makes or gives back room for the Print pill if that changed. */
    private fun lookForFridgeLabels() {
        val was = fridgeLabels
        fridgeLabels = Actions.fridgeLabelsInstalled(this)
        if (fridgeLabels != was && ::printPill.isInitialized && overlayView != null && !buttonsHidden && !tucked) settleBubble()
    }

    /** The Print pill setting changed. Safe to call at any time. */
    fun refreshPrintPill() {
        lookForFridgeLabels()
        refreshDim()
        if (!buttonsHidden && !tucked) settleBubble()
    }

    // --- Stuff pill: a V on its track opens Where Is My Stuff's camera, locked or not, or the app ---

    /** Whether the Stuff pill has a place under the button: its setting is on and Where Is My Stuff is installed. */
    private fun stuffPillOn() = settings.stuffPillEnabled && stuffApp

    /**
     * Shows the Stuff pill wherever the Print pill would be: under it on the lock screen, and
     * under it among the link pills once unlocked.
     */
    private fun showStuffPill() {
        if (!::stuffPill.isInitialized || destroyed) return
        val locked = printLock()
        val shown = Stuff.shows(
            enabled = settings.stuffPillEnabled,
            installed = stuffApp,
            clusterHidden = buttonsHidden || overlayView == null,
            tucked = tucked,
            popupsOpen = pills.popupsOpen(),
            locked = locked,
        )
        // The open screenshot or print track lies where this pill would be, unless it had to open upward.
        val covered = (::screenshotPill.isInitialized && screenshotPill.trackOpen) || (::printPill.isInitialized && printPill.trackOpen)
        if (shown && !covered) stuffPill.show(linked = locked == false) else stuffPill.hide()
    }

    /** The Stuff pill track's stops as things stand: Camera when Where Is My Stuff has its camera screen, Open when the app can be opened. */
    private fun stuffStops(): List<StuffStop> =
        Stuff.available(cameraAnswers = StuffPill.cameraAnswers(this), appOpens = StuffPill.appIntent(this) != null)

    /**
     * The Stuff pill was tapped with its track shut: the track opens, and nothing else does yet.
     * Not in the moment after an unlock while the keyguard still reads locked, nor while the
     * pills are invisible for a screenshot, where the track would be in the picture. What else
     * is open closes first.
     */
    private fun stuffOpening(): Boolean {
        if (destroyed || shotHiding || printLock() == null) return false
        pills.hidePopups()
        screenshotPill.hideTrack()
        printPill.hideTrack()
        targetPill.hideTrack()
        return true
    }

    /**
     * A V picked [stop] on the Stuff pill's track. Camera opens Where Is My Stuff's camera, over
     * the lock screen too (the camera screen shows itself there). Open opens the app itself, but
     * not from the lock screen, where it would only wait behind the lock; an older Where Is My
     * Stuff without the camera screen has that stop alone. Nothing is handed over: the photos,
     * their place and their reading are all that app's.
     */
    private fun stuffPicked(stop: StuffStop) {
        if (destroyed) return
        touched()
        val now = SystemClock.uptimeMillis()
        if (!Stuff.pickCounts(now, stuffOpenedAt)) return
        // Not in the moment after an unlock while the keyguard still reads locked.
        val locked = printLock() ?: return
        val camera = StuffPill.cameraAnswers(this)
        val app = StuffPill.appIntent(this)
        when (Stuff.way(stop, camera, app != null, locked)) {
            Stuff.Way.CAMERA -> if (!startStuff(StuffPill.cameraIntent())) {
                // The camera screen was there a moment ago and did not open: the app itself, if that helps.
                if (locked || app == null || !startStuff(app)) showFeedback(Stuff.NOT_OPENED, Stuff.FEEDBACK_MS)
            }
            Stuff.Way.APP -> if (app == null || !startStuff(app)) showFeedback(Stuff.NOT_OPENED, Stuff.FEEDBACK_MS)
            Stuff.Way.UNLOCK_FIRST -> showFeedback(Stuff.unlockFirst(camera), Stuff.FEEDBACK_MS)
            Stuff.Way.NOTHING -> showFeedback(Stuff.NOT_OPENED, Stuff.FEEDBACK_MS)
        }
    }

    /** When the Stuff pill last opened something ([SystemClock.uptimeMillis]), or 0 for never. */
    private var stuffOpenedAt = 0L

    /** True when [intent] was started. */
    private fun startStuff(intent: Intent): Boolean = try {
        startActivity(intent)
        stuffOpenedAt = SystemClock.uptimeMillis()
        true
    } catch (e: Exception) {
        Log.w(TAG, "Stuff pill: did not open: ${e.javaClass.simpleName}")
        false
    }

    /** Looks Where Is My Stuff up again; the button makes or gives back room for the Stuff pill if that changed. */
    private fun lookForStuffApp() {
        val was = stuffApp
        stuffApp = StuffPill.installed(this)
        if (stuffApp != was && ::stuffPill.isInitialized && overlayView != null && !buttonsHidden && !tucked) settleBubble()
    }

    /** The Stuff pill setting changed, or Where Is My Stuff was installed or removed. Safe to call at any time. */
    fun refreshStuffPill() {
        lookForStuffApp()
        refreshDim()
        if (!buttonsHidden && !tucked) settleBubble()
    }

    // --- Screenshot pill ---

    /** True from a pick on the screenshot track until its picture is saved, has failed or was given up on: one at a time. */
    private var shotBusy = false
    /** What the screenshot being taken is for: the stop picked on the track. */
    private var shotStop = ScreenshotStop.SAVE
    /** Set as the service is taken down: a closing track must not bring the target pill back, and a picture still being saved is not handed on. */
    private var destroyed = false
    /** True while the button and pills are invisible so they stay out of a screenshot. */
    private var shotHiding = false
    /** Names the screenshot being waited for. Giving up on one moves it on, so a late answer is told apart and dropped. */
    private var shotId = 0

    /** Shows the Screenshot pill under the Settings pill whenever the cluster is open, unless the phone is locked. */
    private fun showScreenshotPill() {
        if (!::screenshotPill.isInitialized || destroyed) return
        val shown = ScreenshotPill.shows(
            enabled = settings.screenshotPillEnabled,
            clusterHidden = buttonsHidden || overlayView == null,
            tucked = tucked,
            popupsOpen = pills.popupsOpen(),
            locked = phoneLocked(),
        )
        if (shown) screenshotPill.show() else screenshotPill.hide()
        showTargetPill()
    }

    private fun phoneLocked(): Boolean = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /**
     * Where the link pill [index] places down in the link group (Settings, Screenshot, Print, Stuff, target)
     * starts, below the button's window. No link pill shows as one while the phone is locked, so this
     * is always their unlocked place.
     */
    private fun linkTop(index: Int): Int =
        PillLayout(dp, RING_DP, BTN_DP, MARGIN_DP).linkTop(pills.drawnBelow(), index)

    /** The Screenshot pill setting changed. Safe to call at any time. */
    fun refreshScreenshotPill() {
        refreshDim()
        // The pill needs room under the button.
        if (!buttonsHidden && !tucked) settleBubble()
    }

    /**
     * The Screenshot pill was tapped with its track shut. A tap takes nothing: it only opens the
     * track, where a drawn V picks what the screenshot does. The track stays shut while the last
     * screenshot is still being saved, and while the phone is locked even if the pill is still up.
     */
    private fun screenshotTrackOpening(): Boolean {
        if (shotBusy) {
            if (!shotHiding) showFeedback(ScreenshotFile.BUSY, 1500L)
            return false
        }
        if (phoneLocked()) return false
        pills.hidePopups()
        printPill.hideTrack()
        stuffPill.hideTrack()
        return true
    }

    /**
     * A V was completed on a stop of the screenshot track: the track closes, the button, the
     * pills and anything they show go invisible for a moment so they are not in the picture,
     * then the accessibility service takes it ([ScreenshotSaver]) and they come back. No sound,
     * no flash, no side buttons. The picture is saved to the screenshots folder whichever stop
     * it was; [ScreenshotStop.PC] and [ScreenshotStop.CLAUDE] then hand it on. Nothing is taken
     * while the phone is locked.
     */
    private fun screenshotPicked(stop: ScreenshotStop) {
        touched()
        if (shotBusy || phoneLocked()) return
        shotBusy = true
        shotStop = stop
        shotId++
        pills.hidePopups()
        hideForShot(true)
        handler.postDelayed(shoot, SHOT_HIDE_MS)
    }

    /**
     * Android took too long to answer the screenshot request: the button and pills return, the
     * pill works again, and an answer that still comes is dropped ([shotId] moves on).
     */
    private val giveUpShot = Runnable {
        shotId++
        hideForShot(false)
        shotBusy = false
        showFeedback(ScreenshotFile.NOT_TAKEN, 2500L)
    }

    /**
     * Takes the picture for the pick. The give-up timer starts with the request and only waits
     * for the picture to be taken; saving it can take longer, and the pill stays busy until
     * that ends. A picture that arrives after it was given up on is not saved: the button and
     * pills were back by then.
     */
    private val shoot = Runnable {
        if (phoneLocked()) {
            hideForShot(false)
            shotBusy = false
            return@Runnable
        }
        val id = shotId
        val stop = shotStop
        handler.postDelayed(giveUpShot, SHOT_GIVE_UP_MS)
        screenshots.take(
            captured = {
                if (id == shotId) {
                    handler.removeCallbacks(giveUpShot)
                    hideForShot(false)
                    true
                } else {
                    false
                }
            },
            done = { saved, error ->
                if (id == shotId) shotBusy = false
                when {
                    // The service is gone: nothing is shown, and nothing is handed to another app.
                    destroyed -> {}
                    saved == null -> showFeedback(error ?: ScreenshotFile.NOT_SAVED, 2500L)
                    else -> passScreenshot(stop, saved)
                }
            },
        )
    }

    /**
     * The picture is in the screenshots folder: says so, after handing it to the app the stop
     * names ([ScreenshotSaver.pass]). Nothing is handed on once the phone has locked.
     */
    private fun passScreenshot(stop: ScreenshotStop, saved: Uri) {
        when {
            stop == ScreenshotStop.SAVE -> showFeedback(stop.done, 1500L)
            phoneLocked() -> showFeedback(ScreenshotStops.LOCKED, 2500L)
            screenshots.pass(stop, saved) -> showFeedback(stop.done, 1500L)
            else -> showFeedback(stop.notPassed, 2500L)
        }
    }

    /**
     * Makes every window of the cluster invisible ([hide]) or brings them back as they were,
     * dimmed or not. The windows stay up, so nothing moves and a recording carries on.
     */
    private fun hideForShot(hide: Boolean) {
        if (hide == shotHiding) return
        shotHiding = hide
        if (overlayView == null) return
        val shown = if (railSliding) Tuck.slideAlpha(railShift, railTravel) else if (dimmed) DIM_ALPHA else 1f
        fadeCluster(if (hide) 0f else shown, 0L)
        arrowPad.fade(if (hide) 0f else 1f)
        val feedback = feedbackView ?: return
        val params = feedbackLayoutParams ?: return
        params.alpha = if (hide) 0f else 1f
        (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(feedback, params)
    }

    // --- Target pill: where dictation is typed ---

    /**
     * Shows the target pill whenever the cluster is open and there is a computer to pick: one that
     * answers now, or the one dictation already goes to. Like the Settings pill it hides on the
     * lock screen: dictation there goes to the clipboard, never to a computer.
     */
    private fun showTargetPill() {
        if (!::targetPill.isInitialized || destroyed) return
        val open = SettingsPill.shows(
            enabled = Computers.pillShown(computers, reachable, settings.typeOn),
            clusterHidden = buttonsHidden || overlayView == null,
            tucked = tucked,
            popupsOpen = pills.popupsOpen(),
            locked = phoneLocked(),
        )
        // The open screenshot, print or stuff track lies where this pill would be, unless it had to open upward.
        val covered = (::screenshotPill.isInitialized && screenshotPill.trackOpen) || (::printPill.isInitialized && printPill.trackOpen) ||
            (::stuffPill.isInitialized && stuffPill.trackOpen)
        if (open && !covered) targetPill.show() else targetPill.hide()
    }

    /**
     * The paired computers or the chosen target changed (in Settings, on the tile or on the
     * track): reads them again and redraws the pill and the ring. Safe to call at any time.
     */
    fun refreshTarget() {
        if (!::targetPill.isInitialized) return
        computers = Computers.fromJson(secrets.getComputers())
        reachable = reachable.filter { print -> computers.any { it.fingerprint == print } }.toSet()
        drawTarget()
        probeComputers(force = true)
        ComputerTileService.requestUpdate(this)
    }

    /**
     * The ring's computer color, which is off on the lock screen: what is dictated there goes
     * to the clipboard, not to the computer.
     */
    private fun drawRingTarget() {
        val toComputer = Computers.target(computers, settings.typeOn) != null && !phoneLocked()
        if (toComputer == ring.toComputer) return
        ring.toComputer = toComputer
        button?.refresh()
    }

    /** The pill, its track and the ring, from what is known now. */
    private fun drawTarget() {
        val target = Computers.target(computers, settings.typeOn)
        drawRingTarget()
        targetPill.set(Computers.pillLabel(target), target != null)
        targetPill.optionsChanged()
        showTargetPill()
        // The pill needs room under the button when it appears, and gives it back when it goes.
        val shown = Computers.pillShown(computers, reachable, settings.typeOn)
        if (shown != targetPillShown) {
            targetPillShown = shown
            if (!buttonsHidden && !tucked && overlayView != null) settleBubble()
        }
    }

    /**
     * Asks each paired computer whether it is there, off the main thread, so the pill and its
     * track only offer the ones that are on. Runs when the button or a pill is touched, at most
     * once every [PROBE_EVERY_MS] unless [force]d (the track opening, a failed send).
     */
    private fun probeComputers(force: Boolean) {
        if (!::targetPill.isInitialized || computers.isEmpty() || probing) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - probedAt < PROBE_EVERY_MS) return
        probing = true
        probedAt = now
        val asked = computers
        Thread {
            val answered = asked.filter { ComputerClient(it).ping() == null }.map { it.fingerprint }.toSet()
            handler.post {
                probing = false
                if (asked != computers || answered == reachable) return@post
                reachable = answered
                drawTarget()
            }
        }.start()
    }

    /** A V on the target track picked [option]. */
    private fun pickTarget(option: TargetOption) {
        touched()
        // A track left open as the phone locked: the target is not changed from the lock screen.
        if (phoneLocked()) {
            targetPill.hideTrack()
            return showFeedback(Computers.UNLOCK_TO_SWITCH, 1800)
        }
        settings.typeOn = option.fingerprint
        drawTarget()
        ComputerTileService.requestUpdate(this)
        showFeedback(Computers.nowTyping(option.computer), 1800)
    }

    /** The Settings pill was tapped: open Voice Relay, closing whatever the pills have open. */
    private fun openSettings() {
        touched()
        pills.hidePopups()
        try {
            startActivity(SettingsPill.openAppIntent(this))
        } catch (e: android.content.ActivityNotFoundException) {
            Log.w(TAG, "Could not open the app", e)
        }
    }

    /** The Settings pill setting changed. Safe to call at any time. */
    fun refreshSettingsPill() {
        refreshDim()
        // The pill needs room under the button.
        if (!buttonsHidden && !tucked) settleBubble()
    }

    // --- Tuck away ---

    /** True while the button and its pills are folded into the tab on the screen edge ([Tuck]). */
    var tucked = false
        private set
    /**
     * True while [setTucked] takes the cluster down. The pills refresh as they go, and a timer that
     * ends just then must not open the cluster halfway: the refresh at the end decides.
     */
    private var tucking = false
    private val checkTuck = Runnable { refreshDim() }
    private val recheckLock = Runnable { refreshDim() }

    /** True while the lock screen shows or the screen is off ([Tuck.heldOut]), as last looked at by [syncLockHold]. */
    private var lockHeld = false
    /** True while the lock screen is up with the screen on, as last looked at by [syncLockHold]. */
    private var lockScreenUp = false

    /** Set when the hold for the lock screen ends: the next [refreshTuck] tucks the cluster away if it can. */
    private var tuckOnUnlock = false

    /**
     * Looks at whether the phone is locked or the screen is off. When that ends (unlocked), the
     * cluster tucks away at once ([tuckOnUnlock]); if something keeps it open then, the usual
     * wait starts over instead. Looked at live on every refresh, so a missed broadcast only delays it.
     */
    private fun syncLockHold(now: Long) {
        val interactive = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        val keyguardLocked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        lockScreenUp = interactive && keyguardLocked
        val held = Tuck.heldOut(interactive, keyguardLocked)
        if (held == lockHeld) return
        lockHeld = held
        tuckOnUnlock = !held
        if (!held) ring.touched(now)
        Log.i(TAG, if (held) "Buttons: held out for the lock screen" else "Buttons: unlocked, tuck away resumes")
    }

    /**
     * With [AppSettings.tuckAway] on: tucks the cluster away once it has been left alone long
     * enough, opens it when something waits for a tap, and keeps the tab or the handle on the
     * edge showing what the ring shows. While the phone is locked or the screen is off
     * ([lockHeld]) it opens the cluster and shows no Hide pill or handle: nothing tucks it away
     * there. [refreshDim] calls it on every touch and change.
     */
    private fun refreshTuck() {
        if (tucking) return
        handler.removeCallbacks(checkTuck)
        // Only the refresh right after the unlock acts on it, so a later one never tucks early.
        val justUnlocked = tuckOnUnlock
        tuckOnUnlock = false
        if (buttonsHidden || overlayView == null) return hideEdge()
        if (!settings.tuckAway) {
            if (tucked) setTucked(false) else hideEdge()
            return
        }
        if (lockHeld) {
            if (tucked) return setTucked(false)
            return hideEdge()
        }
        val now = SystemClock.uptimeMillis()
        if (tucked && ring.needsYou()) return setTucked(false)
        val look = ring.look(now)
        val open = if (settings.tuckHide == Tuck.Hide.PILL) EdgeTabView.Mode.PILL else EdgeTabView.Mode.HANDLE
        // The volume track and the rotate dial open where the Hide pill sits: it steps aside for any popup.
        if (!tucked && open == EdgeTabView.Mode.PILL && pills.popupsOpen()) edge.hide()
        else edge.show(if (tucked) EdgeTabView.Mode.TAB else open, Tuck.edgeColor(look), look.gold)
        // The grip steps aside for a popup too, except under a shoving finger, which it would lose.
        if (!tucked && (!pills.popupsOpen() || grip.held)) grip.show() else grip.hide()
        if (tucked) {
            // A wake word or "hey timer" step ends on its own: repaint the tab when it does.
            if (look.mode != ButtonRing.Mode.IDLE) ring.dimDueIn(now)?.let { handler.postDelayed(checkTuck, it.coerceAtLeast(1)) }
            return
        }
        // A rail on the move settles first; its end decides.
        if (railSliding) return
        val due = ring.tuckDueIn(now, pills.popupsOpen()) ?: return
        // Just unlocked: tuck away now, unless a finger is on it or just was, a panel is open or
        // something is going on (tuckDueIn null or canTuckOnUnlock false); then the 30 seconds run as usual.
        if (due <= 0 || (justUnlocked && canTuckOnUnlock(now))) setTucked(true) else handler.postDelayed(checkTuck, due)
    }

    /** Folds the button and pills into the edge tab, or brings them back. */
    private fun setTucked(tuck: Boolean) {
        if (tuck == tucked) return
        tucked = tuck
        val now = SystemClock.uptimeMillis()
        if (tuck) {
            tucking = true
            ring.tuckedAway()
            if (machine.state == State.RETRY) {
                // "Tap to retry" and the red discard bubble are about the button that is going.
                handler.removeCallbacks(hideFeedback)
                hideFeedback.run()
            }
            pills.hidePopups()
            pills.hide()
            overlayView?.visibility = View.GONE
            // Hidden under a finger, the button may never see it lift.
            ring.pressed(false, now)
            tucking = false
        } else {
            // Opening counts as a touch: the wait before it tucks away again starts now.
            ring.touched(now)
            overlayView?.visibility = View.VISIBLE
            refreshVolumePill()
            refreshGlyphPill()
            refreshTimerPill()
            refreshRotateDot()
        }
        Log.i(TAG, if (tuck) "Buttons: tucked away" else "Buttons: opened from the tab")
        refreshDim()
    }

    /** Where the hidden button was when the tab began to slide, or null when it is not sliding. */
    private var tabSlideFrom: Int? = null

    /**
     * The tucked tab is slid [dy] px along its edge: the hidden button goes with it, so the
     * tab stays level with it and the cluster opens where the tab was left.
     */
    private fun slideTab(dy: Float) {
        if (!tucked) return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val from = tabSlideFrom ?: params.y.also { tabSlideFrom = it }
        val y = bubbleBounds().clampY(from + dy.toInt())
        if (y == params.y) return
        params.y = y
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm.updateViewLayout(view, drawn(params))
        followBubble(wm, params)
    }

    /** Hide or the handle was tapped, or the button was pushed into its edge: tuck away now if nothing is going on. */
    private fun tuckNow() {
        if (!settings.tuckAway || buttonsHidden || tucked || railSliding) return
        // The Hide pill or the strip may still show from before the phone locked: look now. This
        // tap decides by itself, so an unlock it is the first to see does not tuck later as well.
        syncLockHold(SystemClock.uptimeMillis())
        tuckOnUnlock = false
        if (lockHeld) {
            refreshDim()
            showFeedback("It stays out while the phone is locked", 2000)
            return
        }
        if (!ring.canTuck(SystemClock.uptimeMillis())) {
            showFeedback("It can tuck away once this is done", 2000)
            return
        }
        setTucked(true)
    }

    /** The tuck away setting changed. Safe to call at any time. */
    fun refreshTuckAway() {
        refreshDim()
        // The Hide pill needs room over the button that the strip does not.
        if (!buttonsHidden && !tucked) settleBubble()
    }

    /** The Hide pill or handle and the grip go: nothing is there to tuck the cluster away with. */
    private fun hideEdge() {
        edge.hide()
        grip.hide()
    }

    // --- The rail sliding into its edge and out ---

    /** How far the open rail is slid toward its edge now, in px: 0 at rest, [railTravel] out of sight. */
    private var railShift = 0f
    /** Whether the rail slides toward the right edge, read as the slide begins. */
    private var railRight = true
    /** How far the rail slides to tuck away: from the edge to the grip's bar, so the bar stays under the finger. */
    private var railTravel = 0f
    /** True from a shove or a pull until the rail has settled out of sight or back at rest. */
    private var railSliding = false
    private var railAnim: ValueAnimator? = null
    /** The button's window as drawn while the rail is slid ([drawn]); [layoutParams] keeps where it rests. */
    private val railWindow = WindowManager.LayoutParams()

    /** The rail's slide as a move across the screen, in px: toward the right edge or the left. */
    private fun railDx(): Int {
        val shift = railShift.toInt()
        return if (railRight) shift else -shift
    }

    /** [params], where the button rests, as its window is drawn now: slid with the rail, or as it is. */
    private fun drawn(params: WindowManager.LayoutParams): WindowManager.LayoutParams {
        val dx = railDx()
        if (dx == 0) return params
        railWindow.copyFrom(params)
        railWindow.x = params.x + dx
        return railWindow
    }

    /** True when the timer pill sits beside the button, which the grip sits past. */
    private fun gripPastTimer() = settings.timerPillEnabled

    /** Starts a slide from where the rail is now: the popups close and the travel is measured. */
    private fun beginSlide() {
        val params = layoutParams ?: return
        railAnim?.cancel()
        railAnim = null
        railRight = bubbleBounds().isRight(params.x)
        railTravel = PillLayout(dp, RING_DP, BTN_DP, MARGIN_DP)
            .gripFromEdge(params.x, screenW, gripPastTimer()).toFloat()
        railSliding = true
        pills.concealDot(true)
        pills.hidePopups()
        screenshotPill.hideTrack()
        printPill.hideTrack()
        stuffPill.hideTrack()
        targetPill.hideTrack()
        handler.removeCallbacks(hideFeedback)
        feedbackView?.visibility = View.GONE
    }

    /** The grip began to move sideways: true when the rail may be shoved, else the grip takes it as a tap. */
    private fun shoveStart(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!settings.tuckAway || buttonsHidden || tucked || railSliding || overlayView == null) return false
        syncLockHold(now)
        if (lockHeld || !ring.canTuck(now)) return false
        beginSlide()
        touched()
        return true
    }

    /** The grip was dragged [dx] px across the screen since it began to move. */
    private fun shoveTo(dx: Float) {
        if (!railSliding) return
        slideTo(Tuck.shoveShift(dx, railRight, railTravel))
    }

    /**
     * The tab was pulled inward: the cluster opens slid all the way into the edge, and the
     * finger draws it out. False when it cannot, and the tab just opens it.
     */
    private fun drawerStart(): Boolean {
        val view = overlayView ?: return false
        val params = layoutParams ?: return false
        if (!tucked || buttonsHidden || railSliding || !settings.tuckAway) return false
        beginSlide()
        railShift = railTravel
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm.updateViewLayout(view, drawn(params))
        followBubble(wm, params)
        setTucked(false)
        if (!shotHiding) fadeCluster(Tuck.slideAlpha(railShift, railTravel), 0)
        return true
    }

    /** The pulling finger is at [rawX]: the grip's bar follows it. */
    private fun drawerTo(rawX: Float) {
        if (!railSliding) return
        val fromEdge = if (railRight) screenW - rawX else rawX
        slideTo(Tuck.drawerShift(railTravel, fromEdge, railTravel))
    }

    /** Puts the rail [shift] px into its edge, everything riding along, with a tick as it passes halfway. */
    private fun slideTo(shift: Float) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        if (shift == railShift) return
        if (Tuck.crossedSettle(railShift, shift, railTravel)) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        railShift = shift
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm.updateViewLayout(view, drawn(params))
        followBubble(wm, params)
        if (!shotHiding) fadeCluster(Tuck.slideAlpha(shift, railTravel), 0)
    }

    /**
     * The finger let go, moving [velocity] px a second toward the edge: the rail finishes
     * tucking away or comes back out, whichever way it was flung or nearer to.
     */
    private fun slideEnd(velocity: Float) {
        if (destroyed || !railSliding || railAnim != null) return
        val now = SystemClock.uptimeMillis()
        val tuck = Tuck.tucksOnRelease(railShift, railTravel, velocity, Tuck.FLING_DP_S * dp) && ring.canTuck(now)
        val to = if (tuck) railTravel else 0f
        val anim = ValueAnimator.ofFloat(railShift, to).apply {
            duration = Tuck.settleMs(abs(to - railShift), railTravel)
            interpolator = DecelerateInterpolator()
            addUpdateListener { slideTo(it.animatedValue as Float) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (railAnim !== anim) return
                railAnim = null
                if (!cancelled) endSlide(tuck)
            }
        })
        railAnim = anim
        anim.start()
    }

    /** The rail has settled: tucked away ([tuck]) or back at rest, and drawn where it rests again. */
    private fun endSlide(tuck: Boolean) {
        // Folded away first, so nothing is drawn back at rest before it goes.
        val now = SystemClock.uptimeMillis()
        if (tuck && settings.tuckAway && !lockHeld && !tucked && !buttonsHidden && ring.canTuck(now)) setTucked(true)
        stopSlide()
        touched()
    }

    /** Puts the rail back at rest at once, if it is slid, with the cluster dimmed or not as it should be. */
    private fun stopSlide() {
        if (!railSliding) return
        railAnim?.let { railAnim = null; it.cancel() }
        railSliding = false
        railShift = 0f
        pills.concealDot(false)
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm.updateViewLayout(view, params)
        followBubble(wm, params)
        if (!shotHiding) fadeCluster(if (dimmed) DIM_ALPHA else 1f, 0)
    }

    // --- Say a timer ---

    /** The Say stop was picked: one "hey timer" request, started by hand instead of by the phrase. */
    private fun sayTimer() {
        if (dictating) {
            showFeedback("Finish dictating first", 2000)
            return
        }
        // "hey timer" or the rename microphone is listening: a second request would talk over it.
        if (MicGuard.holder() != null || (::renameVoice.isInitialized && renameVoice.isBusy)) {
            showFeedback(MicGuard.SAY_BUSY, 2000)
            return
        }
        if (secrets.getApiKey().isBlank() || secrets.getAnthropicKey().isBlank()) {
            showFeedback("Say needs your OpenAI key and your Anthropic key. Add them in Voice Relay.", 3500)
            return
        }
        val flow = sayFlow ?: TimerVoiceFlow(
            this, settings,
            onStatus = {},
            onDone = { onTimerVoiceDone() },
            onStage = { stage -> onTimerVoice(stage) },
        ).also { sayFlow = it }
        if (flow.start()) onWake(timer = true) else showFeedback("Still working on the last one", 2000)
    }

    // --- Overlay ---

    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val buttonSize = (BTN_DP * dp).toInt()
        val ringSize = (RING_DP * dp).toInt()
        val margin = (MARGIN_DP * dp).toInt()

        val img = ButtonRingView(this, ring).apply {
            contentDescription = "Dictate"
        }

        // Sits over the lower right of the mic while a failed recording waits.
        val badge = ImageView(this).apply {
            setImageResource(R.drawable.ic_retry_badge)
            translationX = buttonSize * 0.22f
            translationY = buttonSize * 0.2f
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val badgeSize = (BADGE_DP * dp).toInt()

        val lock = RotateLockView(this).apply { visibility = View.GONE }
        val lockSize = (RotateLockView.SIZE_DP * dp).toInt()

        val overlay = FrameLayout(this).apply {
            addView(img, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.CENTER))
            addView(badge, FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.CENTER))
            addView(lock, FrameLayout.LayoutParams(lockSize, lockSize, Gravity.TOP or Gravity.END))
        }

        val params = WindowManager.LayoutParams(
            ringSize, ringSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // No limits so a shove or a drawer pull can carry it past the edge; at rest it is clamped in code.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Where it was last dragged to, if anywhere. The pills are added later and
            // settle it again with their room.
            if (!placeAtSavedPosition(this)) placeAtDefaultPosition(this)
        }

        var startX = 0; var startY = 0
        var touchX = 0f; var touchY = 0f
        var longPressed = false
        val longPress = Runnable { longPressed = true; machine.onLongPress() }

        overlay.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    pressed(true)
                    pressButton(true)
                    startX = params.x; startY = params.y
                    touchX = ev.rawX; touchY = ev.rawY
                    longPressed = false
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(ev.rawX - touchX) + abs(ev.rawY - touchY) >= TAP_THRESHOLD_DP * dp) {
                        handler.removeCallbacks(longPress)
                    }
                    val bounds = bubbleBounds()
                    params.x = bounds.clampX(startX + (ev.rawX - touchX).toInt())
                    params.y = bounds.clampY(startY + (ev.rawY - touchY).toInt())
                    wm.updateViewLayout(v, drawn(params))
                    followBubble(wm, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    pressButton(false)
                    pressed(false)
                    val moved = abs(ev.rawX - touchX) + abs(ev.rawY - touchY)
                    if (moved < TAP_THRESHOLD_DP * dp) {
                        // While a timer's new name is being recorded, a tap ends that recording instead.
                        if (!longPressed && !renameVoice.stopEarly()) machine.onTap(ev.downTime, ev.eventTime)
                    } else if (settings.tuckAway && settings.tuckHide == Tuck.Hide.EDGE && Tuck.isPush(
                            ev.rawX - touchX, ev.rawY - touchY, bubbleBounds().isRight(startX), Tuck.PUSH_DP * dp,
                        )
                    ) {
                        // Pushed into its edge: back where it was, then tucked away.
                        params.x = startX
                        params.y = startY
                        settleBubble()
                        tuckNow()
                    } else {
                        settleBubble()
                        saveBubblePosition()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    pressButton(false)
                    pressed(false)
                    true
                }
                else -> false
            }
        }

        val feedback = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            maxWidth = (260 * dp).toInt()
            alpha = 0f
            visibility = View.GONE
        }
        applyFeedbackStyle(feedback, Fb.NOTICE)

        val feedbackParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        feedbackView = feedback
        positionFeedback(feedbackParams, params)

        wm.addView(overlay, params)
        wm.addView(feedback, feedbackParams)
        overlayView = overlay
        button = img
        retryBadge = badge
        lockBadge = lock
        layoutParams = params
        feedbackLayoutParams = feedbackParams
    }

    /**
     * Rotation or a resize: put the button back at the side and share of the height
     * it was dragged to, or at the starting spot of the new screen if it never was,
     * with everything riding along.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post {
            stopSlide()
            // Never dragged: the default spot on this screen, not the old x snapped to the nearer side.
            layoutParams?.let { if (!placeAtSavedPosition(it)) placeAtDefaultPosition(it) }
            settleBubble()
        }
    }

    /** Puts [params] where the button was last dragged to, inside this screen. False if it never was. */
    private fun placeAtSavedPosition(params: WindowManager.LayoutParams): Boolean {
        val fraction = settings.bubbleYFraction
        if (fraction < 0f) return false
        val bounds = bubbleBounds()
        params.x = bounds.sideX(settings.bubbleOnRight, (MARGIN_DP * dp).toInt())
        params.y = bounds.clampY(BubbleBounds.yAt(fraction, (RING_DP * dp).toInt(), screenH))
        return true
    }

    /**
     * Puts [params] at the starting spot: the right side, above the middle. The lift is at most
     * a quarter of the height, so a short landscape screen keeps it off the top edge.
     */
    private fun placeAtDefaultPosition(params: WindowManager.LayoutParams) {
        val ringSize = (RING_DP * dp).toInt()
        val lift = minOf((BUTTON_LIFT_DP * dp).toInt(), screenH / 4)
        params.x = screenW - ringSize - (MARGIN_DP * dp).toInt()
        params.y = screenH / 2 - ringSize / 2 - lift
    }

    /**
     * The safe area, less the room the pills above and below the button need, so
     * none of them can be pushed against an edge and onto the button.
     */
    private fun bubbleBounds(): BubbleBounds {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // Whole screen if the metrics are unavailable: a drag must never crash the service.
        val safe = runCatching {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            android.graphics.Rect(
                insets.left, insets.top,
                minOf(screenW, metrics.bounds.width() - insets.right),
                minOf(screenH, metrics.bounds.height() - insets.bottom),
            )
        }.getOrElse { android.graphics.Rect(0, 0, screenW, screenH) }
        val hideAbove = if (settings.tuckAway && settings.tuckHide == Tuck.Hide.PILL) edge.hideAbove() else 0
        val settingsBelow = if (settings.settingsPillEnabled && ::settingsPill.isInitialized) settingsPill.below() else 0
        val screenshotBelow = if (settings.screenshotPillEnabled && ::screenshotPill.isInitialized) screenshotPill.below() else 0
        val targetBelow = if (::targetPill.isInitialized && Computers.pillShown(computers, reachable, settings.typeOn)) targetPill.below() else 0
        // Kept whenever the pill could show, so it has room the moment the phone locks.
        val printBelow = if (printPillOn() && ::printPill.isInitialized) printPill.below() else 0
        val stuffBelow = if (stuffPillOn() && ::stuffPill.isInitialized) stuffPill.below() else 0
        return BubbleBounds(
            left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom,
            ring = (RING_DP * dp).toInt(), above = maxOf(pills.above(), hideAbove), below = maxOf(pills.below(), settingsBelow, screenshotBelow, targetBelow, printBelow, stuffBelow),
        )
    }

    /** Against the nearer side and inside [bubbleBounds], with everything riding along. */
    private fun settleBubble() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bounds = bubbleBounds()
        params.x = bounds.snapX(params.x, (MARGIN_DP * dp).toInt())
        params.y = bounds.clampY(params.y)
        wm.updateViewLayout(view, drawn(params))
        followBubble(wm, params)
        refreshLock()
    }

    /** Remembers the side and height the button was dragged to, for the next start of the service. */
    private fun saveBubblePosition() {
        val params = layoutParams ?: return
        val onRight = bubbleBounds().isRight(params.x)
        val fraction = BubbleBounds.fraction(params.y, (RING_DP * dp).toInt(), screenH)
        settings.saveBubble(onRight, fraction)
        Log.i(TAG, "Buttons: dictate button left on the ${if (onRight) "right" else "left"} at %.2f of the height".format(fraction))
    }

    /**
     * Re-adds the button so it is the top window of the stack. Windows added later
     * draw over earlier ones, so without this a pill added after the button would
     * take its touches wherever the two meet.
     */
    private fun raiseBubble() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm.removeViewImmediate(view)
        wm.addView(view, drawn(params))
        edge.raise()
        grip.raise()
        if (::settingsPill.isInitialized) settingsPill.raise()
        if (::screenshotPill.isInitialized) screenshotPill.raise()
        if (::targetPill.isInitialized) targetPill.raise()
        if (::printPill.isInitialized) printPill.raise()
        if (::stuffPill.isInitialized) stuffPill.raise()
    }

    /** Keeps the feedback bubble, the volume pill and track, and the Glyph pill next to the button as it moves. */
    private fun followBubble(wm: WindowManager, bubble: WindowManager.LayoutParams) {
        feedbackLayoutParams?.let {
            positionFeedback(it, bubble)
            wm.updateViewLayout(feedbackView, it)
        }
        pills.follow(wm, bubble)
        edge.place(bubble)
        grip.place(bubble)
        if (::settingsPill.isInitialized) settingsPill.place(bubble)
        if (::screenshotPill.isInitialized) screenshotPill.place(bubble)
        if (::targetPill.isInitialized) targetPill.place(bubble)
        if (::printPill.isInitialized) printPill.place(bubble)
        if (::stuffPill.isInitialized) stuffPill.place(bubble)
    }

    private fun removeOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView?.let { wm.removeView(it); overlayView = null }
        feedbackView?.let { wm.removeView(it); feedbackView = null }
        button = null
        retryBadge = null
        lockBadge = null
        layoutParams = null
        feedbackLayoutParams = null
    }

    /** A tap presses the button in a little: 96%, quick down and a touch slower back. */
    private fun pressButton(down: Boolean) {
        button?.animate()?.cancel()
        button?.animate()
            ?.scaleX(if (down) 0.96f else 1f)?.scaleY(if (down) 0.96f else 1f)
            ?.setDuration(if (down) 90L else 140L)?.start()
    }

    private fun pill(color: Int, radiusDp: Float = FB_RADIUS_DP) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * dp
        setColor(color)
    }

    /**
     * Puts the bubble beside the button, on whichever side has room, centered on
     * it. The bubble is measured first, so a short chip sits right next to the
     * button instead of starting at a fixed offset and running under it.
     */
    private fun positionFeedback(
        feedbackParams: WindowManager.LayoutParams,
        bubbleParams: WindowManager.LayoutParams
    ) {
        val view = feedbackView ?: return
        val margin = (MARGIN_DP * dp).toInt()
        val ring = (RING_DP * dp).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(screenW - 2 * margin, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val w = view.measuredWidth
        val h = view.measuredHeight
        val onRight = bubbleParams.x + ring / 2 > screenW / 2
        // Past the timer pill when it sits beside the button, so the message never covers it.
        val side = maxOf(pills.beside(), grip.beside())
        val x = if (onRight) bubbleParams.x - side - w - margin else bubbleParams.x + ring + side + margin
        feedbackParams.x = x.coerceIn(margin, maxOf(margin, screenW - w - margin))
        feedbackParams.y = (bubbleParams.y + (ring - h) / 2)
            .coerceIn(margin, maxOf(margin, screenH - h - margin))
    }

    /** Chip for a tappable offer, rounded box for a notice that can wrap. */
    private fun applyFeedbackStyle(view: TextView, style: Fb) {
        val action = style == Fb.ACTION
        val v = (8 * dp).toInt()
        val start = ((if (action) 14 else 12) * dp).toInt()
        val end = ((if (action) 12 else 12) * dp).toInt()
        view.setPadding(start, v, end, v)
        view.background = pill(
            if (style == Fb.CONFIRM) COLOR_CONFIRM_BG else COLOR_FEEDBACK_BG,
            if (action) FB_CHIP_RADIUS_DP else FB_RADIUS_DP,
        )
        view.maxLines = if (action) 1 else Int.MAX_VALUE
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(
            null, null, if (action) undoArrow() else null, null
        )
        view.compoundDrawablePadding = (10 * dp).toInt()
    }

    private fun undoArrow(): Drawable? =
        undoArrowDrawable ?: ContextCompat.getDrawable(this, R.drawable.ic_undo_chip)
            ?.also { undoArrowDrawable = it }

    /**
     * Shows a message next to the button. With [onClick] the bubble takes touches
     * until it hides; otherwise touches pass through it to the app underneath.
     * [Fb.ACTION] draws it as a one-line chip ending in an undo arrow, so the
     * offer reads as a button; notices keep the rounded box, which can wrap.
     */
    private fun showFeedback(
        text: String,
        durationMs: Long = 2000,
        style: Fb = Fb.NOTICE,
        onClick: (() -> Unit)? = null,
    ) {
        if (buttonsHidden) return
        val view = feedbackView ?: return
        val bubbleParams = layoutParams ?: return
        val feedbackParams = feedbackLayoutParams ?: return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        view.text = text
        applyFeedbackStyle(view, style)
        view.contentDescription = when (style) {
            Fb.ACTION -> "$text, tap to undo"
            Fb.CONFIRM -> "$text, tap to confirm"
            Fb.NOTICE -> null
        }
        setFeedbackTouchable(feedbackParams, onClick != null)
        view.setOnClickListener(onClick?.let { action ->
            View.OnClickListener {
                handler.removeCallbacks(hideFeedback)
                hideFeedback.run()
                action()
            }
        })
        view.isClickable = onClick != null
        positionFeedback(feedbackParams, bubbleParams)
        wm.updateViewLayout(view, feedbackParams)

        handler.removeCallbacks(hideFeedback)
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(120).start()
        handler.postDelayed(hideFeedback, durationMs)
    }

    private fun setFeedbackTouchable(params: WindowManager.LayoutParams, touchable: Boolean) {
        val flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == params.flags) return
        params.flags = flags
        feedbackView?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(it, params) }
    }
}
