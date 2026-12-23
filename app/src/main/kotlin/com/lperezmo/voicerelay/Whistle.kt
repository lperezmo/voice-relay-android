package com.lperezmo.voicerelay

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What a whistle said. [id] is what Signs & Whistle knows it by, so it never changes. */
enum class WhistleSignal(val id: String) {
    RISING("whistle:rising"),
    FALLING("whistle:falling"),
    LONG("whistle:long"),
    SHORT("whistle:short"),
}

/**
 * Hears whether a short piece of sound is a whistle, and how high. A whistle is almost one pure
 * tone and a voice is many at once, so: find the loudest tone, then ask how much of all the sound
 * it is. Ported from Signs & Whistle's whistle.js, with the same limits. Reuses its buffers, so
 * one instance belongs to one thread.
 *
 * [size] samples (a power of two) from -1 to 1 are read at a time.
 */
class WhistleEar(private val rate: Int, val size: Int) {
    init {
        require(size >= 64 && size and (size - 1) == 0) { "size must be a power of two" }
    }

    private val re = DoubleArray(size)
    private val im = DoubleArray(size)
    private val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / (size - 1)) }
    private val cosines = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sines = DoubleArray(size / 2) { -sin(2 * PI * it / size) }
    private val bin = rate.toDouble() / size
    private val from = ceil(FLOOR_HZ / bin).toInt()
    private val to = min(size / 2 - 2, (CEILING_HZ / bin).toInt())

    /** The whistle's pitch in Hz, or 0 when it is not a whistle. [samples] is only read. */
    fun hear(samples: FloatArray): Double {
        var sum = 0.0
        for (i in 0 until size) {
            val s = samples[i].toDouble()
            sum += s * s
            re[i] = s * window[i]
            im[i] = 0.0
        }
        if (sqrt(sum / size) < QUIET) return 0.0
        fft()

        var all = 0.0
        var top = from
        var best = 0.0
        for (i in from..to) {
            val v = power(i)
            all += v
            if (v > best) {
                best = v
                top = i
            }
        }
        if (all <= 0.0) return 0.0
        var near = 0.0
        for (i in max(from, top - 3)..min(to, top + 3)) near += power(i)
        if (near / all < PURE) return 0.0

        // The tone falls between two steps of the spectrum: its neighbours say where.
        val a = ln(power(top - 1) + TINY)
        val b = ln(power(top) + TINY)
        val c = ln(power(top + 1) + TINY)
        val bend = a - 2 * b + c
        val hz = (top + if (bend == 0.0) 0.0 else 0.5 * (a - c) / bend) * bin
        if (hz < LOW_HZ || hz > HIGH_HZ) return 0.0

        // A high sung "oo" can be nearly one tone too, but it has a deeper tone under it, at a
        // half or a third. A whistle has none.
        for (k in 2..3) {
            val i = (hz / k / bin).roundToInt()
            if (power(i - 1) + power(i) + power(i + 1) > near * DEEPER) return 0.0
        }
        return hz
    }

    private fun power(i: Int) = re[i] * re[i] + im[i] * im[i]

    private fun fft() {
        var j = 0
        for (i in 1 until size) {
            var b = size shr 1
            while (j and b != 0) {
                j = j xor b
                b = b shr 1
            }
            j = j xor b
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            for (k in 0 until half) {
                val c = cosines[k * step]
                val s = sines[k * step]
                var i = k
                while (i < size) {
                    val o = i + half
                    val x = re[o] * c - im[o] * s
                    val y = re[o] * s + im[o] * c
                    re[o] = re[i] - x
                    im[o] = im[i] - y
                    re[i] += x
                    im[i] += y
                    i += len
                }
            }
            len *= 2
        }
    }

    companion object {
        const val LOW_HZ = 600.0
        const val HIGH_HZ = 4000.0
        /** Quieter than this (of 1) is not listened to at all. */
        const val QUIET = 0.003
        /** How much of all the sound has to be the one tone. */
        const val PURE = 0.72
        private const val DEEPER = 0.02
        private const val FLOOR_HZ = 150.0
        private const val CEILING_HZ = 8000.0
        private const val TINY = 1e-20
    }
}

/**
 * Turns pitches over time into a [WhistleSignal]. Feed it every reading, whistle or not; it answers
 * once the whistle has been over for [GAP_MS].
 *
 * Some rules are added to whistle.js's, because this one listens all day. These say nothing:
 * - a tone that goes on past [MAX_MS]: a kettle or an alarm;
 * - a long tone that comes back at the same pitch within [SAME_TONE_MS]: a kettle that sputters;
 * - scattered blips with mostly something else between them;
 * - a pitch that jumps by more than [JUMP] at once: separate notes, where a whistle slides.
 */
class WhistleTune(private val readingMs: Double) {
    private val pitches = ArrayList<Double>()
    private var first = 0.0
    private var last = 0.0
    private var tooLong = false

    /** When the last long tone ended, and its pitch. */
    private var toneEnd = Double.NEGATIVE_INFINITY
    private var toneHz = 0.0

    /** [hz] is 0 for no whistle; [ms] only has to count up. */
    fun add(ms: Double, hz: Double): WhistleSignal? {
        if (hz > 0) {
            if (pitches.isEmpty()) first = ms
            last = ms
            if (last - first > MAX_MS) tooLong = true
            // Nothing more to learn from a tone that is already too long, so it takes no more memory.
            if (!tooLong) pitches += hz
            return null
        }
        if (pitches.isEmpty() || ms - last < GAP_MS) return null
        val signal = if (tooLong) null.also { noteTone() } else unlessSameTone(judge())
        pitches.clear()
        tooLong = false
        return signal
    }

    private fun noteTone() {
        toneEnd = last
        toneHz = middle(pitches)
    }

    /** Drops a steady whistle that only carries on the long tone before it. Glides always pass. */
    private fun unlessSameTone(signal: WhistleSignal?): WhistleSignal? {
        if (signal != WhistleSignal.LONG && signal != WhistleSignal.SHORT) return signal
        val same = first - toneEnd < SAME_TONE_MS && abs(semitones(toneHz, middle(pitches))) < 1
        if (same || signal == WhistleSignal.LONG) noteTone()
        return if (same) null else signal
    }

    private fun judge(): WhistleSignal? {
        val n = pitches.size
        val long = last - first
        if (n < MIN_READINGS || long < MIN_MS) return null
        if (n < (long / readingMs + 1) * MIN_FILLED) return null
        if (pitches.zipWithNext().any { (a, b) -> abs(semitones(a, b)) > JUMP }) return null
        val k = max(1, n / 4)
        val rise = semitones(middle(pitches.subList(0, k)), middle(pitches.subList(n - k, n)))
        return when {
            rise >= GLIDE -> WhistleSignal.RISING
            rise <= -GLIDE -> WhistleSignal.FALLING
            long > LONG_MS -> WhistleSignal.LONG
            else -> WhistleSignal.SHORT
        }
    }

    companion object {
        const val GAP_MS = 160.0
        const val MIN_MS = 90.0
        const val LONG_MS = 700.0
        const val MAX_MS = 4000.0
        /** Semitones from start to end that make it rising or falling. */
        const val GLIDE = 4.0
        /** Semitones between two readings in a row that make them separate notes. */
        const val JUMP = 2.5
        const val SAME_TONE_MS = 1000.0
        private const val MIN_READINGS = 4
        private const val MIN_FILLED = 0.6

        fun semitones(a: Double, b: Double) = 12 * ln(b / a) / ln(2.0)

        private fun middle(v: List<Double>) = v.sorted()[v.size / 2]
    }
}

/**
 * Listens for whistles in a stream of sound that comes in pieces of any size, such as the wake
 * word's 100 ms reads. It reads 32 ms at a time, every 16 ms, across the joins between the pieces,
 * so where a whistle falls in a read makes no difference. Time is counted in samples, not by a clock.
 */
class WhistleListener(private val rate: Int = 16_000) {
    private val ear = WhistleEar(rate, WINDOW)
    private val tune = WhistleTune(HOP * 1000.0 / rate)
    private val recent = FloatArray(WINDOW)
    private var filled = 0
    private var heard = 0L

    /** Takes the first [n] of [samples], which it only reads. Answers a whistle that has just ended. */
    fun feed(samples: FloatArray, n: Int = samples.size): WhistleSignal? {
        var signal: WhistleSignal? = null
        var at = 0
        while (at < n) {
            val take = min(WINDOW - filled, n - at)
            samples.copyInto(recent, filled, at, at + take)
            filled += take
            at += take
            heard += take
            if (filled == WINDOW) {
                tune.add(heard * 1000.0 / rate, ear.hear(recent))?.let { signal = it }
                recent.copyInto(recent, 0, HOP, WINDOW)
                filled = WINDOW - HOP
            }
        }
        return signal
    }

    companion object {
        const val WINDOW = 512
        const val HOP = 256
    }
}

/**
 * Keeps whistles from ever getting in the wake word's way: whatever goes wrong in here, making the
 * listener included, turns whistles off until the mic next starts, and [feed] still returns.
 */
class WhistleGuard(
    make: () -> (FloatArray, Int) -> WhistleSignal?,
    private val onSignal: (WhistleSignal) -> Unit,
    private val onFailed: (Throwable) -> Unit,
) {
    private var listen: ((FloatArray, Int) -> WhistleSignal?)? = null

    init {
        guarded { listen = make() }
    }

    /** False when whistles are off for good on this recording. */
    val alive get() = listen != null

    fun feed(samples: FloatArray, n: Int) {
        val l = listen ?: return
        guarded { l(samples, n)?.let(onSignal) }
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            listen = null
            try {
                onFailed(e)
            } catch (_: Throwable) {
            }
        }
    }
}
