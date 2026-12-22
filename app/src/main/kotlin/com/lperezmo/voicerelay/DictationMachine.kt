package com.lperezmo.voicerelay

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs one dictation at a time for the floating button:
 *
 *   IDLE --tap--> RECORDING --tap--> WORKING --text--> IDLE
 *                                        \--network error--> RETRY
 *   RETRY --tap--> WORKING (same audio)   RETRY --long-press, then tap "Discard"--> IDLE
 *   IDLE --long-press--> WORKING (grammar fix of the selection or focused field) --> IDLE
 *
 * A recording is saved to disk (pending) before it is uploaded and removed once
 * it is transcribed, so a failed one comes back in RETRY even after the service
 * restarts (an app update, a crash, a reboot).
 *
 * While the phone is locked, recordings are capped by [LockScreenLimits]. After
 * text lands in a field, the feedback bubble offers undo for a few seconds.
 *
 * Holds no Android types: the service supplies the microphone, the network, the
 * text field and the button through [Effects], and the main thread through
 * [Effects.post] and the [main] dispatcher. Every event and callback runs on the
 * main thread.
 */
class DictationMachine(
    private val fx: Effects,
    /** Two taps on the idle button whose gap is at most this long start a recording. */
    private val doubleTapTimeoutMs: Long,
    main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    private val lockLimits: LockScreenLimits = LockScreenLimits(),
) {
    enum class State { IDLE, RECORDING, WORKING, RETRY }

    /**
     * How the feedback bubble is drawn: a notice that can wrap, a tappable undo
     * chip, or a red box that confirms something destructive when tapped.
     */
    enum class Fb { NOTICE, ACTION, CONFIRM }

    /** The microphone ([Recorder]). Its callbacks fire on the capture thread. */
    interface Mic {
        /** Throws SecurityException without the permission, IllegalStateException if the mic is unavailable. */
        fun start()
        fun stop(): ByteArray
        val elapsedSeconds: Double
        val maxSeconds: Int
        fun capAt(seconds: Int)
    }

    /** A live transcription stream ([LiveTranscription]), already started. */
    interface LiveSession {
        var onDelta: ((String) -> Unit)?
        fun append(chunk: ByteArray, length: Int)
        /** Blocking. */
        fun finish(): OpenAiClient.Result
        fun cancel()
    }

    /** Words typed into the field while talking ([TextInjector.LiveDraft]). */
    interface Draft {
        val typed: Int
        fun update(text: String): Boolean
        fun finish(text: String): Boolean
    }

    interface GrammarFix {
        /** What to tell the user before a grammar fix can run, or null when the key it needs is set. */
        fun missingKey(): String?
        fun cleaner(): DictationPipeline.Cleaner
    }

    /** The text a grammar fix applies to ([TextInjector.FieldRange]). */
    interface FixTarget {
        val text: String
        fun replace(replacement: String): Boolean
    }

    /** A paired computer that types the text instead of this phone ([ComputerClient]). */
    interface ComputerTarget {
        val name: String
        /** Blocking. Null when the computer typed [text], else what went wrong, ready to show. */
        fun type(text: String): String?
    }

    interface Effects {
        // Settings and keys. Read at the moment the machine needs them.
        fun apiKey(): String
        fun isLocked(): Boolean
        fun liveTranscriptionEnabled(): Boolean

        // Audio.
        fun startLiveSession(apiKey: String): LiveSession
        fun newMic(maxSeconds: Int, onLimit: () -> Unit, onChunk: ((ByteArray, Int) -> Unit)?, onError: () -> Unit): Mic
        fun prewarm(apiKey: String)
        /** AAC, or WAV when the encoder fails. Blocking. */
        fun encode(pcm: ByteArray, seconds: Double): OpenAiClient.Audio

        // The recording kept on disk for a retry. Blocking.
        /** [locked]: sent from the lock screen, so it never goes to a computer. */
        fun savePending(audio: OpenAiClient.Audio, locked: Boolean)
        fun loadPending(): OpenAiClient.Audio?
        fun pendingLocked(): Boolean
        fun clearPending()

        // Requests. The transcriber counts its own usage.
        fun standardTranscriber(apiKey: String): DictationPipeline.Transcriber
        fun recordLiveUsage(seconds: Double)
        /** The dictation cleanup, or null when it is off. */
        fun dictationCleaner(): DictationPipeline.Cleaner?
        /** The text service behind one grammar fix ([TextService]). */
        fun grammarFix(): GrammarFix

        // The text field.
        fun rememberFocus()
        fun forgetSnapshot()
        fun beginDraft(): Draft?
        fun readFixTarget(): FixTarget?
        suspend fun inject(text: String): TextInjector.Outcome
        fun copyToClipboard(text: String)
        /** Whether the field the text would land in on this phone is a password field. */
        fun targetIsPassword(): Boolean = false
        /**
         * A dictation's final [text], wherever it is about to go, for the recent-dictations list.
         * [locked]: it was sent from the lock screen.
         */
        fun remember(text: String, locked: Boolean) {}
        /** The computer dictation is typed on, or null for this phone. */
        fun computer(): ComputerTarget? = null
        val canUndo: Boolean
        fun undo(): TextInjector.UndoResult

        // The button.
        fun showState(state: State)
        fun showFeedback(text: String, durationMs: Long = 2000, style: Fb = Fb.NOTICE, onClick: (() -> Unit)? = null)
        fun haptic()
        /** The text landed in the field (inserted or pasted): the button flashes. */
        fun delivered() {}

        // The main thread.
        fun post(block: Runnable)
        fun postDelayed(block: Runnable, delayMs: Long)
        fun removeCallbacks(block: Runnable)
        fun hasCallbacks(block: Runnable): Boolean

        fun logInfo(message: String)
        fun logWarn(message: String)
        fun logError(message: String)
    }

    var state = State.IDLE
        private set
    /** When the last tap on the idle button lifted, for pairing two taps into a start. */
    private var lastIdleTapAt = 0L
    /**
     * Anything a dictation or grammar fix throws ends here instead of crashing the
     * process, which would also take the floating button and the wake word down.
     */
    private val crashGuard = CoroutineExceptionHandler { context, e ->
        fx.logError("Unexpected failure: ${e.javaClass.simpleName}: ${e.message}")
        val failed = context[Job]
        fx.post {
            // Work given up on can fail later; only the current work may end the dictation.
            if (state != State.WORKING || failed !== work) return@post
            val kept = keepWorkRecording() ?: pendingAudio
            endWork()
            if (kept != null) {
                keepForRetry(kept)
                setState(State.RETRY)
                fx.showFeedback("Something went wrong\nRecording saved. Tap to retry, hold to discard", 6000)
            } else {
                setState(State.IDLE)
                fx.showFeedback("Something went wrong (${e.javaClass.simpleName})", 4000)
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + main + crashGuard)
    private var work: Job? = null
    /** The recording [work] is uploading (standard mode), so giving up on it can keep it for a retry. */
    private var workAudio: OpenAiClient.Audio? = null
    /**
     * The raw recording [work] holds only in memory (while it is encoded, or while a
     * live session finishes), so giving up on it, a crash or a destroy can still keep it.
     */
    private var workPcm: ByteArray? = null
    /** The live session [work] is waiting on, and the words it typed, so giving up can drop the one and keep the other. */
    private var workSession: LiveSession? = null
    private var workDraft: Draft? = null
    /** Set when [work] is given up, for the transcriber on the IO thread: no fallback upload or cleanup after that. */
    private var workGivenUp: AtomicBoolean? = null
    /** Whether a long-press may give up on [work]. */
    private var workCancellable = false
    /** Saves and clears of the pending recording can come from two IO threads at once (a fallback upload and a give-up). */
    private val pendingLock = Any()
    private var recorder: Mic? = null
    /** The live transcription stream for the current recording, in live mode. */
    private var live: LiveSession? = null
    /** Words typed into the field while talking (live mode), and what has been heard so far. */
    private var draft: Draft? = null
    private var pendingDraft: Draft? = null
    private val partial = StringBuilder()
    /** Field updates are batched: at most one every [DRAFT_INTERVAL_MS]. */
    private val draftTick = Runnable { draft?.update(partial.toString().trim()) }
    /** Audio of the last failed dictation, kept until it is sent or discarded. Read on IO threads to skip stale saves. */
    @Volatile private var pendingAudio: OpenAiClient.Audio? = null
    /**
     * The tap that sent the dictation now in [work] or waiting for a retry was on the lock
     * screen ([destroy] decides for one that was never sent). Kept with the recording, on disk
     * too, so unlocking and retrying it does not type it on a computer.
     */
    @Volatile private var sentLocked = false
    /** The recording last written to disk, so [destroy] can tell what still needs saving. */
    @Volatile private var savedOnDisk: OpenAiClient.Audio? = null
    /**
     * How many reads of the saved recording [restorePending] has in flight (a few ms
     * after the service starts). Nothing starts until they are done, so a new
     * dictation's save cannot overwrite a recording that was never offered for a retry.
     */
    private var restoring = 0
    /** Whether the running recording is one of the counted locked ones, to give back if it is too short. */
    private var countedLocked = false

    // --- Events ---

    /**
     * Starting a recording takes a double tap, so a stray finger brushing the
     * button does nothing. Stopping, retrying and the long-press stay one touch.
     */
    fun onTap(downAt: Long, upAt: Long) {
        when (state) {
            // While the saved recording is read, a tap only counts toward the next double tap.
            State.IDLE -> if (restoring > 0) {
                lastIdleTapAt = upAt
            } else if (downAt - lastIdleTapAt <= doubleTapTimeoutMs) {
                lastIdleTapAt = 0L
                startRecording()
            } else {
                lastIdleTapAt = upAt
            }
            State.RECORDING -> stopAndProcess()
            State.WORKING -> {}
            State.RETRY -> pendingAudio?.let { retry(it) } ?: setState(State.IDLE)
        }
    }

    fun onLongPress() {
        if (state == State.IDLE && restoring > 0) return
        when (state) {
            State.IDLE -> fixFocusedText()
            State.RETRY -> {
                val length = pendingAudio?.let { " ${clock(it.seconds)}" } ?: ""
                fx.showFeedback("Discard the$length recording? Tap here to discard it", CONFIRM_WINDOW_MS, Fb.CONFIRM) {
                    if (state == State.RETRY) discardPending()
                }
            }
            State.WORKING -> cancelWork()
            else -> {}
        }
    }

    /** The buttons are being hidden: a running recording is finished and sent. */
    fun finishRecording() {
        if (state == State.RECORDING) stopAndProcess()
    }

    /** Locking mid-dictation caps the running recording. */
    fun onScreenOff() {
        recorder?.let { it.capAt(lockLimits.capWhenLocked(it.elapsedSeconds)) }
    }

    /** Unlock resets the locked-recording count. */
    fun onUnlock() = lockLimits.onUnlock()

    /** A recording that never got transcribed before the service stopped goes back to RETRY. */
    fun restorePending() {
        restoring++
        scope.launch {
            val (audio, locked) = try {
                withContext(io) { fx.loadPending() to fx.pendingLocked() }
            } finally {
                restoring--
            }
            if (audio == null || state != State.IDLE) return@launch
            sentLocked = locked
            fx.logInfo("Restored a pending %.1f s recording".format(audio.seconds))
            pendingAudio = audio
            setState(State.RETRY)
            fx.showFeedback("A ${clock(audio.seconds)} recording was not transcribed\nTap to retry, hold to discard", 6000)
        }
    }

    /** The service is going away. A recording in progress is kept for a retry instead of thrown away. */
    fun destroy() {
        val recorded = recorder?.stop()?.takeIf { Recorder.durationSeconds(it) >= MIN_CLIP_SECONDS }?.let { wav(it) }
        recorder = null
        live?.cancel()
        workSession?.cancel()
        // Nobody sent this one, so it counts as a lock screen recording if the phone is locked now or
        // was when it started. Without this it would keep the mark of the recording before it.
        // If Android cannot say, it counts as locked: the recording must be saved either way.
        if (recorded != null) sentLocked = countedLocked || try { fx.isLocked() } catch (_: RuntimeException) { true }
        // The newest recording, saved now unless it is already on disk: saves that were
        // launched but have not run yet are dropped with the scope below.
        val keep = recorded ?: keepWorkRecording() ?: pendingAudio?.takeIf { state == State.RETRY }
        if (keep != null && keep !== savedOnDisk) savePending(keep)
        scope.cancel()
    }

    // --- Transitions ---

    /**
     * Gives up on a transcription or grammar fix that is taking too long. The
     * recording is already on disk, so it becomes a retry. The request itself is
     * left to finish or time out in the background; its answer is ignored.
     */
    private fun cancelWork() {
        if (!workCancellable) return
        work?.cancel()
        workGivenUp?.set(true)
        workSession?.cancel()
        fx.haptic()
        val kept = keepWorkRecording()
        val typed = workDraft
        endWork()
        if (kept != null) {
            keepForRetry(kept)
            pendingDraft = typed
            setState(State.RETRY)
            fx.showFeedback("Stopped\nRecording saved. Tap to retry, hold to discard", 5000)
        } else {
            setState(State.IDLE)
            fx.showFeedback("Cancelled")
        }
    }

    private fun discardPending() {
        pendingAudio = null
        pendingDraft = null
        // Only if nothing was kept since: a later recording's file must not be deleted.
        scope.launch(io) { synchronized(pendingLock) { if (pendingAudio == null) clearPending() } }
        setState(State.IDLE)
        fx.showFeedback("Recording discarded")
    }

    private fun startRecording() {
        // Read once: each read is a Keystore decrypt, and it runs before the mic opens.
        val apiKey = fx.apiKey()
        if (apiKey.isBlank()) {
            fx.showFeedback("Set your OpenAI API key in Voice Relay", 3000)
            return
        }
        val decision = lockLimits.onStart(fx.isLocked(), MAX_SECONDS)
        if (decision !is LockScreenLimits.Decision.Allow) {
            fx.showFeedback("Unlock your phone to keep dictating (${lockLimits.maxRecordings} locked recordings used)", 3500)
            return
        }
        val session = if (fx.liveTranscriptionEnabled()) fx.startLiveSession(apiKey) else null
        val rec = fx.newMic(
            decision.maxSeconds,
            onLimit = { fx.post { if (state == State.RECORDING) stopAndProcess(hitLimit = true) } },
            onChunk = session?.let { s -> { chunk, n -> s.append(chunk, n) } },
            onError = {
                fx.post {
                    if (state != State.RECORDING) return@post
                    val heard = (recorder?.elapsedSeconds ?: 0.0) >= MIN_CLIP_SECONDS
                    stopAndProcess()
                    fx.showFeedback(
                        if (heard) "The microphone stopped. Transcribing what was recorded"
                        else "The microphone stopped working. Try again",
                        3500,
                    )
                }
            },
        )
        try {
            rec.start()
        } catch (_: SecurityException) {
            session?.cancel()
            if (decision.remaining != null) lockLimits.refund()
            fx.showFeedback("Grant microphone access in Voice Relay", 3000)
            return
        } catch (e: IllegalStateException) {
            session?.cancel()
            if (decision.remaining != null) lockLimits.refund()
            fx.showFeedback(e.message ?: "Microphone unavailable", 3000)
            return
        }
        recorder = rec
        live = session
        countedLocked = decision.remaining != null
        setState(State.RECORDING)
        fx.rememberFocus()
        if (session != null) startLiveTyping(session)
        fx.prewarm(apiKey)
        decision.remaining?.let { left ->
            fx.showFeedback("Phone locked: stops after ${decision.maxSeconds / 60} min, $left more before you must unlock", 3000)
        }
    }

    /** Types recognized words into the focused field as they arrive. */
    private fun startLiveTyping(session: LiveSession) {
        partial.clear()
        pendingDraft = null
        // Words for a computer are sent once, when they are final: nothing is typed on the phone.
        val toComputer = fx.computer() != null
        draft = if (toComputer) null else fx.beginDraft()
        fx.logInfo("Live typing: ${if (toComputer) "off, the text goes to a computer" else if (draft != null) "into the focused field" else "no editable field"}")
        session.onDelta = { piece ->
            fx.post {
                partial.append(piece)
                if (draft != null && !fx.hasCallbacks(draftTick)) fx.postDelayed(draftTick, DRAFT_INTERVAL_MS)
            }
        }
    }

    private fun stopAndProcess(hitLimit: Boolean = false) {
        val rec = recorder
        val counted = countedLocked
        countedLocked = false
        val pcm = rec?.stop() ?: ByteArray(0)
        recorder = null
        val session = live
        live = null
        val typed = draft
        draft = null
        fx.removeCallbacks(draftTick)
        // Everything heard so far goes into the field now, before the final text.
        typed?.update(partial.toString().trim())
        if (Recorder.durationSeconds(pcm) < MIN_CLIP_SECONDS) {
            typed?.update("")
            refund(counted)
            session?.cancel()
            fx.forgetSnapshot()
            setState(State.IDLE)
            fx.showFeedback("Too short, nothing sent")
            return
        }
        if (hitLimit && rec != null) {
            fx.showFeedback("Stopped at the ${rec.maxSeconds / 60} min limit, transcribing", 2500)
        }
        setState(State.WORKING)
        // Whoever stopped it decides where it goes, not whether the phone locked since.
        val locked = fx.isLocked()
        sentLocked = locked
        val seconds = Recorder.durationSeconds(pcm)
        fx.logInfo("Recorded %.1f s (%s)".format(seconds, if (session != null) "live" else "standard"))
        if (session != null) {
            process(OpenAiClient.Audio(ByteArray(0), "live-stream", "audio/pcm", seconds), session, pcm, typed, locked)
        } else {
            launchWork(pcm = pcm) { process(withContext(cpu) { fx.encode(pcm, seconds) }, locked = locked) }
        }
    }

    /**
     * The recording [work] is handling: the upload's file, or the raw recording held
     * in memory, as WAV (no encode on the way out). [keepForRetry] saves it.
     */
    private fun keepWorkRecording(): OpenAiClient.Audio? = workAudio ?: workPcm?.let { wav(it) }

    /**
     * Makes [kept] the recording waiting for a retry and saves it, unless it is the one
     * already waiting. The save is skipped if, by the time it runs, the recording was
     * discarded or replaced, so a late save cannot bring back what the user threw away.
     * The upload's file is saved again too, in case the upload was given up before its
     * own save ran.
     */
    private fun keepForRetry(kept: OpenAiClient.Audio) {
        val alreadyWaiting = kept === pendingAudio
        pendingAudio = kept
        if (!alreadyWaiting) scope.launch(io) { savePending(kept, unless = { pendingAudio !== kept }) }
    }

    /**
     * Starts [block] as the current [work], with what giving it up, a crash or a destroy
     * needs to keep the recording. The only place [work] is set. Started after it is
     * assigned, so work that starts more work cannot have its own job written over it.
     */
    private fun launchWork(
        audio: OpenAiClient.Audio? = null,
        pcm: ByteArray? = null,
        session: LiveSession? = null,
        draft: Draft? = null,
        givenUp: AtomicBoolean? = null,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        workAudio = audio
        workPcm = pcm
        workSession = session
        workDraft = draft
        workGivenUp = givenUp
        workCancellable = true
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        work = job
        job.start()
    }

    /**
     * Sends [audio] again. A WAV, kept as is when a dictation was given up, crashed or
     * was destroyed, is encoded first (about a tenth of the size), and the encoded file
     * replaces it as the recording waiting for a retry.
     */
    private fun retry(audio: OpenAiClient.Audio) {
        val draft = pendingDraft
        // Sent from the lock screen once: unlocking does not let it reach a computer.
        val locked = fx.isLocked() || sentLocked
        sentLocked = locked
        if (audio.mime != WAV_MIME) return process(audio, draft = draft, locked = locked)
        setState(State.WORKING)
        launchWork(audio = audio, draft = draft) {
            val encoded = withContext(cpu) {
                fx.encode(audio.bytes.copyOfRange(WAV_HEADER_BYTES, audio.bytes.size), audio.seconds)
            }
            // The encoder failed and fell back to WAV: send the one already kept.
            if (encoded.mime == WAV_MIME) return@launchWork process(audio, draft = draft, locked = locked)
            withContext(io) { savePending(encoded, unless = { pendingAudio !== audio }) }
            if (pendingAudio === audio) pendingAudio = encoded
            process(encoded, draft = draft, locked = locked)
        }
    }

    /** The work is over (done, failed or given up): nothing is left to cancel or keep. */
    private fun endWork() {
        workAudio = null
        workPcm = null
        workSession = null
        workDraft = null
        workGivenUp = null
        workCancellable = false
    }

    private fun wav(pcm: ByteArray) = OpenAiClient.Audio.wav(WavWriter.encode(pcm), Recorder.durationSeconds(pcm))

    /**
     * Transcribe and clean up [audio]. With a [session] (live mode) the transcript
     * comes from the live stream, and [pcm] is the fallback: if the live session
     * fails, the same recording goes through the standard upload instead, and it is
     * what a retry resends. [locked] is whether the phone was locked at the tap that
     * sent it: then the text does not go to a computer.
     */
    private fun process(
        audio: OpenAiClient.Audio,
        session: LiveSession? = null,
        pcm: ByteArray? = null,
        draft: Draft? = null,
        locked: Boolean,
    ) {
        val apiKey = fx.apiKey()
        if (apiKey.isBlank()) {
            // The key was removed while recording: keep the recording to send once it is set.
            session?.cancel()
            endWork()
            keepForRetry(if (pcm != null) wav(pcm) else audio)
            pendingDraft = draft
            setState(State.RETRY)
            fx.showFeedback("Set your OpenAI API key in Voice Relay", 3000)
            return
        }
        setState(State.WORKING)
        val givenUp = AtomicBoolean(false)
        val cancelled = OpenAiClient.Result(null, "Cancelled")
        val upload = fx.standardTranscriber(apiKey)
        // Given up before the upload went out: do not send it (the answer would be ignored).
        val standard = DictationPipeline.Transcriber { if (givenUp.get()) cancelled else upload.transcribe(it) }
        var uploaded: OpenAiClient.Audio? = null
        val transcriber = if (session == null || pcm == null) standard else DictationPipeline.Transcriber { clip ->
            val result = session.finish()
            if (result.error == null) fx.recordLiveUsage(clip.seconds)
            if (givenUp.get()) {
                // Given up while the live session finished: the answer is ignored, so do no more.
                cancelled
            } else if (result.error == null) {
                result
            } else {
                fx.logWarn("Live transcription failed (${result.error}), using the standard upload")
                val m4a = fx.encode(pcm, clip.seconds)
                // Given up during the encode: the give-up already kept the recording.
                if (givenUp.get()) return@Transcriber cancelled
                uploaded = m4a
                // On disk before the upload, like a standard recording.
                savePending(m4a, unless = givenUp::get)
                standard.transcribe(m4a)
            }
        }
        val pipeline = DictationPipeline(
            transcriber = transcriber,
            cleaner = fx.dictationCleaner(),
            log = { fx.logInfo("Dictation: $it") },
        )
        launchWork(if (session == null) audio else null, pcm, session, draft, givenUp) {
            val outcome = withContext(io) {
                // Saved before the upload, so a crash mid-upload cannot lose it either.
                // Live mode keeps the raw audio in memory and saves it only on failure.
                if (session == null && audio !== pendingAudio) savePending(audio, unless = givenUp::get)
                pipeline.run(audio)
            }
            endWork()
            if (outcome !is DictationPipeline.Outcome.Failed) withContext(io) { synchronized(pendingLock) { clearPending() } }
            when (outcome) {
                is DictationPipeline.Outcome.Text -> {
                    pendingAudio = null
                    pendingDraft = null
                    setState(State.IDLE)
                    deliver(outcome.text, outcome.note, draft, locked)
                }
                DictationPipeline.Outcome.NoSpeech -> {
                    pendingAudio = null
                    pendingDraft = null
                    draft?.update("")
                    setState(State.IDLE)
                    fx.showFeedback("No speech detected")
                }
                is DictationPipeline.Outcome.Failed -> {
                    fx.logWarn("Transcription failed: ${outcome.error}")
                    if (pcm == null) {
                        // Saved before the upload.
                        pendingAudio = audio
                    } else {
                        // Live mode fails here only through the fallback upload, whose file this is.
                        // Saved again in case its own save failed; WAV only as a last resort.
                        keepForRetry(uploaded ?: wav(pcm))
                    }
                    pendingDraft = draft
                    setState(State.RETRY)
                    val typed = if ((draft?.typed ?: 0) > 0) "\nThe words so far are in the field." else ""
                    fx.showFeedback("Failed: ${outcome.error.take(80)}$typed\nRecording saved. Tap to retry, hold to discard", 6000)
                }
            }
        }
    }

    /** Caller holds [pendingLock]. */
    private fun clearPending() {
        fx.clearPending()
        savedOnDisk = null
    }

    /**
     * Gives back a locked recording too short to send. One that was sent stays counted
     * even if the request failed: a failure could otherwise be retried forever while
     * locked, and a failed live session may already have been billed.
     */
    private fun refund(counted: Boolean) {
        if (counted) lockLimits.refund()
    }

    /**
     * A full disk must not stop the upload; the recording is still held in memory.
     * [unless] is checked inside the lock, so a give-up or discard cannot slip in between.
     */
    private fun savePending(audio: OpenAiClient.Audio, unless: () -> Boolean = { false }, locked: Boolean = sentLocked) {
        try {
            synchronized(pendingLock) {
                if (!unless()) {
                    fx.savePending(audio, locked)
                    savedOnDisk = audio
                }
            }
        } catch (e: Exception) {
            fx.logWarn("Could not save the recording for retry: ${e.message}")
        }
    }

    /**
     * Grammar fix for typed text: the selection in the focused field, or the
     * whole field when nothing is selected. Uses the cleanup service and model
     * with the typed-text prompt, regardless of whether dictation cleanup is on.
     */
    private fun fixFocusedText() {
        val service = fx.grammarFix()
        service.missingKey()?.let {
            fx.showFeedback(it, 3000)
            return
        }
        val range = fx.readFixTarget()
        if (range == null) {
            fx.showFeedback("Select text, or focus a field with text, to fix grammar", 3000)
            return
        }
        fx.haptic()
        setState(State.WORKING)
        val cleaner = service.cleaner()
        val original = range.text
        launchWork {
            val started = System.currentTimeMillis()
            val outcome = withContext(io) { DictationPipeline.fixTyped(original, cleaner) }
            fx.logInfo("Grammar fix: ${original.length} chars, ${System.currentTimeMillis() - started} ms")
            endWork()
            setState(State.IDLE)
            when (outcome) {
                is DictationPipeline.Outcome.Text -> when {
                    outcome.text == original -> fx.showFeedback("Looks good already")
                    range.replace(outcome.text) -> offerUndo("Grammar fixed")
                    else -> {
                        fx.copyToClipboard(outcome.text)
                        fx.showFeedback("Text changed while fixing, fixed version copied to clipboard", 3000)
                    }
                }
                is DictationPipeline.Outcome.Failed -> fx.showFeedback("Fix failed: ${outcome.error.take(80)}", 3000)
                DictationPipeline.Outcome.NoSpeech -> {}
            }
        }
    }

    private suspend fun deliver(text: String, note: String?, draft: Draft?, locked: Boolean) {
        // Before it goes anywhere: the list matters most when the text lands in the wrong place.
        // Never what is said into a password field, also when a computer is typing it.
        if (!fx.targetIsPassword()) fx.remember(text, locked)
        if (draft != null) {
            // Live typing: swap the partial words for the final text in place.
            if (draft.finish(text)) return offerUndo(note ?: "Inserted")
            if (draft.typed > 0) {
                // The field changed while dictating; inserting again would duplicate the words.
                fx.copyToClipboard(text)
                return fx.showFeedback("The field changed while you were dictating, final text copied to clipboard", 3500)
            }
        }
        val computer = if (draft == null || draft.typed == 0) fx.computer() else null
        if (computer != null && locked) {
            // Someone holding the locked phone must not type on the computer: the clipboard, as on the phone.
            fx.copyToClipboard(text)
            return fx.showFeedback(Computers.lockedCopied(computer.name), 3500)
        }
        if (computer != null) {
            val error = withContext(io) { computer.type(text) }
            if (error == null) {
                fx.delivered()
                return fx.showFeedback(note ?: Computers.typed(computer.name))
            }
            // Not typed there, or not confirmed: the words are kept, on the clipboard.
            fx.copyToClipboard(text)
            return fx.showFeedback("$error\n${Computers.COPIED_INSTEAD}", 4500)
        }
        val message = when (fx.inject(text)) {
            TextInjector.Outcome.INSERTED -> return offerUndo(note ?: "Inserted")
            TextInjector.Outcome.PASTED -> note.also { fx.delivered() }
            TextInjector.Outcome.COPIED_NO_FIELD -> "No text field focused, copied to clipboard"
            TextInjector.Outcome.COPIED_FAILED -> "Could not insert, copied to clipboard"
        }
        message?.let { fx.showFeedback(it, 2500) }
    }

    /** Shows [message] as a chip you can tap to undo, for a few seconds after text lands. */
    private fun offerUndo(message: String) {
        fx.delivered()
        if (!fx.canUndo) return fx.showFeedback(message)
        fx.showFeedback(message, UNDO_WINDOW_MS, Fb.ACTION) {
            when (fx.undo()) {
                TextInjector.UndoResult.UNDONE -> fx.showFeedback("Undone")
                TextInjector.UndoResult.CHANGED_SINCE -> fx.showFeedback("The text changed since, nothing undone", 2500)
                TextInjector.UndoResult.NOTHING -> {}
            }
        }
    }

    private fun setState(new: State) {
        state = new
        fx.showState(new)
    }

    companion object {
        const val MIN_CLIP_SECONDS = 0.3
        const val MAX_SECONDS = 600
        const val UNDO_WINDOW_MS = 5000L
        const val CONFIRM_WINDOW_MS = 5000L
        const val DRAFT_INTERVAL_MS = 250L
        private const val WAV_MIME = "audio/wav"
        /** [WavWriter]'s header, before the PCM. */
        private const val WAV_HEADER_BYTES = 44

        fun clock(seconds: Double): String {
            val s = seconds.toInt()
            return "%d:%02d".format(s / 60, s % 60)
        }
    }
}
