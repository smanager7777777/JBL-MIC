package com.smanager.karaokemic.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import com.smanager.karaokemic.DeviceCatalog
import com.smanager.karaokemic.dsp.LatencyController
import com.smanager.karaokemic.dsp.RateConverter
import com.smanager.karaokemic.dsp.VoiceChain
import com.smanager.karaokemic.dsp.VoiceParams
import java.util.concurrent.atomic.AtomicBoolean

enum class StopReason(val message: String) {
    USER("Микрофон выключен"),
    MIC_LOST("Микрофон отключился. Проверьте кабель USB-C и включите микрофон снова."),
    SPEAKER_LOST("Колонка отключилась. Голос остановлен, чтобы не засвистел динамик телефона. Подключите JBL и включите микрофон снова."),
    MIC_ROUTE("Телефон подключил не тот микрофон, поэтому голос остановлен. Отсоедините и снова подсоедините AM8."),
    SPEAKER_ROUTE("Телефон направил голос не в выбранную колонку, поэтому он остановлен. Выберите JBL в шторке и включите микрофон снова."),
    MIC_OPEN("Не удалось открыть микрофон. Отсоедините и снова подсоедините AM8, закройте другие программы записи."),
    SPEAKER_OPEN("Не удалось открыть вывод на колонку. Переподключите JBL по Bluetooth."),
    MIC_STALLED("Микрофон перестал передавать звук. Отсоедините и снова подсоедините AM8."),
    INTERNAL("Произошла ошибка звука. Откройте «Диагностику», скопируйте текст и пришлите его."),
}

/**
 * Голос: микрофон → обработка → колонка.
 *
 * Аудиофокус не запрашивается нигде — поэтому Poweramp продолжает играть.
 * Режим звонка, SCO и VOICE_COMMUNICATION не используются.
 */
class AudioEngine(
    private val context: Context,
    private val input: AudioDeviceInfo,
    private val output: AudioDeviceInfo,
    private val params: () -> VoiceParams,
    private val listener: Listener,
) {
    /** Вызывается из служебных потоков. */
    interface Listener {
        fun onRunning()
        fun onStopped(reason: StopReason, detail: String)
        fun onHowl()
    }

    private class Failure(val reason: StopReason, detail: String) : Exception(detail)

    @Volatile private var record: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var chain: VoiceChain? = null
    @Volatile private var stopReason: StopReason? = null
    @Volatile private var stopDetail = ""
    @Volatile private var verified = false
    @Volatile private var holdMuteUntil = 0L
    @Volatile private var lastRead = 0L
    @Volatile private var lastSound = 0L
    private var badRouteSince = 0L
    private val stopRequested = AtomicBoolean(false)
    private var thread: Thread? = null

    // Цифры для диагностики.
    @Volatile private var setup = "ещё не запускался"
    @Volatile private var underruns = 0
    @Volatile private var dropped = 0
    @Volatile var framesOut = 0L
        private set

    fun start() {
        thread = Thread({ run() }, "karaoke-voice").apply { start() }
    }

    fun stop() = requestStop(StopReason.USER, "", mute = false)

    /** Ждать завершения; вызывать только после [stop]. */
    fun join(ms: Long) {
        thread?.join(ms)
    }

    fun fail(reason: StopReason, detail: String) = requestStop(reason, detail, mute = true)

    /** Мгновенно заглушить голос на время, пока выясняется, что случилось с колонкой. */
    fun holdMute(ms: Long) {
        holdMuteUntil = SystemClock.elapsedRealtime() + ms
        chain?.open = false
        quiet { track?.setVolume(0f) }
    }

    private fun requestStop(reason: StopReason, detail: String, mute: Boolean) {
        if (!stopRequested.compareAndSet(false, true)) return
        stopReason = reason
        stopDetail = detail
        chain?.open = false
        if (mute) {
            quiet { track?.setVolume(0f) }
            quiet { record?.stop() } // разбудить поток, если он ждёт звук
        }
    }

    /** Пик голоса с прошлого вызова: 1 — предел. */
    fun takePeak(): Float = chain?.let { c -> c.peak.also { c.peak = 0f } } ?: 0f

    /** Работал ли лимитер с прошлого вызова. */
    fun takeLimiting(): Boolean = chain?.let { c -> (c.minLimiterGain < 0.95f).also { c.minLimiterGain = 1f } } ?: false

    /** Система подаёт тишину вместо голоса (выключен доступ к микрофону и т. п.). */
    fun isSilenced(): Boolean = quiet { record?.activeRecordingConfiguration?.isClientSilenced } == true

    /** Сколько секунд с микрофона идёт полная цифровая тишина. */
    fun silentSeconds(): Int =
        if (!verified) 0 else ((SystemClock.elapsedRealtime() - lastSound) / 1000).toInt()

    fun routedInput(): AudioDeviceInfo? = quiet { record?.routedDevice }
    fun routedOutput(): AudioDeviceInfo? = quiet { track?.routedDevice }

    /** Вызывается раз в полсекунды из службы: звук идёт туда, куда нужно? */
    fun checkHealth() {
        if (!verified || stopRequested.get()) return
        val now = SystemClock.elapsedRealtime()
        val out = routedOutput()
        val inp = routedInput()
        when {
            out != null && !same(out, output) -> fail(StopReason.SPEAKER_ROUTE, "вывод ушёл в ${describe(out)}")
            inp != null && !same(inp, input) -> fail(StopReason.MIC_ROUTE, "ввод ушёл в ${describe(inp)}")
            out == null || inp == null -> {
                // Маршрут на миг неизвестен: глушим и даём системе полторы секунды.
                holdMute(1000)
                if (badRouteSince == 0L) badRouteSince = now
                else if (now - badRouteSince > 1500) {
                    fail(if (out == null) StopReason.SPEAKER_LOST else StopReason.MIC_LOST, "маршрут неизвестен")
                }
            }
            else -> badRouteSince = 0L
        }
        if (now - lastRead > 2500) fail(StopReason.MIC_STALLED, "нет данных ${now - lastRead} мс")
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            loop()
        } catch (e: Failure) {
            requestStop(e.reason, e.message.orEmpty(), mute = true)
        } catch (e: Throwable) {
            requestStop(StopReason.INTERNAL, e.toString() + " @ " + e.stackTrace.firstOrNull(), mute = true)
        } finally {
            val r = record
            val t = track
            record = null
            track = null
            quiet { r?.stop() }
            quiet { r?.release() }
            quiet { t?.pause() }
            quiet { t?.flush() }
            quiet { t?.release() }
        }
        listener.onStopped(stopReason ?: StopReason.INTERNAL, stopDetail)
    }

    private fun loop() {
        val trk = openTrack().also { track = it }
        val outRate = trk.sampleRate
        val rec = openRecord(outRate).also { record = it }
        val inRate = rec.sampleRate
        val inChannels = rec.channelCount

        val block = inRate / 200 // 5 мс
        val inBuf = FloatArray(block * inChannels)
        val mono = FloatArray(block)
        val converter = RateConverter(inRate, outRate)
        val voice = FloatArray(converter.maxOutput(block))
        val stereo = FloatArray(voice.size * 2)
        var latency = LatencyController(outRate)
        val silence = FloatArray(outRate / 50 * 2)
        val vc = VoiceChain(outRate).also { chain = it }

        trk.setStartThresholdInFrames((outRate / 50).coerceAtMost(trk.bufferSizeInFrames))
        setup = buildString {
            append("вход: ${rec.audioSource.let(::sourceName)}, $inRate Гц, каналов $inChannels, буфер ${rec.bufferSizeInFrames} кадров\n")
            append("выход: $outRate Гц, каналов ${trk.channelCount}, буфер ${trk.bufferSizeInFrames} из ${trk.bufferCapacityInFrames} кадров, ")
            append("режим ${if (trk.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) "быстрый" else "обычный"}\n")
            append("блок обработки: $block кадров")
        }
        trk.play()
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw Failure(StopReason.MIC_OPEN, "запись не началась")

        var written = 0
        fun writeSilence(frames: Int) {
            var left = frames * 2
            while (left > 0) {
                val n = trk.write(silence, 0, minOf(left, silence.size), AudioTrack.WRITE_NON_BLOCKING)
                if (n < 0) throw Failure(StopReason.SPEAKER_OPEN, "write: $n")
                if (n == 0) break
                written += n / 2
                left -= n
            }
        }
        writeSilence(latency.targetFrames)

        val started = SystemClock.elapsedRealtime()
        lastRead = started
        lastSound = started
        var lastRouteCheck = 0L
        var knownUnderruns = trk.underrunCount
        var lastHead = trk.playbackHeadPosition
        var headMoved = started
        var closingBlocks = 0
        var verifiedAt = 0L
        var howlSeen = 1f
        var volumeRestored = true
        var trimming = false

        while (true) {
            // Обычное выключение: даём голосу мягко уйти и заканчиваем.
            if (stopRequested.get()) {
                if (stopReason != StopReason.USER || vc.isSilent || ++closingBlocks > 6) return
            }

            val got = rec.read(inBuf, 0, inBuf.size, AudioRecord.READ_BLOCKING)
            val now = SystemClock.elapsedRealtime()
            if (got < 0) {
                if (stopRequested.get()) return
                throw Failure(StopReason.MIC_LOST, "read: $got")
            }
            if (got == 0) {
                // Запись остановлена извне.
                if (stopRequested.get()) return
                if (now - lastRead > 2500) throw Failure(StopReason.MIC_STALLED, "пустое чтение")
                Thread.sleep(2)
                continue
            }
            lastRead = now
            val frames = got / inChannels
            var any = false
            if (inChannels == 1) {
                for (i in 0 until frames) {
                    val s = inBuf[i]
                    if (s != 0f) any = true
                    mono[i] = s
                }
            } else {
                for (i in 0 until frames) {
                    var s = 0f
                    for (c in 0 until inChannels) s += inBuf[i * inChannels + c]
                    if (s != 0f) any = true
                    mono[i] = s / inChannels
                }
            }
            if (any) lastSound = now

            // Пока маршрут не подтверждён, в колонку идёт только тишина.
            if (!verified && now - lastRouteCheck > 100) {
                lastRouteCheck = now
                val inp = rec.routedDevice
                val out = trk.routedDevice
                if (inp != null && out != null && same(inp, input) && same(out, output)) {
                    verified = true
                    lastSound = now
                    // Пока колонка «просыпалась», мог накопиться лишний запас — начинаем с чистого листа.
                    latency = LatencyController(outRate)
                    trimming = true
                    verifiedAt = now
                    listener.onRunning()
                } else if (now - started > 5000) {
                    if (out == null || !same(out, output)) {
                        throw Failure(StopReason.SPEAKER_ROUTE, "вывод: ${out?.let(::describe)}")
                    }
                    throw Failure(StopReason.MIC_ROUTE, "ввод: ${inp?.let(::describe)}")
                }
            }
            val held = now < holdMuteUntil
            if (held) volumeRestored = false
            else if (!volumeRestored) {
                trk.setVolume(1f)
                volumeRestored = true
            }
            vc.open = verified && !held && !stopRequested.get()

            val n = converter.process(mono, frames, voice)
            vc.process(voice, n, params())
            for (i in 0 until n) {
                stereo[2 * i] = voice[i]
                stereo[2 * i + 1] = voice[i]
            }
            if (vc.howlReduction < howlSeen) listener.onHowl()
            howlSeen = vc.howlReduction

            // Сколько звука ещё ждёт своей очереди. Счётчики могут переполниться — разность верна.
            val head = trk.playbackHeadPosition
            if (head != lastHead) {
                lastHead = head
                headMoved = now
            }
            var fill = written - head
            val u = trk.underrunCount
            if (u != knownUnderruns || fill <= 0) {
                if (u != knownUnderruns) underruns += u - knownUnderruns else underruns++
                knownUnderruns = u
                latency.onUnderrun()
                writeSilence((latency.targetFrames - fill.coerceAtLeast(0)).coerceAtLeast(0))
                fill = written - head
            } else if (verified && now - headMoved > 150 && now - verifiedAt > 1000) {
                // Система ждёт больше звука, чем мы держим в запасе.
                headMoved = now
                latency.onUnderrun()
                writeSilence(outRate / 100)
                fill = written - head
            }

            if (fill > latency.maxFill) trimming = true
            if (trimming && fill <= latency.targetFrames) trimming = false
            if (trimming) {
                dropped++
            } else {
                val w = trk.write(stereo, 0, n * 2, AudioTrack.WRITE_NON_BLOCKING)
                if (w < 0) throw Failure(StopReason.SPEAKER_LOST, "write: $w")
                if (w < n * 2) dropped++
                written += w / 2
                fill += w / 2
                framesOut += w / 2
            }
            converter.setAdjust(latency.onFill(fill, n))
            latencyMs = latency.targetMs
            reserveMs = latency.smoothMs
        }
    }

    @Volatile private var latencyMs = 0
    @Volatile private var reserveMs = 0

    private fun openTrack(): AudioTrack {
        val supported = output.sampleRates
        val rates = buildList {
            if (supported.isEmpty() || 48000 in supported) add(48000)
            supported.filter { it in 32000..96000 }.sortedByDescending { it }.let(::addAll)
            add(48000)
            add(44100)
        }.distinct()
        var error = ""
        for (rate in rates) {
            var t: AudioTrack? = null
            try {
                val frame = 2 * 4
                val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
                // Ёмкость с запасом; реальную задержку держит LatencyController.
                val bytes = maxOf(min, rate * 3 / 10 * frame)
                t = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            // Другие программы не смогут записать голос из вывода.
                            .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setBufferSizeInBytes(bytes)
                    .build()
                if (t.state == AudioTrack.STATE_INITIALIZED && t.setPreferredDevice(output)) return t
                error += "[$rate: state ${t.state}]"
            } catch (e: RuntimeException) {
                error += "[$rate: $e]"
            }
            quiet { t?.release() }
        }
        throw Failure(StopReason.SPEAKER_OPEN, error)
    }

    private fun openRecord(outRate: Int): AudioRecord {
        val supported = input.sampleRates
        val rates = buildList {
            if (supported.isEmpty() || outRate in supported) add(outRate)
            supported.filter { it in 32000..96000 }.sortedByDescending { it }.let(::addAll)
            add(48000)
            add(44100)
        }.distinct()
        val counts = input.channelCounts
        val masks = if (counts.isEmpty() || 1 in counts) {
            listOf(AudioFormat.CHANNEL_IN_MONO, AudioFormat.CHANNEL_IN_STEREO)
        } else {
            listOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)
        }
        val am = context.getSystemService(AudioManager::class.java)
        val sources = buildList {
            // Источник Android специально для караоке: без обработки и с малой задержкой.
            add(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
            if (am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") {
                add(MediaRecorder.AudioSource.UNPROCESSED)
            }
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        var error = ""
        for (source in sources) for (rate in rates) for (mask in masks) {
            var r: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_FLOAT)
                val channels = if (mask == AudioFormat.CHANNEL_IN_MONO) 1 else 2
                @Suppress("MissingPermission") // разрешение проверяет служба до запуска
                r = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setChannelMask(mask).build()
                    )
                    .setBufferSizeInBytes(maxOf(min, rate / 10 * channels * 4))
                    .build()
                if (r.state == AudioRecord.STATE_INITIALIZED && r.setPreferredDevice(input)) return r
                error += "[${sourceName(source)} $rate: state ${r.state}]"
            } catch (e: RuntimeException) {
                error += "[${sourceName(source)} $rate: ${e.message}]"
            }
            quiet { r?.release() }
        }
        throw Failure(StopReason.MIC_OPEN, error.take(600))
    }

    fun diagnostics(): String = buildString {
        appendLine(setup)
        appendLine("факт. вход: ${routedInput()?.let(::describe) ?: "нет"}")
        appendLine("факт. выход: ${routedOutput()?.let(::describe) ?: "нет"}")
        quiet { record?.activeRecordingConfiguration }?.let { c ->
            appendLine("формат микрофона в системе: ${c.format.sampleRate} Гц, каналов ${c.format.channelCount}, кодировка ${c.format.encoding}, заглушен системой: ${if (c.isClientSilenced) "ДА" else "нет"}")
        }
        appendLine("маршрут подтверждён: ${if (verified) "да" else "нет"}")
        appendLine("запас перед выводом: цель $latencyMs мс, сейчас $reserveMs мс (без задержки Bluetooth)")
        append("прерываний: $underruns, отброшено блоков: $dropped, выведено кадров: $framesOut, полная тишина на входе: ${silentSeconds()} с")
    }

    companion object {
        private fun same(a: AudioDeviceInfo, b: AudioDeviceInfo) =
            a.id == b.id || (a.type == b.type && a.isSource == b.isSource && a.productName?.toString() == b.productName?.toString())

        fun describe(d: AudioDeviceInfo) = "${d.productName} [${DeviceCatalog.typeName(d.type)}, id ${d.id}]"

        private fun sourceName(s: Int) = when (s) {
            MediaRecorder.AudioSource.VOICE_PERFORMANCE -> "VOICE_PERFORMANCE"
            MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            MediaRecorder.AudioSource.MIC -> "MIC"
            else -> "источник $s"
        }

        private inline fun <T> quiet(f: () -> T): T? = try {
            f()
        } catch (_: RuntimeException) {
            null
        }
    }
}
