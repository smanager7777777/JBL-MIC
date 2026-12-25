package com.smanager.karaokemic.dsp

import kotlin.math.abs

/** Настройки обработки голоса. Неизменяемый объект: звуковой поток читает его целиком. */
data class VoiceParams(
    /** Усиление голоса, 1 — без изменений. */
    val gain: Float = 1f,
    val highPassHz: Float = 100f,
    val effectsOn: Boolean = true,
    val echoMix: Float = 0.25f,
    val echoDelayMs: Float = 260f,
    val echoFeedback: Float = 0.3f,
    val reverbMix: Float = 0.25f,
    val reverbSize: Float = 0.5f,
    val howlGuard: Boolean = true,
)

/**
 * Весь путь голоса: срез низов → громкость → эхо → реверберация → лимитер → плавное включение.
 * Моно, обработка «на месте». Не создаёт объектов во время работы.
 */
class VoiceChain(private val sampleRate: Int, fadeInMs: Int = 1500) {
    private val highPass = HighPass(sampleRate)
    private val echo = Echo(sampleRate)
    private val reverb = Reverb(sampleRate)
    private val limiter = Limiter(sampleRate)
    private val howl = HowlGuard(sampleRate, limiter.ceiling)

    private var gain = -1f
    private var echoMix = 0f
    private var reverbMix = 0f
    private var effectsClean = true
    private var lastRequestedGain = -1f
    private var howlGain = 1f

    private val fadeInStep = 1f / (sampleRate * fadeInMs / 1000f)
    private val fadeOutStep = 1f / (sampleRate * 0.008f)
    private var fade = 0f

    /** false — на выходе тишина (звук уходит за 8 мс); true — голос плавно нарастает. */
    @Volatile
    var open = false

    /** Самый громкий отсчёт до лимитера с прошлого чтения; для индикатора уровня. */
    @Volatile
    var peak = 0f

    /** Самое сильное вмешательство лимитера с прошлого чтения; 1 — не вмешивался. */
    @Volatile
    var minLimiterGain = 1f

    /** Во сколько раз голос убавлен защитой от свиста; 1 — не убавлен. */
    @Volatile
    var howlReduction = 1f
        private set

    val isSilent: Boolean get() = fade == 0f

    fun process(buf: FloatArray, n: Int, p: VoiceParams) {
        if (n <= 0) return
        highPass.setCutoff(p.highPassHz)
        echo.set(p.echoDelayMs, p.echoFeedback)
        reverb.setSize(p.reverbSize)

        // Человек сам подвинул громкость — снимаем убавку от свиста.
        if (p.gain != lastRequestedGain || !p.howlGuard) {
            lastRequestedGain = p.gain
            howlGain = 1f
        }
        if (gain < 0f) {
            gain = p.gain
            echo.snap()
        }

        val echoTarget = if (p.effectsOn) p.echoMix else 0f
        val reverbTarget = if (p.effectsOn) p.reverbMix else 0f
        val smooth = 1f - 1f / (sampleRate * 0.02f) // около 20 мс
        val effectsNeeded = echoTarget > 0f || reverbTarget > 0f || echoMix > 1e-4f || reverbMix > 1e-4f
        if (!effectsNeeded && !effectsClean) {
            echo.reset()
            reverb.reset()
            effectsClean = true
        }
        if (effectsNeeded) effectsClean = false

        var localPeak = peak
        var localMin = minLimiterGain
        val isOpen = open
        for (i in 0 until n) {
            val gainTarget = p.gain * howlGain
            gain = gainTarget + (gain - gainTarget) * smooth
            val raw = buf[i]
            val dry = highPass.process(if (raw.isFinite()) raw else 0f) * gain

            var mixed = dry
            if (effectsNeeded) {
                echoMix = echoTarget + (echoMix - echoTarget) * smooth
                reverbMix = reverbTarget + (reverbMix - reverbTarget) * smooth
                val e = echo.process(dry) * echoMix
                mixed += e + reverb.process(dry + e * 0.5f) * reverbMix
            }

            val a = abs(mixed)
            if (a > localPeak) localPeak = a
            if (howl.process(mixed) && p.howlGuard && isOpen) {
                howlGain *= 0.4f
                howl.reset()
            }

            val limited = limiter.process(mixed)
            if (limiter.gain < localMin) localMin = limiter.gain

            fade = if (isOpen) minOf(1f, fade + fadeInStep) else maxOf(0f, fade - fadeOutStep)
            buf[i] = limited * fade * fade
        }
        peak = localPeak
        minLimiterGain = localMin
        howlReduction = howlGain
    }
}
