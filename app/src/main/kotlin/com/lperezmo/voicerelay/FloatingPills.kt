package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.lperezmo.voicerelay.glyph.CanvasActivity

/**
 * The optional pills that ride with the dictate button: the volume pill
 * ([VolumePillView]) above it, which opens the preset track ([VolumeTrackView]),
 * the Glyph pill ([GlyphPillView]) below it, and the timer pill ([TimerPillView])
 * upright beside it, toward the middle of the screen, with its panel ([TimerPanel]: the
 * running timers over the timer track), its minutes card ([TimerOwnCard]) and its rename
 * card ([TimerRenameCard]), and the rotate dot ([RotateDot]) on its arc around them. Where they
 * sit is [PillLayout] and [RotateDial].
 *
 * The button stays the service's: [bubble] reads its window as it is now (null
 * while it is not on screen), and [onPillAdded] lets the service settle the
 * button with the new pill's room and raise it back over the pill. The service
 * calls [follow] whenever the button moves. Everything runs on the main thread.
 */
class FloatingPills(
    private val service: AccessibilityService,
    private val settings: AppSettings,
    private val volume: VolumeController,
    private val timers: TimerController,
    private val handler: Handler,
    /** The ring window, the button inside it and the screen margin, in dp: the button's geometry. */
    private val ringDp: Int,
    private val buttonDp: Int,
    private val marginDp: Int,
    private val bubble: () -> WindowManager.LayoutParams?,
    private val buttonsHidden: () -> Boolean,
    private val onPillAdded: () -> Unit,
    private val showFeedback: (text: String, durationMs: Long) -> Unit,
    /** The timers changed or ticked: how much of the next running one is left (0 to 1, null with none), and whether one is done. */
    private val onTimers: (next: Float?, done: Boolean) -> Unit,
    /** A finger touched a pill, or a pill's popup opened or closed: keeps the cluster from dimming. */
    private val onActivity: () -> Unit,
    /** True when an OpenAI key is set, read once each time the timer panel opens (it is a decrypt). */
    private val openAiKeySet: () -> Boolean = { false },
    /** The microphone in a timer's row was tapped: listen for its new name ([TimerRenameVoice]). */
    private val onRenameVoice: (id: Int) -> Unit = {},
    /** The screen's rotation hold, shared with Glyph's rotate shapes; the rotate dot sets it. */
    private val rotation: RotateForcer? = null,
    /** The Say stop on the timer track was picked: listen for what timer to set. */
    private val onSayTimer: () -> Unit = {},
    /** A finger went down on a pill ([down] true) or came up, before the pill acts on it. */
    private val onFinger: (down: Boolean) -> Unit = {},
    /** How far the open rail is slid sideways now, in px, while it is shoved into its edge or drawn out of it. */
    private val slide: () -> Int = { 0 },
    /** Fridge Labels was installed, updated or removed: the Print pill comes or goes with it. */
    private val onFridgeLabelsChanged: () -> Unit = {},
    /** Where Is My Stuff was installed, updated or removed: the Stuff pill comes or goes with it. */
    private val onStuffAppChanged: () -> Unit = {},
) {
    /** Report the finger even when the same press has already dismissed a track. */
    private fun watchFinger(view: View, closedOutsideAt: (() -> Long)? = null) = view.setOnTouchListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> onFinger(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onFinger(false)
        }
        // Volume and brightness use Android's own tap handling, which can post the click
        // after UP. Cancel just the dismissing press before that happens. Other touches and
        // accessibility clicks follow the usual View path, with no saved press to go stale.
        if (e.actionMasked == MotionEvent.ACTION_UP && closedOutsideAt != null &&
            !TrackReopen.opens(e.downTime, closedOutsideAt())) {
            val wasPressed = view.isPressed // Android clears this when a drag leaves the pill.
            val cancel = MotionEvent.obtain(e)
            try {
                cancel.action = MotionEvent.ACTION_CANCEL
                view.onTouchEvent(cancel)
            } finally {
                cancel.recycle()
            }
            if (wasPressed) onActivity()
            true
        } else false
    }

    private var pillView: VolumePillView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var trackView: VolumeTrackView? = null
    private var trackParams: WindowManager.LayoutParams? = null
    private val closeTrack = Runnable { hideTrack() }
    /** A moment after Silent: see [VolumeController.settleSilent]. */
    private val settleSilent = Runnable {
        val error = volume.settleSilent()
        pillView?.update(volume.current())
        if (error != null) {
            trackView?.showOn(volume.current().preset?.ordinal ?: -1)
            showFeedback(error, 3000)
        }
    }
    private var glyphView: GlyphPillView? = null
    private var glyphParams: WindowManager.LayoutParams? = null
    /** Glyph installed, updated or removed: show or hide its pill to match. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.data?.schemeSpecificPart == GlyphPillView.GLYPH_PACKAGE) refreshGlyph()
            if (intent.data?.schemeSpecificPart == FridgeLabels.PKG) onFridgeLabelsChanged()
            if (intent.data?.schemeSpecificPart == Stuff.PKG) onStuffAppChanged()
        }
    }
    private var timerView: TimerPillView? = null
    private var timerParams: WindowManager.LayoutParams? = null
    private var panel: TimerPanel? = null
    private var panelParams: WindowManager.LayoutParams? = null
    /** A tap on the timer pill closes an open panel through its outside touch first; this keeps it from reopening. */
    private var panelClosedOutsideAt = 0L
    /** After a V on the timer track, the panel stays a moment so the picked stop shows. */
    private var afterPick: Runnable? = null
    private var ownCard: TimerOwnCard? = null
    private var ownParams: WindowManager.LayoutParams? = null
    private var renameCard: TimerRenameCard? = null
    private var renameParams: WindowManager.LayoutParams? = null
    /** The timer [renameCard] renames. */
    private var renameId = -1
    /** What "your own time" starts at: the last time picked there, until the service restarts. */
    private var ownMinutes = TimerText.DEFAULT_OWN_MINUTES
    private val tickTimers = Runnable { renderTimers() }
    /** Between [start] and [stop]: the timers are watched for the ring. */
    private var watching = false
    /** A timer started, stopped, extended or ended, from here, from "hey timer" or from its notification. */
    private val timersChanged: () -> Unit = { renderTimers() }

    /** A tap on the pill closes an open track through its outside touch first; this keeps it from reopening. */
    private var trackClosedOutsideAt = 0L

    private val brightness = BrightnessController(service)
    private var brightView: BrightnessPillView? = null
    private var brightParams: WindowManager.LayoutParams? = null
    private var brightTrack: BrightnessTrackView? = null
    private var brightTrackParams: WindowManager.LayoutParams? = null
    private val closeBrightTrack = Runnable { hideBrightTrack() }
    private var brightClosedOutsideAt = 0L
    private val refreshBright = Runnable { renderBrightness() }
    /** The brightness or its mode changed, from the track, from DND, or by hand. */
    private val brightnessObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(refreshBright)
            handler.postDelayed(refreshBright, PILL_REFRESH_MS)
        }
    }
    private val refreshPill = Runnable {
        pillView?.update(volume.current())
        // The brightness pill shows its lowest stop in the DND colour while DND is on.
        renderBrightness()
    }
    /** DND going on or off recolours the brightness pill's lowest stop, with or without the volume pill. */
    private val dndReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(refreshBright)
            handler.postDelayed(refreshBright, PILL_REFRESH_MS)
        }
    }

    /** Any volume, ringer or DND change, from the presets or not, redraws the pill. */
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(refreshPill)
            handler.postDelayed(refreshPill, PILL_REFRESH_MS)
        }
    }

    /** The rotate dot, when there is a [rotation] to drive. */
    private val dot: RotateDot? = rotation?.let { r ->
        RotateDot(
            service, r, ringDp = ringDp, buttonDp = buttonDp,
            bubble = bubble,
            slide = slide,
            shown = {
                RotateDial.Shown(
                    volume = pillView != null, glyph = glyphView != null, timer = timerView != null,
                    brightness = brightView != null,
                )
            },
            onRight = { x -> layout().onRight(x, screenW) },
            onLive = { live -> dimForDot(live) },
            onActivity = onActivity,
            showFeedback = showFeedback,
        )
    }
    /** Glyph or the dot changed what is held: the dot moves to that stop. */
    private val rotationChanged: () -> Unit = { placeDot() }

    private val dp get() = service.resources.displayMetrics.density
    private val screenW get() = service.resources.displayMetrics.widthPixels
    private val screenH get() = service.resources.displayMetrics.heightPixels
    private val wm get() = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun layout() = PillLayout(dp, ringDp, buttonDp, marginDp)

    /** Starts watching for Glyph being installed or removed, and the timers for the button's ring. Call once, when the service connects. */
    fun start() {
        watching = true
        timers.addListener(timersChanged)
        rotation?.addListener(rotationChanged)
        renderTimers()
        ContextCompat.registerReceiver(
            service, packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** The service is going away: stop watching Glyph. Call [hide] too, to take the pills down. */
    fun stop() {
        watching = false
        timers.removeListener(timersChanged)
        rotation?.removeListener(rotationChanged)
        handler.removeCallbacks(tickTimers)
        try { service.unregisterReceiver(packageReceiver) } catch (_: IllegalArgumentException) {}
        // Nothing left to redraw: the views go with hide().
        service.contentResolver.unregisterContentObserver(brightnessObserver)
        try { service.unregisterReceiver(dndReceiver) } catch (_: IllegalArgumentException) {}
        handler.removeCallbacks(settleSilent)
        handler.removeCallbacks(refreshBright)
    }

    /** Takes down every pill and whatever they have open. */
    fun hide() {
        hideBrightnessPill()
        hideVolumePill()
        hideGlyphPill()
        hideTimerPill()
        dot?.hide()
    }

    /** Closes what the pills have open (the preset track, the timer panel and the minutes card). Safe to call at any time. */
    fun hidePopups() {
        hideTrack()
        hideBrightTrack()
        hideTimerCards()
        dot?.let { if (it.busy) it.cancel() }
    }

    /**
     * Closes the rename card if it is open. Dictation starting calls this: the card's own
     * field cannot take dictated text, so it would land in the app behind, out of sight.
     */
    fun hideRenameCard() {
        if (renameCard != null) hideTimerCards()
    }

    /** True while the preset track, the timer panel or the minutes card is open. */
    fun popupsOpen(): Boolean = trackView != null || brightTrack != null || panel != null || ownCard != null || renameCard != null || dot?.live == true

    /** Fades the three pills to [alpha] over [durationMs], for dimming when idle; popups are never faded. */
    fun fade(alpha: Float, durationMs: Long) {
        for (view in listOf(pillView, brightView, glyphView, timerView)) view?.animate()?.alpha(alpha)?.setDuration(durationMs)?.start()
        dot?.fade(alpha, durationMs)
        pillAlpha = alpha
    }

    /** Hides the rotate dot while the rail slides, and brings it back once it settles. */
    fun concealDot(hidden: Boolean) { dot?.conceal(hidden) }

    /** While the rotate dot is held, the other pills dim a little so its arc reads. */
    private fun dimForDot(live: Boolean) {
        if (live) {
            hideTrack()
            hideBrightTrack()
            hideTimerCards()
        }
        val alpha = if (live) pillAlpha * DOT_DIM else pillAlpha
        for (view in listOf(pillView, brightView, glyphView, timerView)) view?.animate()?.alpha(alpha)?.setDuration(if (live) 150L else 300L)?.start()
        // The dial just closed: the idle clock starts again from here.
        if (!live) onActivity()
    }

    /** What [fade] last asked for, so a pill shown while dimmed starts dimmed. */
    private var pillAlpha = 1f

    /** How far the shown pills reach over and under the button's ring window, for [BubbleBounds]. */
    fun above(): Int = maxOf(layout().above(pillView != null, timerView != null, brightView != null), dot?.above() ?: 0)
    /** How far what is drawn over the button reaches past the top of the ring window: the Hide pill sits over that. */
    fun drawnAbove(): Int = maxOf(layout().drawnAbove(pillView != null, brightView != null), dot?.above() ?: Int.MIN_VALUE)
    fun below(): Int = maxOf(layout().below(glyphView != null, timerView != null), dot?.below() ?: 0)
    /** How far what is drawn under the button reaches past the bottom of the ring window: the Settings pill sits under that. */
    fun drawnBelow(): Int = maxOf(layout().drawnBelow(glyphView != null), dot?.below() ?: Int.MIN_VALUE)

    /** How far the timer pill reaches beside the button, toward the middle of the screen (0 when it is not there). */
    fun beside(): Int = layout().beside(timerView != null)

    /** Keeps the volume pill and track, and the Glyph pill, next to the button as it moves. */
    fun follow(wm: WindowManager, bubble: WindowManager.LayoutParams) {
        pillParams?.let {
            positionPill(it, bubble)
            wm.updateViewLayout(pillView, it)
        }
        trackParams?.let {
            positionTrack(it, bubble)
            wm.updateViewLayout(trackView, it)
        }
        brightParams?.let {
            positionBrightness(it, bubble)
            wm.updateViewLayout(brightView, it)
        }
        brightTrackParams?.let {
            positionBrightTrack(it, bubble)
            wm.updateViewLayout(brightTrack, it)
        }
        glyphParams?.let {
            positionGlyphPill(it, bubble)
            wm.updateViewLayout(glyphView, it)
        }
        timerParams?.let {
            positionTimerPill(it, bubble)
            wm.updateViewLayout(timerView, it)
        }
        placeTimerCards(bubble)
        dot?.place(bubble)
    }

    // --- Rotate dot ---

    /** Shows or hides the rotate dot to match the setting. Safe to call at any time; the service settles the button afterwards. */
    fun refreshRotateDot() {
        val dot = dot ?: return
        if (settings.rotateDotEnabled && !buttonsHidden()) {
            if (dot.showing) return
            dot.show()
            if (dot.showing) onPillAdded()
        } else {
            dot.hide()
        }
    }

    /** A pill came or went: the dot's arc grows or shrinks to clear the pills shown now. */
    private fun placeDot() {
        bubble()?.let { dot?.place(it) }
    }

    /** A pill was just added over the dot's window: raise the dot back over it, then let the service settle the button. */
    private fun pillAdded() {
        placeDot()
        dot?.raise()
        onPillAdded()
    }

    // --- Volume presets ---

    /** Shows or hides the volume and brightness pills to match their settings. Safe to call at any time. */
    fun refreshVolume() {
        if (settings.volumePillEnabled && !buttonsHidden()) showVolumePill() else hideVolumePill()
        if (settings.brightnessPillEnabled && !buttonsHidden()) showBrightnessPill() else hideBrightnessPill()
    }

    private fun showVolumePill() {
        if (pillView != null) return
        val bubble = bubble() ?: return
        val stacked = brightView != null
        val params = WindowManager.LayoutParams(
            (VolumePillView.W_DP * dp).toInt(),
            ((if (stacked) VolumePillView.STACKED_H_DP else VolumePillView.H_DP) * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionPill(params, bubble)
        val view = VolumePillView(service).apply {
            heightDp = if (brightView != null) VolumePillView.STACKED_H_DP else VolumePillView.H_DP
            update(volume.current())
            setOnClickListener {
                onActivity()
                when {
                    trackView != null -> hideTrack()
                    TrackReopen.opens(SystemClock.uptimeMillis(), trackClosedOutsideAt) -> showTrack()
                }
            }
        }
        view.alpha = pillAlpha
        watchFinger(view) { trackClosedOutsideAt }
        wm.addView(view, params)
        pillView = view
        pillParams = params
        // The brightness pill moves up a row, over the volume pill.
        restack()
        pillAdded()
        ContextCompat.registerReceiver(
            service, volumeReceiver,
            IntentFilter().apply {
                addAction(ACTION_VOLUME_CHANGED)
                addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun hideVolumePill() {
        hideTrack()
        val view = pillView ?: return
        try { service.unregisterReceiver(volumeReceiver) } catch (_: IllegalArgumentException) {}
        handler.removeCallbacks(refreshPill)
        wm.removeView(view)
        pillView = null
        pillParams = null
        // The brightness pill drops into the volume pill's place.
        restack()
        placeDot()
    }

    private fun showTrack() {
        if (trackView != null) return
        if (!volume.hasDndAccess) {
            showFeedback("Grant Do Not Disturb access in Voice Relay to use volume presets", 3000)
            return
        }
        hideTimerCards()
        hideBrightTrack()
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            (VTrackView.W_DP * dp).toInt(), (VTrackView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Outside touches are reported (to close the track) and still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionTrack(params, bubble)
        // Wire outside apply: there "handler" would be View.handler, not the timer's owner.
        // Every callback ignores a track that was already replaced; its events can still arrive.
        val view = VolumeTrackView(service)
        view.current = volume.current().preset?.ordinal ?: -1
        view.onTouch = { if (trackView === view) handler.removeCallbacks(closeTrack) }
        view.onLost = {
            // A V commits on MOVE; a later CANCEL must keep its brief post-pick close.
            if (trackView === view && !handler.hasCallbacks(closeTrack)) scheduleTrackClose(TRACK_IDLE_MS)
        }
        view.onCommit = { preset -> if (trackView === view) applyPreset(preset) }
        view.onTap = {
            if (trackView === view) {
                showFeedback("Taps do nothing. Draw a V: dip, slide, rise.", FEEDBACK_MS)
                scheduleTrackClose(TRACK_IDLE_MS)
            }
        }
        view.onCancel = {
            if (trackView === view) {
                showFeedback("Cancelled, nothing changed", FEEDBACK_MS)
                scheduleTrackClose(TRACK_IDLE_MS)
            }
        }
        view.onOutside = {
            if (trackView === view) {
                trackClosedOutsideAt = SystemClock.uptimeMillis()
                // UP may already have posted the pill click before this window got OUTSIDE.
                pillView?.cancelPendingInputEvents()
                hideTrack()
            }
        }
        wm.addView(view, params)
        trackView = view
        trackParams = params
        pillView?.open = true
        scheduleTrackClose(TRACK_IDLE_MS)
        onActivity()
    }

    /** Closes the preset track if it is open. Safe to call at any time. */
    fun hideTrack() {
        handler.removeCallbacks(closeTrack)
        val view = trackView ?: return
        wm.removeView(view)
        trackView = null
        trackParams = null
        pillView?.open = false
        onActivity()
    }

    private fun scheduleTrackClose(delayMs: Long) {
        handler.removeCallbacks(closeTrack)
        handler.postDelayed(closeTrack, delayMs)
    }

    private fun applyPreset(preset: VolumePreset) {
        handler.removeCallbacks(settleSilent)
        val error = volume.apply(preset)
        pillView?.update(volume.current())
        if (preset == VolumePreset.SILENT && error == null) handler.postDelayed(settleSilent, SETTLE_MS)
        if (error != null) {
            trackView?.showOn(volume.current().preset?.ordinal ?: -1)
            showFeedback(error, 3000)
        } else {
            val note = if (preset.dnd && !volume.exactTimer) " (ends within 10 min of the hour)" else ""
            // DND also puts the screen at its lowest, and leaves it there: nothing puts it back.
            val screen = if (preset.dnd) {
                BrightnessController.dimNote(brightness.apply(BrightnessStop.MIN))
            } else ""
            renderBrightness()
            showFeedback("${preset.label} applied$screen$note", FEEDBACK_MS)
        }
        scheduleTrackClose(TRACK_CLOSE_AFTER_APPLY_MS)
    }

    private fun positionPill(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        val spot = layout().volumePill(bubble.x, bubble.y, params.width, params.height)
        params.x = spot.x + slide()
        params.y = spot.y
    }

    private fun positionTrack(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        // Above the brightness pill when it is stacked over the volume pill, so both stay tappable.
        val spot = layout().track(bubble.x, bubble.y, params.width, params.height, screenW, row = if (brightView != null) 1 else 0)
        params.x = spot.x
        params.y = spot.y
    }

    // --- Brightness ---

    private fun brightnessNow(): BrightnessLevel = brightness.current(dndOn = volume.current() == PillState.DND)

    /** Redraws the brightness pill, and the track's filled stop, from the phone's settings. */
    private fun renderBrightness() {
        handler.removeCallbacks(refreshBright)
        val view = brightView ?: return
        val level = brightnessNow()
        view.update(level, brightness.canWrite)
        brightTrack?.current = level.stop?.ordinal ?: -1
    }

    private fun showBrightnessPill() {
        if (brightView != null) {
            // The permission may have been granted or taken away since: redraw to match.
            renderBrightness()
            return
        }
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            (BrightnessPillView.W_DP * dp).toInt(), (BrightnessPillView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionBrightness(params, bubble)
        val view = BrightnessPillView(service).apply {
            setOnClickListener {
                onActivity()
                when {
                    brightTrack != null -> hideBrightTrack()
                    TrackReopen.opens(SystemClock.uptimeMillis(), brightClosedOutsideAt) -> showBrightTrack()
                }
            }
        }
        view.alpha = pillAlpha
        watchFinger(view) { brightClosedOutsideAt }
        wm.addView(view, params)
        brightView = view
        brightParams = params
        renderBrightness()
        ContextCompat.registerReceiver(
            service, dndReceiver,
            IntentFilter(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // The volume pill's window shrinks to make room.
        restack()
        pillAdded()
        val resolver = service.contentResolver
        resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightnessObserver)
        resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, brightnessObserver)
    }

    private fun hideBrightnessPill() {
        hideBrightTrack()
        val view = brightView ?: return
        service.contentResolver.unregisterContentObserver(brightnessObserver)
        try { service.unregisterReceiver(dndReceiver) } catch (_: IllegalArgumentException) {}
        handler.removeCallbacks(refreshBright)
        wm.removeView(view)
        brightView = null
        brightParams = null
        // The volume pill's window grows back.
        restack()
        placeDot()
    }

    /**
     * The volume and brightness pills stack: under the brightness pill the volume pill's window
     * is shorter, so the two meet without overlapping, and the brightness pill sits a row up.
     */
    private fun restack() {
        val bubble = bubble() ?: return
        pillParams?.let { p ->
            val h = if (brightView != null) VolumePillView.STACKED_H_DP else VolumePillView.H_DP
            pillView?.heightDp = h
            p.height = (h * dp).toInt()
            positionPill(p, bubble)
            wm.updateViewLayout(pillView, p)
        }
        brightParams?.let { p ->
            positionBrightness(p, bubble)
            wm.updateViewLayout(brightView, p)
        }
    }

    private fun showBrightTrack() {
        if (brightTrack != null) return
        // The permission may have been granted since the pill was drawn: the dim goes with it.
        renderBrightness()
        if (!brightness.canWrite) {
            showFeedback(BrightnessController.GRANT, 3000)
            return
        }
        hideTrack()
        hideTimerCards()
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            (VTrackView.W_DP * dp).toInt(), (VTrackView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Outside touches are reported (to close the track) and still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionBrightTrack(params, bubble)
        // As with the volume track, every callback ignores a track that was already replaced.
        val view = BrightnessTrackView(service)
        view.current = brightnessNow().stop?.ordinal ?: -1
        view.onTouch = { if (brightTrack === view) handler.removeCallbacks(closeBrightTrack) }
        view.onLost = {
            if (brightTrack === view && !handler.hasCallbacks(closeBrightTrack)) scheduleBrightClose(TRACK_IDLE_MS)
        }
        view.onCommit = { stop -> if (brightTrack === view) applyBrightness(stop) }
        view.onTap = {
            if (brightTrack === view) {
                showFeedback("Taps do nothing. Draw a V: dip, slide, rise.", FEEDBACK_MS)
                scheduleBrightClose(TRACK_IDLE_MS)
            }
        }
        view.onCancel = {
            if (brightTrack === view) {
                showFeedback("Cancelled, nothing changed", FEEDBACK_MS)
                scheduleBrightClose(TRACK_IDLE_MS)
            }
        }
        view.onOutside = {
            if (brightTrack === view) {
                brightClosedOutsideAt = SystemClock.uptimeMillis()
                // UP may already have posted the pill click before this window got OUTSIDE.
                brightView?.cancelPendingInputEvents()
                hideBrightTrack()
            }
        }
        wm.addView(view, params)
        brightTrack = view
        brightTrackParams = params
        brightView?.open = true
        scheduleBrightClose(TRACK_IDLE_MS)
        onActivity()
    }

    /** Closes the brightness track if it is open. Safe to call at any time. */
    private fun hideBrightTrack() {
        handler.removeCallbacks(closeBrightTrack)
        val view = brightTrack ?: return
        wm.removeView(view)
        brightTrack = null
        brightTrackParams = null
        brightView?.open = false
        onActivity()
    }

    private fun scheduleBrightClose(delayMs: Long) {
        handler.removeCallbacks(closeBrightTrack)
        handler.postDelayed(closeBrightTrack, delayMs)
    }

    private fun applyBrightness(stop: BrightnessStop) {
        val error = brightness.apply(stop)
        renderBrightness()
        showFeedback(error ?: "Brightness ${stop.label}", if (error != null) 3000 else FEEDBACK_MS)
        scheduleBrightClose(TRACK_CLOSE_AFTER_APPLY_MS)
    }

    private fun positionBrightness(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        val spot = layout().brightnessPill(bubble.x, bubble.y, params.width, params.height, volumeShown = pillView != null)
        params.x = spot.x + slide()
        params.y = spot.y
    }

    private fun positionBrightTrack(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        val spot = layout().track(bubble.x, bubble.y, params.width, params.height, screenW, row = if (pillView != null) 1 else 0)
        params.x = spot.x
        params.y = spot.y
    }

    // --- Glyph pill ---

    /**
     * Shows the Glyph pill when the setting is on and Glyph is installed (or the built-in
     * canvas is on, which needs no Glyph app), else hides it. Safe to call at any time.
     */
    fun refreshGlyph() {
        val canvasThere = settings.glyphBuiltIn || GlyphPillView.glyphInstalled(service)
        if (settings.glyphPillEnabled && !buttonsHidden() && canvasThere) showGlyphPill() else hideGlyphPill()
    }

    private fun showGlyphPill() {
        if (glyphView != null) return
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            (GlyphPillView.W_DP * dp).toInt(), (GlyphPillView.H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionGlyphPill(params, bubble)
        val view = GlyphPillView(service).apply { onFire = { openGlyph() } }
        view.alpha = pillAlpha
        watchFinger(view)
        wm.addView(view, params)
        glyphView = view
        glyphParams = params
        pillAdded()
    }

    private fun hideGlyphPill() {
        val view = glyphView ?: return
        wm.removeView(view)
        glyphView = null
        glyphParams = null
        placeDot()
    }

    /**
     * Opens Glyph's canvas in its own task, over whatever is on screen: the built-in one
     * when [AppSettings.glyphBuiltIn] is on, else the Glyph app's.
     */
    private fun openGlyph() {
        onActivity()
        hidePopups()
        if (settings.glyphBuiltIn) {
            service.startActivity(
                Intent(service, CanvasActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
            glyphView?.sparkle()
            return
        }
        try {
            service.startActivity(GlyphPillView.openCanvasIntent())
            glyphView?.sparkle()
        } catch (e: android.content.ActivityNotFoundException) {
            Log.w(TAG, "Glyph canvas not found", e)
            showFeedback("Glyph is not installed", FEEDBACK_MS)
            refreshGlyph()
        }
    }

    private fun positionGlyphPill(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        val spot = layout().glyphPill(bubble.x, bubble.y, params.width, params.height, screenH)
        params.x = spot.x + slide()
        params.y = spot.y
    }

    // --- Timer pill ---

    /** Shows or hides the timer pill to match the setting. Safe to call at any time; the service settles the button afterwards. */
    fun refreshTimer() {
        if (settings.timerPillEnabled && !buttonsHidden()) showTimerPill() else hideTimerPill()
    }

    private fun showTimerPill() {
        if (timerView != null) return
        val bubble = bubble() ?: return
        val params = WindowManager.LayoutParams(
            (PillLayout.TIMER_W_DP * dp).toInt(), (PillLayout.TIMER_H_DP * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val view = TimerPillView(service).apply {
            onTap = { pressedAt ->
                onActivity()
                when {
                    panel != null || ownCard != null || renameCard != null -> hideTimerCards()
                    TrackReopen.opens(pressedAt, panelClosedOutsideAt) -> {
                        hidePopups()
                        showPanel()
                    }
                }
            }
        }
        timerView = view
        timerParams = params
        positionTimerPill(params, bubble)
        view.alpha = pillAlpha
        watchFinger(view)
        wm.addView(view, params)
        renderTimers()
        pillAdded()
    }

    private fun hideTimerPill() {
        val view = timerView ?: return
        // The tick keeps going (slower) while a timer runs: the button's gold arc still shows it.
        hideTimerCards()
        wm.removeView(view)
        timerView = null
        timerParams = null
        placeDot()
        // Without the pill the ring shows a finished timer only while it rings.
        if (watching) renderTimers()
    }

    private fun positionTimerPill(params: WindowManager.LayoutParams, bubble: WindowManager.LayoutParams) {
        val layout = layout()
        val spot = layout.timerPill(bubble.x, bubble.y, params.width, params.height, screenW, screenH)
        params.x = spot.x + slide()
        params.y = spot.y
        timerView?.onRight = layout.onRight(bubble.x, screenW)
    }

    /**
     * Redraws the pill, the panel's list and the button's gold arc from the timers as they
     * are now, and keeps ticking while one runs (slower when only the button's ring shows it).
     */
    private fun renderTimers() {
        handler.removeCallbacks(tickTimers)
        // The alarm rings a timer on time; this catches one whose alarm Android held back.
        timers.checkDue()
        val now = System.currentTimeMillis()
        val sorted = timers.timers()
        // The timer being renamed was stopped or dismissed meanwhile: nothing left to rename.
        if (renameCard != null && sorted.none { it.id == renameId }) hideTimerCards()
        val view = timerView
        onTimers(sorted.firstOrNull { !it.done(now) }?.fractionLeft(now), TimerText.ringDone(sorted, now, view != null, timers::ringsSince))
        if (view == null) {
            val goldEndsIn = TimerText.ringDoneEndsIn(sorted, now, pillShown = false, timers::ringsSince)
            when {
                sorted.any { !it.done(now) } -> handler.postDelayed(tickTimers, RING_TICK_MS)
                // Without the pill a finished timer shows on the ring only while it rings: take it off then.
                // Looked at now and then too: a ring's notification can go away without telling us.
                goldEndsIn != null -> handler.postDelayed(tickTimers, goldEndsIn.coerceAtMost(GOLD_RECHECK_MS))
            }
            return
        }
        view.update(TimerText.face(sorted, now), TimerText.describe(sorted, now))
        panel?.let { p ->
            p.list.show(sorted, now)
            bubble()?.let { placeTimerCards(it) }
        }
        if (sorted.any { !it.done(now) }) handler.postDelayed(tickTimers, TIMER_TICK_MS)
    }

    private fun startTimer(minutes: Int) {
        val seconds = TimerText.clampMinutes(minutes) * 60L
        timers.start(seconds)
        timerView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        showFeedback(TimerText.started(seconds), TIMER_FEEDBACK_MS)
    }

    private fun stopTimer(id: Int) {
        val now = System.currentTimeMillis()
        val stopped = timers.stop(id) ?: return
        showFeedback(TimerText.stopped(stopped, now), TIMER_FEEDBACK_MS)
    }

    /** Opens the timer panel: the running timers over the timer track. */
    private fun showPanel() {
        if (panel != null) return
        val bubble = bubble() ?: return
        val view = TimerPanel(service, settings.timerSayStop).apply {
            onOutside = { if (panel === this) timerPopupDismissed() }
            list.onPlus = { id -> timers.addMinute(id) }
            list.onStop = { id -> stopTimer(id) }
            list.onRename = { id ->
                hideTimerCards()
                showRenameCard(id)
            }
            list.onRenameVoice = { id ->
                hideTimerCards()
                onRenameVoice(id)
            }
            // Read here, not on every tick: the key check is a decrypt.
            list.icons = TimerRename.icons(settings.timerRename, settings.timerRename && openAiKeySet())
            // As many rows as the screen has room for under the track (few in landscape), six at most.
            list.maxRows = ((screenH / dp).toInt() - 2 * PillLayout.TIMER_CARD_MARGIN_DP - TimerListCard.EXTRA_DP -
                TimerPanel.GAP_DP - VTrackView.H_DP) / TimerListCard.rowDp(list.icons)
            list.show(timers.timers(), System.currentTimeMillis())
            track.onStart = { minutes ->
                startTimer(minutes)
                closePanelSoon { hideTimerCards() }
            }
            track.onOwn = { closePanelSoon { hideTimerCards(); showOwnCard() } }
            track.onSay = { closePanelSoon { hideTimerCards(); onSayTimer() } }
            track.onTap = { showFeedback("Taps do nothing. Draw a V: dip, slide to a time, rise.", FEEDBACK_MS) }
            track.onCancel = { showFeedback("Cancelled, no timer started", FEEDBACK_MS) }
        }
        val params = cardParams(
            TimerPanel.W_DP,
            // Outside touches are reported (to close the panel) and still reach the app.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        )
        panel = view
        panelParams = params
        placeTimerCards(bubble, update = false)
        wm.addView(view, params)
        timerView?.active = true
        onActivity()
    }

    /** After a V on the track: [then] runs a moment later, so the picked stop shows lit first. */
    private fun closePanelSoon(then: () -> Unit) {
        afterPick?.let { handler.removeCallbacks(it) }
        val run = Runnable {
            afterPick = null
            then()
        }
        afterPick = run
        handler.postDelayed(run, TIMER_CLOSE_AFTER_PICK_MS)
    }

    private fun showOwnCard() {
        if (ownCard != null) return
        val bubble = bubble() ?: return
        val card = TimerOwnCard(service, ownMinutes).apply {
            onStart = { minutes ->
                ownMinutes = minutes
                hideTimerCards()
                startTimer(minutes)
            }
            onCancel = { if (ownCard === this) timerPopupDismissed() }
        }
        // Focusable, so the minutes can be typed; touches outside still reach the app and close the card.
        val params = cardParams(
            TimerOwnCard.W_DP,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        ownCard = card
        ownParams = params
        placeTimerCards(bubble, update = false)
        wm.addView(card, params)
        timerView?.active = true
        onActivity()
    }

    /** Opens the card that renames timer [id], with the keyboard up: the pencil was tapped to type. */
    private fun showRenameCard(id: Int) {
        if (renameCard != null) return
        val bubble = bubble() ?: return
        val timer = timers.timers().firstOrNull { it.id == id } ?: return
        val card = TimerRenameCard(service, timer.label).apply {
            onSave = { name ->
                hideTimerCards()
                // Gone meanwhile, or the name was blank or the same: just close.
                timers.rename(id, name)?.let { showFeedback(TimerRename.renamed(it.label), TIMER_FEEDBACK_MS) }
            }
            onCancel = { if (renameCard === this) timerPopupDismissed() }
        }
        // Focusable, so the name can be typed. Touches outside still reach the app; they close
        // the card once the keyboard is hidden (while it is up, its keys are outside touches too).
        val params = cardParams(
            TimerRenameCard.W_DP,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        renameCard = card
        renameParams = params
        renameId = id
        placeTimerCards(bubble, update = false)
        wm.addView(card, params)
        card.post { if (renameCard === card) card.startTyping() }
        timerView?.active = true
        onActivity()
    }

    private fun cardParams(widthDp: Int, flags: Int) = WindowManager.LayoutParams(
        minOf((widthDp * dp).toInt(), screenW - 2 * (PillLayout.TIMER_CARD_MARGIN_DP * dp).toInt()),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** A touch outside the panel or either editor may also be a press on the timer pill. */
    private fun timerPopupDismissed() {
        panelClosedOutsideAt = SystemClock.uptimeMillis()
        hideTimerCards()
    }

    /** Closes the timer panel, the "your own time" card and the rename card. Safe to call at any time. */
    private fun hideTimerCards() {
        afterPick?.let { handler.removeCallbacks(it) }
        afterPick = null
        val wasOpen = panel != null || ownCard != null || renameCard != null
        panel?.let { wm.removeView(it) }
        panel = null
        panelParams = null
        ownCard?.let { wm.removeView(it) }
        ownCard = null
        ownParams = null
        renameCard?.let { wm.removeView(it) }
        renameCard = null
        renameParams = null
        renameId = -1
        timerView?.active = false
        // Last, so whoever hears it sees the panel and cards already gone.
        if (wasOpen) onActivity()
    }

    /** Puts the panel or the card beside the button, measured first so its bottom lands on the button's top. */
    private fun placeTimerCards(bubble: WindowManager.LayoutParams, update: Boolean = true) {
        placeCard(panel, panelParams, bubble, update)
        placeCard(ownCard, ownParams, bubble, update)
        placeCard(renameCard, renameParams, bubble, update)
    }

    private fun placeCard(card: View?, params: WindowManager.LayoutParams?, bubble: WindowManager.LayoutParams, update: Boolean) {
        if (card == null || params == null) return
        card.measure(
            View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val spot = layout().timerPanel(bubble.x, bubble.y, params.width, card.measuredHeight, screenW, screenH)
        if (spot.x == params.x && spot.y == params.y) return
        params.x = spot.x
        params.y = spot.y
        if (update) wm.updateViewLayout(card, params)
    }

    private companion object {
        const val TAG = "VoiceRelay"
        const val TIMER_TICK_MS = 250L
        /** With no timer pill, only the button's gold arc moves: once a second is plenty. */
        const val RING_TICK_MS = 1000L
        const val GOLD_RECHECK_MS = 15_000L
        const val TIMER_FEEDBACK_MS = 2400L
        /** How long the timer panel stays after a V picks a stop, so the lit stop shows. */
        const val TIMER_CLOSE_AFTER_PICK_MS = 350L
        /** The service's default feedback duration, for the messages that used it. */
        const val FEEDBACK_MS = 2000L
        /** An open track closes itself after this long untouched, so it cannot linger under a pocket. */
        const val TRACK_IDLE_MS = 6000L
        const val TRACK_CLOSE_AFTER_APPLY_MS = 700L
        /** How long after picking Silent it is checked once more. */
        private const val SETTLE_MS = 600L
        const val PILL_REFRESH_MS = 150L
        /** How far the other pills fade while the rotate dot is held. */
        const val DOT_DIM = 0.55f
        const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
