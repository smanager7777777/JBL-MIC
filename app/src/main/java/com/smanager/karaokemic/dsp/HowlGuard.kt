package com.smanager.karaokemic.dsp

import kotlin.math.abs

/**
 * Распознаёт свист (микрофон «слышит» колонку): громкий ровный звук, который
 * полторы секунды подряд упирается в лимитер и не меняется по громкости.
 * У живого голоса громкость всё время гуляет, поэтому он сюда не попадает.
 */
class HowlGuard(sampleRate: Int, private val ceiling: Float) {
    private val blockSize = sampleRate / 20
    private val history = FloatArray(30)
    private var filled = 0
    private var index = 0
    private var peak = 0f
    private var n = 0

    /** Возвращает true в тот момент, когда свист распознан. */
    fun process(x: Float): Boolean {
        val a = abs(x)
        if (a > peak) peak = a
        if (++n < blockSize) return false
        val p = peak
        n = 0
        peak = 0f
        if (p < ceiling * 1.05f) {
            filled = 0
            return false
        }
        history[index] = p
        index = (index + 1) % history.size
        if (filled < history.size) filled++
        if (filled < history.size) return false
        var lo = Float.MAX_VALUE
        var hi = 0f
        for (v in history) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        if (hi > lo * 1.2f) return false
        filled = 0
        return true
    }

    fun reset() {
        filled = 0
        n = 0
        peak = 0f
    }
}
