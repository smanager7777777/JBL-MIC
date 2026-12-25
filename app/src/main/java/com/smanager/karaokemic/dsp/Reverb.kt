package com.smanager.karaokemic.dsp

/** Реверберация по схеме Шрёдера — Мурера («зал»). Возвращает только обработанный сигнал. */
class Reverb(sampleRate: Int) {
    private val combs = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        .map { Comb(scale(it, sampleRate)) }.toTypedArray()
    private val allPasses = intArrayOf(556, 441, 341, 225)
        .map { AllPass(scale(it, sampleRate)) }.toTypedArray()

    /** size: 0 — комната, 1 — большой зал. */
    fun setSize(size: Float) {
        val fb = 0.70f + 0.24f * size.coerceIn(0f, 1f)
        for (c in combs) c.feedback = fb
    }

    fun process(x: Float): Float {
        val input = x * 0.045f
        var out = 0f
        for (c in combs) out += c.process(input)
        for (a in allPasses) out = a.process(out)
        return out
    }

    fun reset() {
        for (c in combs) c.reset()
        for (a in allPasses) a.reset()
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size)
        private var i = 0
        private var store = 0f
        var feedback = 0.8f

        fun process(x: Float): Float {
            val out = buf[i]
            store = out * 0.75f + store * 0.25f
            if (store < 1e-20f && store > -1e-20f) store = 0f
            buf[i] = x + store * feedback
            if (++i == buf.size) i = 0
            return out
        }

        fun reset() {
            buf.fill(0f)
            store = 0f
        }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size)
        private var i = 0

        fun process(x: Float): Float {
            val b = buf[i]
            var v = x + b * 0.5f
            if (v < 1e-20f && v > -1e-20f) v = 0f
            buf[i] = v
            if (++i == buf.size) i = 0
            return b - x
        }

        fun reset() = buf.fill(0f)
    }

    private companion object {
        fun scale(n: Int, rate: Int) = (n.toLong() * rate / 44100).toInt().coerceAtLeast(1)
    }
}
