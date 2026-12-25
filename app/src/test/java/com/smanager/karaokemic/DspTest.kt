package com.smanager.karaokemic

import com.smanager.karaokemic.dsp.Echo
import com.smanager.karaokemic.dsp.HighPass
import com.smanager.karaokemic.dsp.HowlGuard
import com.smanager.karaokemic.dsp.LatencyController
import com.smanager.karaokemic.dsp.Limiter
import com.smanager.karaokemic.dsp.RateConverter
import com.smanager.karaokemic.dsp.Reverb
import com.smanager.karaokemic.dsp.VoiceChain
import com.smanager.karaokemic.dsp.VoiceParams
import com.smanager.karaokemic.dsp.rms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class DspTest {
    private val rate = 48000
    private val clean = VoiceParams(gain = 1f, highPassHz = 0f, effectsOn = false, howlGuard = false)

    private fun sine(hz: Double, amp: Float, n: Int, sr: Int = rate) =
        FloatArray(n) { (amp * sin(2 * PI * hz * it / sr)).toFloat() }

    private fun VoiceChain.run(x: FloatArray, p: VoiceParams, block: Int = 240): FloatArray {
        val out = x.copyOf()
        val b = FloatArray(block)
        var i = 0
        while (i < out.size) {
            val n = minOf(block, out.size - i)
            out.copyInto(b, 0, i, i + n)
            process(b, n, p)
            b.copyInto(out, i, 0, n)
            i += n
        }
        return out
    }

    // ---------- Громкость ----------

    @Test fun volumeDoublesAndHalves() {
        val x = sine(1000.0, 0.1f, rate * 2)
        fun level(g: Float) = rms(VoiceChain(rate, 10).apply { open = true }.run(x, clean.copy(gain = g)), rate, rate * 2)
        val one = level(1f)
        assertEquals(0.1f / 1.41421f, one, 0.001f)
        assertEquals(2f, level(2f) / one, 0.01f)
        assertEquals(0.5f, level(0.5f) / one, 0.01f)
        assertEquals(0f, level(0f), 1e-6f)
    }

    @Test fun volumeChangeIsSmooth() {
        val c = VoiceChain(rate, 1).apply { open = true }
        val x = FloatArray(rate) { 0.2f }
        c.run(x, clean)
        val y = c.run(x, clean.copy(gain = 2f))
        for (i in 1 until y.size) assertTrue(abs(y[i] - y[i - 1]) < 0.002f)
        assertEquals(0.4f, y.last(), 0.001f)
    }

    // ---------- Плавное включение ----------

    @Test fun silentUntilOpenedThenFadesIn() {
        val c = VoiceChain(rate, 1500)
        val x = sine(1000.0, 0.5f, rate / 2)
        assertTrue(c.run(x, clean).all { it == 0f })
        c.open = true
        val a = rms(c.run(x, clean))
        val b = rms(c.run(x, clean))
        val d = rms(c.run(x, clean))
        val e = rms(c.run(x, clean))
        assertTrue("$a $b $d $e", a < b && b < d && d < e)
        assertTrue(a < e * 0.2f)
        assertEquals(0.5f / 1.41421f, e, 0.005f)
    }

    @Test fun closingMutesWithin10ms() {
        val c = VoiceChain(rate, 10).apply { open = true }
        c.run(sine(1000.0, 0.5f, rate), clean)
        c.open = false
        val y = c.run(sine(1000.0, 0.5f, rate / 10), clean)
        for (i in rate / 100 until y.size) assertEquals(0f, y[i], 0f)
        assertTrue(c.isSilent)
    }

    // ---------- Лимитер ----------

    @Test fun limiterNeverExceedsCeiling() {
        val l = Limiter(rate)
        val r = Random(7)
        repeat(rate * 5) {
            val burst = if ((it / 3000) % 2 == 0) 0.05f else 12f
            val y = l.process((r.nextFloat() * 2 - 1) * burst)
            assertTrue(abs(y) <= l.ceiling + 1e-6f)
        }
    }

    @Test fun limiterDoesNotTouchQuietSignal() {
        val l = Limiter(rate)
        val x = sine(440.0, 0.5f, rate)
        val y = FloatArray(rate) { l.process(x[it]) }
        for (i in l.latency until rate) assertEquals(x[i - l.latency], y[i], 1e-5f)
    }

    @Test fun limiterReducesSmoothlyAndRecovers() {
        val l = Limiter(rate)
        repeat(rate) { l.process(4f) }
        assertEquals(l.ceiling / 4f, l.gain, 0.01f)
        var prev = l.gain
        repeat(rate) {
            l.process(0.01f)
            assertTrue(abs(l.gain - prev) < 0.02f)
            prev = l.gain
        }
        assertTrue(l.gain > 0.99f)
    }

    @Test fun limiterSurvivesBrokenSamples() {
        val l = Limiter(rate)
        for (v in floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, -1e30f, 0.1f)) assertTrue(l.process(v).isFinite())
        repeat(1000) { assertTrue(l.process(0.1f).isFinite()) }
    }

    // ---------- Эхо ----------

    @Test fun echoRepeatsAtRightTimeAndDecays() {
        val e = Echo(rate)
        e.set(200f, 0.5f)
        e.snap()
        val y = FloatArray(rate) { e.process(if (it == 0) 1f else 0f) }
        val d = rate / 5
        assertTrue((0 until d - 2).all { y[it] == 0f })
        assertEquals(1f, y[d], 0.01f)
        fun energy(k: Int) = (k * d - 50..k * d + 200).sumOf { y[it].toDouble() }
        assertEquals(0.5, energy(2) / energy(1), 0.03)
        assertEquals(0.5, energy(3) / energy(2), 0.03)
    }

    @Test fun echoIsStableEvenWithTooMuchFeedback() {
        val e = Echo(rate)
        e.set(80f, 5f)
        val r = Random(1)
        repeat(rate * 3) { e.process(r.nextFloat() - 0.5f) }
        var last = 0f
        repeat(rate * 5) { last = maxOf(if (it > rate * 4) last else 0f, abs(e.process(0f))) }
        assertTrue("$last", last < 1e-3f)
    }

    @Test fun reverbTailDecaysAndGrowsWithSize() {
        fun tail(size: Float): Pair<Float, Float> {
            val v = Reverb(rate)
            v.setSize(size)
            val y = FloatArray(rate * 8) { v.process(if (it < 480) 0.5f else 0f) }
            return rms(y, rate, rate + rate / 2) to rms(y, rate * 7, rate * 8)
        }
        val (small, _) = tail(0f)
        val (big, end) = tail(1f)
        assertTrue("$small $big", big > small * 3)
        assertTrue("$end", end < 1e-4f)
    }

    @Test fun noEffectsButtonRemovesTail() {
        val wet = clean.copy(effectsOn = true, echoMix = 0.8f, reverbMix = 0.8f)
        fun tail(p: VoiceParams): Float {
            val c = VoiceChain(rate, 1).apply { open = true }
            c.run(sine(500.0, 0.3f, rate / 2), p)
            return rms(c.run(FloatArray(rate / 2), p), rate / 10, rate / 2)
        }
        assertTrue(tail(wet) > 0.01f)
        assertEquals(0f, tail(wet.copy(effectsOn = false)), 1e-6f)
    }

    // ---------- Срез низов ----------

    @Test fun highPassCutsRumbleKeepsVoice() {
        fun level(hz: Double): Float {
            val h = HighPass(rate)
            h.setCutoff(100f)
            val x = sine(hz, 1f, rate)
            return rms(FloatArray(rate) { h.process(x[it]) }, rate / 2, rate) * 1.41421f
        }
        assertTrue(level(40.0) < 0.05f)
        assertEquals(1f, level(300.0), 0.02f)
        assertEquals(1f, level(3000.0), 0.02f)
    }

    // ---------- Свист ----------

    @Test fun howlDetectedForSteadyToneOnly() {
        val g = HowlGuard(rate, 0.89f)
        assertTrue(sine(2500.0, 1.5f, rate * 2).any { g.process(it) })
        val v = HowlGuard(rate, 0.89f)
        // Громкое пение: вибрато по громкости и паузы между словами.
        val voice = sine(300.0, 1f, rate * 10).mapIndexed { i, s ->
            val t = i.toDouble() / rate
            (s * (1.8 + 0.5 * sin(2 * PI * 5 * t))).toFloat()
        }
        assertFalse(voice.any { v.process(it) })
        val q = HowlGuard(rate, 0.89f)
        assertFalse(sine(2500.0, 0.5f, rate * 5).any { q.process(it) })
    }

    @Test fun howlStopsInsideClosedLoop() {
        // Микрофон слышит колонку: выход возвращается на вход с усилением 1.6 и задержкой 50 мс.
        fun finalLevel(guard: Boolean): Float {
            val c = VoiceChain(rate, 10).apply { open = true }
            val p = clean.copy(howlGuard = guard)
            val block = 240
            val loop = Array(10) { FloatArray(block) }
            val r = Random(3)
            var last = 0f
            for (k in 0 until 200 * 10) {
                val b = loop[k % 10]
                for (i in 0 until block) b[i] = b[i] * 1.6f + (r.nextFloat() - 0.5f) * 0.002f
                c.process(b, block, p)
                last = rms(b)
            }
            return last
        }
        assertTrue(finalLevel(false) > 0.2f)
        assertTrue(finalLevel(true) < 0.02f)
    }

    // ---------- Частоты и задержка ----------

    @Test fun rateConverterKeepsPitchAndLevel() {
        for ((a, b) in listOf(44100 to 48000, 48000 to 44100, 16000 to 48000, 96000 to 48000, 48000 to 48000)) {
            val c = RateConverter(a, b)
            val x = sine(440.0, 0.5f, a * 2, a)
            val out = FloatArray(c.maxOutput(x.size))
            val n = c.process(x, x.size, out)
            assertEquals((b * 2).toDouble(), n.toDouble(), 3.0)
            var crossings = 0
            for (i in b / 2 + 1 until b / 2 + b) if (out[i - 1] < 0f && out[i] >= 0f) crossings++
            assertEquals("$a->$b", 440.0, crossings.toDouble(), 1.0)
            assertEquals(0.5f / 1.41421f, rms(out, 1000, n), 0.003f)
        }
    }

    @Test fun rateConverterNeverOverflowsOutput() {
        val c = RateConverter(44100, 48000)
        c.setAdjust(-LatencyController.MAX_ADJUST)
        val input = FloatArray(220)
        val out = FloatArray(c.maxOutput(input.size))
        repeat(10000) { assertTrue(c.process(input, input.size, out) <= out.size) }
    }

    @Test fun latencyDoesNotDriftWhenClocksDiffer() {
        // Часы микрофона спешат или отстают на 0,02 %; играем «час».
        for (skew in listOf(1.0002, 0.9998)) {
            val ctl = LatencyController(rate)
            val conv = RateConverter(rate, rate)
            val out = FloatArray(conv.maxOutput(240))
            val input = FloatArray(240)
            var fill = ctl.targetFrames.toDouble()
            var underruns = 0
            repeat(200 * 3600) {
                fill += conv.process(input, 240, out)
                conv.setAdjust(ctl.onFill(fill.toInt(), 240))
                fill -= 240 / skew
                if (fill < 0) { underruns++; fill = 0.0 }
            }
            assertEquals(0, underruns)
            assertEquals(40.0, fill * 1000 / rate, 8.0)
        }
    }

    @Test fun underrunGrowsReserveUpToLimit() {
        val ctl = LatencyController(rate, startMs = 40, maxMs = 200)
        assertEquals(40, ctl.targetMs)
        ctl.onUnderrun()
        assertEquals(50, ctl.targetMs)
        repeat(100) { ctl.onUnderrun() }
        assertEquals(200, ctl.targetMs)
    }

    @Test fun fullChainStaysWithinLimitsOnExtremeSettings() {
        val c = VoiceChain(rate, 10).apply { open = true }
        val p = VoiceParams(4f, 60f, true, 1f, 80f, 0.75f, 1f, 1f, false)
        val r = Random(5)
        val y = c.run(FloatArray(rate * 5) { r.nextFloat() * 2 - 1 }, p)
        assertTrue(y.all { it.isFinite() && abs(it) <= 0.8901f })
    }
}
