package com.smanager.karaokemic.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.smanager.karaokemic.DeviceCatalog
import com.smanager.karaokemic.DeviceChooser
import com.smanager.karaokemic.DeviceItem
import com.smanager.karaokemic.ErrorLog
import com.smanager.karaokemic.MainActivity
import com.smanager.karaokemic.R
import com.smanager.karaokemic.Settings
import com.smanager.karaokemic.dsp.VoiceParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface RunState {
    data object Idle : RunState
    data object Starting : RunState
    data class Running(val mic: String, val speaker: String) : RunState
    data class Failed(val message: String) : RunState
}

/** Связь экрана и службы: состояние, настройки «на лету», показатели. */
object MicController {
    internal val mutableState = MutableStateFlow<RunState>(RunState.Idle)
    val state: StateFlow<RunState> get() = mutableState

    @Volatile var settings = Settings()
        private set
    @Volatile internal var voice: VoiceParams = settings.toVoiceParams()
        private set
    @Volatile internal var engine: AudioEngine? = null
    @Volatile var lastDiagnostics = "ещё не запускался"
        internal set

    /** Когда защита от свиста последний раз убавила голос. */
    val howl = MutableStateFlow(false)

    fun update(s: Settings) {
        if (s.volume != settings.volume) howl.value = false
        settings = s
        voice = s.toVoiceParams()
    }

    fun peak(): Float = engine?.takePeak() ?: 0f
    fun limiting(): Boolean = engine?.takeLimiting() ?: false

    /** Подсказка, если микрофон открыт, а звука с него нет совсем. */
    fun silenceHint(): String? {
        val e = engine ?: return null
        return when {
            e.isSilenced() ->
                "Телефон не пускает звук с микрофона. Проверьте, не выключен ли «Доступ к микрофону» в шторке и не записывает ли звук другая программа."
            e.silentSeconds() >= 4 ->
                "С микрофона идёт полная тишина. Проверьте, не выключен ли звук на самом AM8 и не убавлена ли на нём громкость."
            else -> null
        }
    }

    fun diagnostics(): String = engine?.diagnostics() ?: "сейчас выключен; прошлый запуск:\n$lastDiagnostics"

    fun start(context: Context) {
        context.startForegroundService(Intent(context, MicService::class.java).setAction(MicService.START))
    }

    fun stop(context: Context) {
        if (state.value is RunState.Failed || state.value is RunState.Idle) return
        context.startService(Intent(context, MicService::class.java).setAction(MicService.STOP))
    }

    fun clearError() {
        if (mutableState.value is RunState.Failed) mutableState.value = RunState.Idle
    }
}

class MicService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var am: AudioManager
    private lateinit var catalog: DeviceCatalog
    private var wakeLock: PowerManager.WakeLock? = null
    private var engine: AudioEngine? = null
    private var inputItem: DeviceItem? = null
    private var outputItem: DeviceItem? = null
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ErrorLog.init(this)
        am = getSystemService(AudioManager::class.java)
        catalog = DeviceCatalog(am)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RUN, "Микрофон работает", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, "Микрофон остановился", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // без звука: он прервал бы музыку
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> startVoice()
            STOP -> stopVoice()
            else -> if (engine == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finish("Нет разрешения на микрофон. Разрешите его в настройках приложения.")
            return
        }
        try {
            startForeground(NOTIFICATION_RUN, runNotification("Включаю…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: RuntimeException) {
            ErrorLog.add("startForeground: $e")
            finish("Телефон не разрешил работу в фоне. Откройте приложение и включите микрофон ещё раз.")
            return
        }
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ALERT)

        // Повторный запуск — например, сменили колонку на ходу.
        engine?.let { old ->
            engine = null
            old.stop()
            old.join(1500)
        }

        val s = MicController.settings
        val mic = DeviceChooser.input(catalog.inputs(), s.inputKey)
        val speaker = DeviceChooser.output(catalog.outputs(), s.outputKey)
        val micInfo = mic?.let { catalog.find(it, input = true) }
        val speakerInfo = speaker?.let { catalog.find(it, input = false) }
        if (micInfo == null) {
            finish(NO_MIC)
            return
        }
        if (speakerInfo == null) {
            finish(NO_SPEAKER)
            return
        }
        inputItem = mic
        outputItem = speaker
        MicController.howl.value = false
        MicController.mutableState.value = RunState.Starting
        if (wakeLock == null) {
            @Suppress("WakelockTimeout") // отпускается в onDestroy, караоке может идти весь вечер
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "karaokemic:voice")
                .apply { setReferenceCounted(false); acquire() }
        }
        startWatching()

        lateinit var created: AudioEngine
        created = AudioEngine(this, micInfo, speakerInfo, { MicController.voice }, object : AudioEngine.Listener {
            override fun onRunning() {
                main.post { if (engine === created) onEngineRunning(created) }
            }

            override fun onStopped(reason: StopReason, detail: String) {
                main.post { if (engine === created) onEngineStopped(created, reason, detail) }
            }

            override fun onHowl() {
                main.post {
                    ErrorLog.add("сработала защита от свиста")
                    MicController.howl.value = true
                }
            }
        })
        engine = created
        MicController.engine = created
        created.start()
    }

    private fun onEngineRunning(e: AudioEngine) {
        val mic = e.routedInput()?.let(DeviceCatalog::item)?.title ?: inputItem?.title.orEmpty()
        val speaker = e.routedOutput()?.let(DeviceCatalog::item)?.title ?: outputItem?.title.orEmpty()
        MicController.mutableState.value = RunState.Running(mic, speaker)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_RUN, runNotification("$mic → $speaker"))
    }

    private fun onEngineStopped(e: AudioEngine, reason: StopReason, detail: String) {
        MicController.lastDiagnostics = e.diagnostics()
        if (reason == StopReason.USER) {
            finish(null)
        } else {
            ErrorLog.add("${reason.name}: $detail")
            finish(reason.message)
        }
    }

    private fun stopVoice() {
        val e = engine
        if (e == null) finish(null) else {
            MicController.lastDiagnostics = e.diagnostics()
            e.stop()
            // Страховка: если система «зависла» на чтении микрофона.
            main.postDelayed({ if (engine === e) finish(null) }, 1500)
        }
    }

    /** error == null — обычное выключение. */
    private fun finish(error: String?) {
        engine?.stop()
        engine = null
        MicController.engine = null
        MicController.mutableState.value = if (error == null) RunState.Idle else RunState.Failed(error)
        if (error != null) {
            ErrorLog.add(error)
            // После startForegroundService система требует показать уведомление службы хотя бы на миг.
            try {
                startForeground(NOTIFICATION_RUN, runNotification("Останавливаю…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } catch (_: RuntimeException) {
            }
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ALERT, alertNotification(error))
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- Слежение за устройствами ----------

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            val e = engine ?: return
            if (removed.any { it.isSink && it.id == outputItem?.id }) e.fail(StopReason.SPEAKER_LOST, "колонка исчезла из списка")
            else if (removed.any { it.isSource && it.id == inputItem?.id }) e.fail(StopReason.MIC_LOST, "микрофон исчез из списка")
        }
    }

    /** Система предупреждает «сейчас станет шумно» чуть раньше, чем переключит звук на динамик. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            engine?.holdMute(2000)
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            engine?.checkHealth()
            main.postDelayed(this, 500)
        }
    }

    private fun startWatching() {
        if (watching) return
        watching = true
        am.registerAudioDeviceCallback(deviceCallback, main)
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        main.postDelayed(watchdog, 500)
    }

    override fun onDestroy() {
        if (watching) {
            am.unregisterAudioDeviceCallback(deviceCallback)
            unregisterReceiver(noisyReceiver)
        }
        main.removeCallbacksAndMessages(null)
        engine?.stop()
        engine = null
        MicController.engine = null
        if (MicController.state.value !is RunState.Failed) MicController.mutableState.value = RunState.Idle
        wakeLock?.release()
        wakeLock = null
        super.onDestroy()
    }

    // ---------- Уведомления ----------

    private fun openApp() = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun runNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MicService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_RUN)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Микрофон включён")
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Стоп", stop).build())
            .build()
    }

    private fun alertNotification(text: String) = Notification.Builder(this, CHANNEL_ALERT)
        .setSmallIcon(R.drawable.ic_mic)
        .setContentTitle("Микрофон остановлен")
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(openApp())
        .setAutoCancel(true)
        .build()

    companion object {
        const val START = "com.smanager.karaokemic.START"
        const val STOP = "com.smanager.karaokemic.STOP"
        private const val CHANNEL_RUN = "run"
        private const val CHANNEL_ALERT = "alert"
        private const val NOTIFICATION_RUN = 1
        private const val NOTIFICATION_ALERT = 2

        const val NO_MIC =
            "USB-микрофон не найден. Подключите AM8 к телефону и проверьте, что в настройках телефона включён OTG."
        const val NO_SPEAKER =
            "Bluetooth-колонка не найдена. Если JBL подключена, выберите её в шторке: после подключения AM8 телефон мог переключить звук на него."
    }
}
