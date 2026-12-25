package com.smanager.karaokemic.dsp

import kotlin.math.abs
import kotlin.math.exp

/**
 * Лимитер с заглядыванием вперёд на 1,5 мс: выход никогда не превышает [ceiling],
 * при этом громкость снижается плавно, без хрипа.
 */
class Limiter(sampleRate: Int, val ceiling: Float = 0.89f, lookAheadMs: Float = 1.5f, releaseMs: Float = 120f) {
    val latency = (sampleRate * lookAheadMs / 1000f).toInt().coerceAtLeast(1)
    private val release = 1f - exp(-1f / (sampleRate * releaseMs / 1000f))
    private val delay = FloatArray(latency)
    private val gains = FloatArray(latency)
    private var pos = 0
    private var sum = latency.toDouble()

    // Скользящий минимум нужного усиления за последние [latency] отсчётов.
    private val dqValue = FloatArray(latency + 1)
    private val dqTime = LongArray(latency + 1)
    private var head = 0
    private var count = 0
    private var time = 0L
    private var held = 1f

    /** Текущее усиление: 1 — лимитер не вмешивается. */
    var gain = 1f
        private set

    init {
        gains.fill(1f)
    }

    fun process(input: Float): Float {
        val x = if (input.isFinite()) input else 0f
        val level = abs(x)
        val need = if (level > ceiling) ceiling / level else 1f

        val cap = dqValue.size
        while (count > 0 && dqValue[(head + count - 1) % cap] >= need) count--
        val tail = (head + count) % cap
        dqValue[tail] = need
        dqTime[tail] = time
        count++
        if (dqTime[head] <= time - latency) {
            head = (head + 1) % cap
            count--
        }
        val minimum = dqValue[head]
        time++

        held = if (minimum < held) minimum else minOf(minimum, held + (1f - held) * release)

        sum += held - gains[pos]
        gains[pos] = held
        val delayed = delay[pos]
        delay[pos] = x
        if (++pos == latency) {
            pos = 0
            // Раз в круг пересчитываем сумму, чтобы не копилась ошибка округления.
            var s = 0.0
            for (g in gains) s += g
            sum = s
        }
        gain = (sum / latency).toFloat()
        return (delayed * gain).coerceIn(-ceiling, ceiling)
    }

    fun reset() {
        delay.fill(0f)
        gains.fill(1f)
        sum = latency.toDouble()
        pos = 0
        head = 0
        count = 0
        time = 0
        held = 1f
        gain = 1f
    }
}
