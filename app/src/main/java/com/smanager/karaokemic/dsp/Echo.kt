package com.smanager.karaokemic.dsp

/**
 * Эхо с повторами. Возвращает только обработанный сигнал (без исходного голоса).
 * Повторы постепенно глохнут по верхам, поэтому не мешают словам.
 */
class Echo(private val sampleRate: Int, maxDelayMs: Int = 800) {
    private val size = sampleRate * maxDelayMs / 1000 + 4
    private val line = FloatArray(size)
    private var write = 0
    private var delay = sampleRate * 0.25f
    private var targetDelay = delay
    private var feedback = 0.3f
    private var damp = 0f

    fun set(delayMs: Float, feedback: Float) {
        targetDelay = (delayMs * sampleRate / 1000f).coerceIn(1f, (size - 3).toFloat())
        // Больше 0.75 нельзя: повторы перестали бы затухать.
        this.feedback = feedback.coerceIn(0f, 0.75f)
    }

    /** Применить время задержки сразу, без плавного перехода. */
    fun snap() {
        delay = targetDelay
    }

    fun process(x: Float): Float {
        // Время меняется плавно, чтобы движение ползунка не щёлкало.
        delay += (targetDelay - delay) * 0.0002f
        val whole = delay.toInt()
        val frac = delay - whole
        var i0 = write - whole
        if (i0 < 0) i0 += size
        var i1 = i0 - 1
        if (i1 < 0) i1 += size
        val tap = line[i0] + (line[i1] - line[i0]) * frac
        damp += (tap - damp) * 0.45f
        var v = x + damp * feedback
        if (v < 1e-20f && v > -1e-20f) v = 0f
        line[write] = v
        if (++write == size) write = 0
        return tap
    }

    fun reset() {
        line.fill(0f)
        damp = 0f
    }
}
