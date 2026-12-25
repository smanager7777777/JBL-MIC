package com.smanager.karaokemic

import android.content.Context
import com.smanager.karaokemic.dsp.VoiceParams

/** Всё, что человек может настроить на экране. Числа — в единицах ползунков. */
data class Settings(
    val volume: Int = 40,
    val effectsOn: Boolean = true,
    val echo: Int = 25,
    val echoDelayMs: Int = 260,
    val echoRepeats: Int = 35,
    val reverb: Int = 25,
    val reverbSize: Int = 50,
    val highPassHz: Int = 100,
    val howlGuard: Boolean = true,
    /** Ключ устройства или null — «Авто». */
    val inputKey: String? = null,
    val outputKey: String? = null,
) {
    fun toVoiceParams() = VoiceParams(
        gain = volumeToGain(volume),
        highPassHz = highPassHz.toFloat(),
        effectsOn = effectsOn,
        echoMix = echo / 100f,
        echoDelayMs = echoDelayMs.toFloat(),
        echoFeedback = echoRepeats / 100f * 0.75f,
        reverbMix = reverb / 100f,
        reverbSize = reverbSize / 100f,
        howlGuard = howlGuard,
    )

    companion object {
        /** 0 — тишина, 50 — как с микрофона, 100 — в 4 раза громче. */
        fun volumeToGain(v: Int): Float {
            val x = v.coerceIn(0, 100) / 50f
            return x * x
        }
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): Settings {
        val d = Settings()
        return Settings(
            volume = prefs.getInt("volume", d.volume),
            effectsOn = prefs.getBoolean("effectsOn", d.effectsOn),
            echo = prefs.getInt("echo", d.echo),
            echoDelayMs = prefs.getInt("echoDelayMs", d.echoDelayMs),
            echoRepeats = prefs.getInt("echoRepeats", d.echoRepeats),
            reverb = prefs.getInt("reverb", d.reverb),
            reverbSize = prefs.getInt("reverbSize", d.reverbSize),
            highPassHz = prefs.getInt("highPassHz", d.highPassHz),
            howlGuard = prefs.getBoolean("howlGuard", d.howlGuard),
            inputKey = prefs.getString("inputKey", null),
            outputKey = prefs.getString("outputKey", null),
        )
    }

    fun save(s: Settings) {
        prefs.edit()
            .putInt("volume", s.volume)
            .putBoolean("effectsOn", s.effectsOn)
            .putInt("echo", s.echo)
            .putInt("echoDelayMs", s.echoDelayMs)
            .putInt("echoRepeats", s.echoRepeats)
            .putInt("reverb", s.reverb)
            .putInt("reverbSize", s.reverbSize)
            .putInt("highPassHz", s.highPassHz)
            .putBoolean("howlGuard", s.howlGuard)
            // Встроенный микрофон не запоминаем: он только для разовой проверки.
            .putString("inputKey", s.inputKey?.takeUnless { DeviceItem.isBuiltInKey(it) })
            .putString("outputKey", s.outputKey)
            .apply()
    }
}
