package com.lperezmo.voicerelay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Whistle hearing at the wake word's 16 kHz, in its 100 ms reads. Sounds are made here, with fixed noise. */
class WhistleTest {
    private val rate = 16_000
    private val chunk = 1600
    private val random = Random(7)

    private fun noise(a: Double) = (random.nextDouble() * 2 - 1) * a

    /** [seconds] of sound; [f] gets the time in seconds. */
    private fun sound(seconds: Double, f: (Double) -> Double) =
        FloatArray((seconds * rate).toInt()) { f(it.toDouble() / rate).toFloat() }

    private fun window(f: (Double) -> Double) = FloatArray(WhistleListener.WINDOW) { f(it.toDouble() / rate).toFloat() }

    private fun silence(ms: Int) = FloatArray(ms * rate / 1000)

    /** A whistle gliding from [from] to [to] Hz, with a little overtone, breath noise and soft ends. */
    private fun whistle(ms: Int, from: Double, to: Double = from, loud: Double = 0.05, hiss: Double = 0.01): FloatArray {
        val n = ms * rate / 1000
        var phase = 0.0
        return FloatArray(n) { i ->
            phase += 2 * PI * from * (to / from).pow(i.toDouble() / n) / rate
            val edge = minOf(1.0, i / 160.0, (n - i) / 160.0)
            (edge * (loud * sin(phase) + loud * 0.08 * sin(2 * phase)) + noise(hiss)).toFloat()
        }
    }

    /** A vowel: every multiple of the voice's pitch, louder near the mouth's [formants] (Hz, width). */
    private fun vowel(t: Double, pitch: Double, formants: List<Pair<Double, Double>>): Double {
        var s = 0.0
        var k = 1
        while (k * pitch < 7800) {
            val f = k * pitch
            s += formants.sumOf { (c, w) -> 1 / (1 + ((f - c) / w).pow(2)) } / sqrt(k.toDouble()) * sin(2 * PI * f * t + k)
            k++
        }
        return s * 0.05
    }

    private val vowels = mapOf(
        "a" to listOf(800.0 to 80.0, 1200.0 to 90.0, 2500.0 to 120.0),
        "i" to listOf(300.0 to 50.0, 2300.0 to 100.0, 3000.0 to 120.0),
        "u" to listOf(320.0 to 50.0, 800.0 to 80.0, 2300.0 to 100.0),
        "e" to listOf(500.0 to 60.0, 1800.0 to 90.0, 2500.0 to 120.0),
        "o" to listOf(450.0 to 60.0, 800.0 to 80.0, 2600.0 to 120.0),
    )

    /** Feeds the parts in reads of [size], as the mic loop does, and lists what was heard. */
    private fun hear(vararg parts: FloatArray, size: Int = chunk, listener: WhistleListener = WhistleListener(rate)): List<WhistleSignal> {
        val all = FloatArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(all, at)
            at += p.size
        }
        val buffer = FloatArray(size)
        val out = mutableListOf<WhistleSignal>()
        var i = 0
        while (i < all.size) {
            val n = minOf(size, all.size - i)
            all.copyInto(buffer, 0, i, i + n)
            listener.feed(buffer, n)?.let { out += it }
            i += n
        }
        return out
    }

    // --- One reading ---

    @Test fun `hears a whistle at every pitch, in noise`() {
        val ear = WhistleEar(rate, WhistleListener.WINDOW)
        var f = 650.0
        while (f < 3900) {
            val hz = ear.hear(window { 0.05 * sin(2 * PI * f * it) + 0.004 * sin(4 * PI * f * it) + noise(0.02) })
            assertTrue("$f heard as $hz", abs(hz - f) < 6)
            f += 37
        }
    }

    @Test fun `a glide is still one tone within a reading`() {
        val ear = WhistleEar(rate, WhistleListener.WINDOW)
        for (speed in listOf(1000.0, 4000.0, 8000.0)) for (f in 800..3000 step 50) {
            val hz = ear.hear(window { 0.05 * sin(2 * PI * (f * it + speed * it * it / 2)) + noise(0.01) })
            assertTrue("$f at $speed Hz a second", hz > 0)
        }
    }

    @Test fun `silence, noise and low tones are not whistles`() {
        val ear = WhistleEar(rate, WhistleListener.WINDOW)
        assertEquals(0.0, ear.hear(window { 0.0 }), 0.0)
        assertEquals(0.0, ear.hear(window { 0.002 * sin(2 * PI * 1500 * it) }), 0.0)
        repeat(500) { assertEquals(0.0, ear.hear(window { noise(0.1) }), 0.0) }
        for (f in listOf(220.0, 261.6, 293.7, 329.6, 392.0, 440.0, 523.3)) {
            assertEquals("$f", 0.0, ear.hear(window { 0.16 * sin(2 * PI * f * it) }), 0.0)
        }
    }

    // --- Voices and music ---

    @Test fun `steady voices are not whistles`() {
        val ear = WhistleEar(rate, WhistleListener.WINDOW)
        val taken = mutableListOf<String>()
        for ((name, formants) in vowels) for (pitch in 80..250 step 2) {
            if (ear.hear(window { vowel(it, pitch.toDouble(), formants) + noise(0.002) }) > 0) taken += "$name$pitch"
        }
        assertEquals(emptyList<String>(), taken)
    }

    @Test fun `talking, gliding through vowels and pitches, says nothing`() {
        for (low in listOf(90.0, 120.0, 180.0, 220.0)) {
            // Each syllable: a new vowel, the pitch rising or falling by up to a third, a short gap.
            val parts = mutableListOf<FloatArray>()
            repeat(20) {
                val formants = vowels.values.random(random)
                val a = low * (1 + random.nextDouble() * 0.3)
                val b = low * (1 + random.nextDouble() * 0.3)
                parts += sound(0.18) { t -> voiced(t, 0.18, a, b, formants) + noise(0.002) }
                parts += sound(0.05) { noise(0.01) }
            }
            assertEquals("voice at $low Hz", emptyList<WhistleSignal>(), hear(*parts.toTypedArray(), silence(500)))
        }
    }

    private fun voiced(t: Double, length: Double, a: Double, b: Double, formants: List<Pair<Double, Double>>): Double {
        val turns = a * t + (b - a) * t * t / (2 * length)
        val pitch = a + (b - a) * t / length
        var s = 0.0
        var k = 1
        while (k * pitch < 7800) {
            s += formants.sumOf { (c, w) -> 1 / (1 + ((k * pitch - c) / w).pow(2)) } / sqrt(k.toDouble()) * sin(2 * PI * k * turns + k)
            k++
        }
        return s * 0.05
    }

    @Test fun `chords and notes with overtones say nothing`() {
        val chord = sound(1.0) { t -> listOf(784.0, 987.8, 1174.7).sumOf { 0.04 * sin(2 * PI * it * t) } }
        // Strings, reeds, brass: the overtones carry about as much as the note.
        val rich = { f: Double -> sound(0.4) { t -> (1..6).sumOf { k -> 0.06 / k.toDouble().pow(0.7) * sin(2 * PI * f * k * t) } } }
        assertEquals(emptyList<WhistleSignal>(), hear(chord, silence(400)))
        assertEquals(emptyList<WhistleSignal>(), hear(rich(660.0), rich(880.0), rich(990.0), rich(1320.0), silence(400)))
        // A tune in a low register, flute-like.
        assertEquals(
            emptyList<WhistleSignal>(),
            hear(*listOf(261.6, 329.6, 392.0, 523.3).map { f -> sound(0.3) { 0.1 * sin(2 * PI * f * it) } }.toTypedArray(), silence(400)),
        )
    }

    /** The known limit, kept here so a change to it is noticed: a pure high note is a whistle to this. */
    @Test fun `one pure high note in music counts as a whistle`() {
        assertEquals(listOf(WhistleSignal.SHORT), hear(sound(0.3) { 0.1 * sin(2 * PI * 1318.5 * it) }, silence(400)))
    }

    @Test fun `a whistle over quiet music or talking is still heard`() {
        val w = whistle(500, 1200.0, 2000.0, loud = 0.1)
        val talk = sound(0.5) { 0.15 * vowel(it, 130.0, vowels.getValue("e")) }
        assertEquals(listOf(WhistleSignal.RISING), hear(FloatArray(w.size) { w[it] + talk[it] }, silence(400)))
    }

    // --- The four signals ---

    @Test fun `the four signals, in noise`() {
        val quiet = { sound(0.4) { noise(0.004) } }
        assertEquals(listOf(WhistleSignal.RISING), hear(quiet(), whistle(500, 1000.0, 1600.0), quiet()))
        assertEquals(listOf(WhistleSignal.FALLING), hear(quiet(), whistle(500, 1600.0, 1000.0), quiet()))
        assertEquals(listOf(WhistleSignal.LONG), hear(quiet(), whistle(1000, 1200.0), quiet()))
        assertEquals(listOf(WhistleSignal.SHORT), hear(quiet(), whistle(250, 1200.0), quiet()))
        assertEquals(
            listOf(WhistleSignal.SHORT, WhistleSignal.RISING, WhistleSignal.FALLING, WhistleSignal.LONG),
            hear(
                whistle(200, 2000.0), quiet(), whistle(300, 900.0, 1500.0), quiet(),
                whistle(300, 2400.0, 1500.0), quiet(), whistle(1200, 3000.0), quiet(),
            ),
        )
    }

    @Test fun `a short whistle is heard wherever it falls in the reads`() {
        for (offset in 0 until 100 step 7) {
            assertEquals("starting $offset ms in", listOf(WhistleSignal.SHORT), hear(silence(100 + offset), whistle(140, 1500.0), silence(500)))
        }
    }

    @Test fun `the size of the reads makes no difference`() {
        val w = whistle(400, 1000.0, 1700.0)
        for (size in listOf(1, 100, 255, 256, 512, 1600, 4000)) {
            assertEquals("reads of $size", listOf(WhistleSignal.RISING), hear(silence(130), w, silence(400), size = size))
        }
    }

    @Test fun `it answers within 300 ms of the end`() {
        val listener = WhistleListener(rate)
        assertEquals(emptyList<WhistleSignal>(), hear(whistle(300, 1500.0), listener = listener))
        assertEquals(listOf(WhistleSignal.SHORT), hear(silence(300), listener = listener))
    }

    @Test fun `a click, a kettle and scattered blips say nothing`() {
        assertEquals(emptyList<WhistleSignal>(), hear(whistle(40, 1200.0), silence(400)))
        assertEquals(emptyList<WhistleSignal>(), hear(whistle(9000, 2500.0), silence(400)))
        val blips = Array(16) { if (it % 2 == 0) whistle(40, 1500.0) else silence(110) }
        assertEquals(emptyList<WhistleSignal>(), hear(*blips, silence(400)))
        // And it still hears the next whistle after a kettle.
        assertEquals(listOf(WhistleSignal.SHORT), hear(whistle(9000, 2500.0), silence(400), whistle(250, 1500.0), silence(400)))
    }

    @Test fun `pure notes one after another are not a glide`() {
        val (c, e, g) = listOf(1046.5, 1318.5, 1568.0)
        for (gap in 0..140 step 20) for (notes in listOf(listOf(g, e, c), listOf(c, e, g), listOf(e, c))) {
            val parts = notes.flatMap { listOf(whistle(300, it), silence(gap)) }
            assertEquals("$notes, $gap ms apart", emptyList<WhistleSignal>(), hear(*parts.toTypedArray(), silence(400)))
        }
    }

    @Test fun `a quick slide is still a glide`() {
        for (ms in listOf(150, 200, 300)) {
            assertEquals("$ms ms up", listOf(WhistleSignal.RISING), hear(whistle(ms, 1000.0, 2000.0), silence(400)))
            assertEquals("$ms ms down", listOf(WhistleSignal.FALLING), hear(whistle(ms, 2000.0, 1000.0), silence(400)))
        }
    }

    @Test fun `a kettle that sputters is one long whistle at most`() {
        val kettle = Array(10) { if (it % 2 == 0) whistle(1500, 2500.0) else silence(200) }
        assertEquals(listOf(WhistleSignal.LONG), hear(*kettle, silence(400)))
        // Short pieces of the same tone carry it on; a glide or another pitch is a new whistle.
        assertEquals(
            listOf(WhistleSignal.LONG, WhistleSignal.FALLING, WhistleSignal.SHORT),
            hear(
                whistle(1000, 2000.0), silence(300), whistle(300, 2000.0), silence(300),
                whistle(300, 2500.0, 1600.0), silence(300), whistle(300, 1500.0), silence(400),
            ),
        )
    }

    @Test fun `long whistles with a pause between them all count`() {
        assertEquals(
            listOf(WhistleSignal.LONG, WhistleSignal.LONG),
            hear(whistle(1000, 1500.0), silence(1500), whistle(1000, 1500.0), silence(400)),
        )
    }

    @Test fun `the tune alone, as in whistle js`() {
        fun run(ms: Int, hz: (Double) -> Double): WhistleSignal? {
            val tune = WhistleTune(16.0)
            var r: WhistleSignal? = null
            for (i in 0 until ms + 400 step 16) r = tune.add(i.toDouble(), if (i < ms) hz(i.toDouble() / ms) else 0.0) ?: r
            return r
        }
        assertEquals(WhistleSignal.RISING, run(500) { 1000 * 2.0.pow(it * 0.6) })
        assertEquals(WhistleSignal.FALLING, run(500) { 1600 * 2.0.pow(-it * 0.6) })
        assertEquals(WhistleSignal.LONG, run(1000) { 1200.0 })
        assertEquals(WhistleSignal.SHORT, run(250) { 1200.0 })
        assertNull(run(40) { 1200.0 })
    }

    // --- Beside the wake word ---

    @Test fun `the wake word's samples are left as they were`() {
        val samples = whistle(100, 1500.0)
        val before = samples.copyOf()
        WhistleListener(rate).feed(samples, samples.size)
        assertArrayEquals(before, samples, 0f)
    }

    @Test fun `whatever goes wrong stays inside the guard, and whistles stop`() {
        for (error in listOf(IllegalStateException(), OutOfMemoryError(), StackOverflowError())) {
            var calls = 0
            val failures = mutableListOf<Throwable>()
            val guard = WhistleGuard({ { _, _ -> calls++; throw error } }, {}, { failures += it; error("log failed too") })
            assertTrue(guard.alive)
            repeat(3) { guard.feed(FloatArray(chunk), chunk) }
            assertFalse(guard.alive)
            assertEquals(1, calls)
            assertEquals(listOf<Throwable>(error), failures)
        }
        // It cannot even be made.
        val unmade = WhistleGuard({ throw NoClassDefFoundError() }, {}, {})
        assertFalse(unmade.alive)
        unmade.feed(FloatArray(chunk), chunk)
        // Or passing the signal on fails.
        val unsent = WhistleGuard({ { _, _ -> WhistleSignal.LONG } }, { throw SecurityException() }, {})
        unsent.feed(FloatArray(chunk), chunk)
        assertFalse(unsent.alive)
    }

    @Test fun `the guard passes signals on`() {
        val heard = mutableListOf<WhistleSignal>()
        val guard = WhistleGuard({ WhistleListener(rate)::feed }, { heard += it }, { throw it })
        val all = whistle(300, 1500.0) + silence(400)
        for (i in 0 until all.size / chunk) guard.feed(all.copyOfRange(i * chunk, (i + 1) * chunk), chunk)
        assertEquals(listOf(WhistleSignal.SHORT), heard)
    }

    /** Prints the cost; the limit is loose (a tenth of a read) so a busy machine does not fail it. */
    @Test fun `checking a read takes a sliver of its 100 ms`() {
        for ((name, samples) in mapOf(
            "whistle" to whistle(100, 1500.0),
            "talking" to sound(0.1) { vowel(it, 130.0, vowels.getValue("a")) },
            "silence" to silence(100),
        )) {
            val listener = WhistleListener(rate)
            repeat(3000) { listener.feed(samples, chunk) }
            val times = LongArray(2000) {
                val t = System.nanoTime()
                listener.feed(samples, chunk)
                System.nanoTime() - t
            }.sorted()
            val typical = times[times.size / 2] / 1000.0
            println("Whistle check per 100 ms read, $name: typical %.1f us, 99%% under %.1f us".format(typical, times[times.size * 99 / 100] / 1000.0))
            assertTrue("$name took $typical us", typical < 10_000)
        }
    }
}
