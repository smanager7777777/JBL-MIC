package com.smanager.karaokemic.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Срез низких частот (гул, удары по стойке, «бубнение»): два каскада, 24 дБ на октаву. */
class HighPass(private val sampleRate: Int) {
    private val a = Stage()
    private val b = Stage()
    private var currentHz = -1f

    /** hz <= 0 — фильтр выключен. */
    fun setCutoff(hz: Float) {
        if (hz == currentHz) return
        currentHz = hz
        if (hz > 0f) {
            // Добротности каскадов фильтра Баттерворта 4-го порядка.
            a.highPass(sampleRate, hz, 0.5411961)
            b.highPass(sampleRate, hz, 1.3065630)
        }
    }

    fun process(x: Float): Float = if (currentHz > 0f) b.process(a.process(x)) else x

    fun reset() {
        a.reset()
        b.reset()
    }

    private class Stage {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun highPass(sampleRate: Int, hz: Float, q: Double) {
            val w = 2.0 * PI * hz.toDouble().coerceAtMost(sampleRate * 0.45) / sampleRate
            val alpha = sin(w) / (2.0 * q)
            val c = cos(w)
            val a0 = 1.0 + alpha
            b0 = (1.0 + c) / 2.0 / a0
            b1 = -(1.0 + c) / a0
            b2 = b0
            a1 = -2.0 * c / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            if (z1 < TINY && z1 > -TINY) z1 = 0.0
            if (z2 < TINY && z2 > -TINY) z2 = 0.0
            return y.toFloat()
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }
    }

    private companion object {
        const val TINY = 1e-25
    }
}

internal fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Float {
    var s = 0.0
    for (i in from until to) s += x[i].toDouble() * x[i]
    return sqrt(s / (to - from).coerceAtLeast(1)).toFloat()
}
