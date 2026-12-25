package com.smanager.karaokemic.dsp

/**
 * Держит запас звука перед выводом как можно меньше.
 * Начинаем с маленького запаса; если звук прервался — увеличиваем на 10 мс.
 */
class LatencyController(private val sampleRate: Int, startMs: Int = 40, private val maxMs: Int = 200) {
    var targetFrames = frames(startMs)
        private set
    private var smooth = targetFrames.toDouble()

    val targetMs: Int get() = targetFrames * 1000 / sampleRate
    val smoothMs: Int get() = (smooth * 1000 / sampleRate).toInt()

    /** Больше этого копить нельзя: лишнее отбрасывается, иначе вырастет задержка. */
    val maxFill: Int get() = targetFrames + frames(60)

    fun onUnderrun() {
        targetFrames = minOf(targetFrames + frames(10), frames(maxMs))
        smooth = targetFrames.toDouble()
    }

    /** Сколько кадров сейчас ждёт вывода → поправка скорости для [RateConverter]. */
    fun onFill(fillFrames: Int, blockFrames: Int): Double {
        val k = (blockFrames.toDouble() / sampleRate).coerceAtMost(1.0) // сглаживание около 1 с
        smooth += (fillFrames - smooth) * k
        val errorSeconds = (smooth - targetFrames) / sampleRate
        return (errorSeconds * 0.1).coerceIn(-MAX_ADJUST, MAX_ADJUST)
    }

    private fun frames(ms: Int) = sampleRate * ms / 1000

    companion object {
        /** 0,3 % — на слух незаметно. */
        const val MAX_ADJUST = 0.003
    }
}
