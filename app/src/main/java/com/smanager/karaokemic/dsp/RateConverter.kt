package com.smanager.karaokemic.dsp

import kotlin.math.ceil

/**
 * Переводит звук из частоты микрофона в частоту вывода и одновременно
 * чуть-чуть (доли процента) подстраивает скорость: «часы» микрофона и колонки
 * никогда не совпадают точно, и без подстройки задержка медленно росла бы.
 */
class RateConverter(inputRate: Int, outputRate: Int) {
    private val baseStep = inputRate.toDouble() / outputRate
    private var step = baseStep
    private var pos = 0.0
    private var x0 = 0f
    private var x1 = 0f
    private var x2 = 0f
    private var x3 = 0f

    /** adjust > 0 — отдавать чуть меньше отсчётов (уменьшать задержку), < 0 — чуть больше. */
    fun setAdjust(adjust: Double) {
        step = baseStep * (1.0 + adjust)
    }

    fun maxOutput(inputFrames: Int): Int = ceil(inputFrames / (baseStep * 0.98)).toInt() + 2

    fun process(input: FloatArray, n: Int, output: FloatArray): Int {
        var out = 0
        for (i in 0 until n) {
            x0 = x1
            x1 = x2
            x2 = x3
            x3 = input[i]
            while (pos < 1.0) {
                output[out++] = hermite(pos.toFloat())
                pos += step
            }
            pos -= 1.0
        }
        return out
    }

    private fun hermite(t: Float): Float {
        val c1 = 0.5f * (x2 - x0)
        val c2 = x0 - 2.5f * x1 + 2f * x2 - 0.5f * x3
        val c3 = 0.5f * (x3 - x0) + 1.5f * (x1 - x2)
        return ((c3 * t + c2) * t + c1) * t + x1
    }
}
