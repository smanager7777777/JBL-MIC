package com.smanager.karaokemic

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import com.smanager.karaokemic.audio.MicController
import com.smanager.karaokemic.audio.RunState

object Diagnostics {
    fun build(context: Context, catalog: DeviceCatalog, s: Settings): String = buildString {
        val am = context.getSystemService(AudioManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        appendLine("КАРАОКЕ-МИКРОФОН $version")
        appendLine("Телефон: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), сборка ${Build.DISPLAY}")
        appendLine("Состояние: " + when (val r = MicController.state.value) {
            RunState.Idle -> "выключен"
            RunState.Starting -> "включается"
            is RunState.Running -> "работает: ${r.mic} → ${r.speaker}"
            is RunState.Failed -> "остановлен: ${r.message}"
        })
        appendLine()
        appendLine("— ЗВУК —")
        appendLine(MicController.diagnostics())
        appendLine()
        appendLine("— СИСТЕМА —")
        appendLine("Музыка сейчас идёт в: " + catalog.musicRoute().joinToString { it.title }.ifEmpty { "неизвестно" })
        appendLine("Музыка играет: ${if (am.isMusicActive) "да" else "нет"}, громкость ${am.getStreamVolume(AudioManager.STREAM_MUSIC)} из ${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
        appendLine("Режим звука: ${am.mode} (0 — обычный)")
        appendLine("Частота системы: ${am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)} Гц, блок ${am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)} кадров")
        appendLine("Экономия батареи: ${if (pm.isPowerSaveMode) "включена" else "выключена"}, работа в фоне без ограничений: ${if (pm.isIgnoringBatteryOptimizations(context.packageName)) "да" else "нет"}")
        appendLine()
        appendLine("— ВХОДЫ —")
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).forEach { appendLine(line(it)) }
        appendLine()
        appendLine("— ВЫХОДЫ —")
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { appendLine(line(it)) }
        appendLine()
        appendLine("— НАСТРОЙКИ —")
        appendLine(s.toString())
        appendLine()
        appendLine("— ПОСЛЕДНИЕ СОБЫТИЯ —")
        append(ErrorLog.text())
    }

    private fun line(d: AudioDeviceInfo) = "${DeviceCatalog.typeName(d.type)} «${d.productName}» id ${d.id}; " +
        "частоты ${d.sampleRates.joinToString().ifEmpty { "любые" }}; каналы ${d.channelCounts.joinToString().ifEmpty { "любые" }}; " +
        "кодировки ${d.encodings.joinToString().ifEmpty { "любые" }}"
}
