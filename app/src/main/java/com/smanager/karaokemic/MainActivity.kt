package com.smanager.karaokemic

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.MediaRouter2
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.smanager.karaokemic.audio.MicController
import com.smanager.karaokemic.audio.RunState
import com.smanager.karaokemic.ui.Actions
import com.smanager.karaokemic.ui.DiagnosticsScreen
import com.smanager.karaokemic.ui.KaraokeTheme
import com.smanager.karaokemic.ui.MainScreen
import com.smanager.karaokemic.ui.UiModel

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private lateinit var audio: AudioManager
    private lateinit var catalog: DeviceCatalog
    private val handler = Handler(Looper.getMainLooper())

    private var settings by mutableStateOf(Settings())
    private var devices by mutableStateOf(DeviceSnapshot())
    private var permissionProblem by mutableStateOf(false)
    private var diagnostics by mutableStateOf<String?>(null)

    private data class DeviceSnapshot(
        val inputs: List<DeviceItem> = emptyList(),
        val outputs: List<DeviceItem> = emptyList(),
        val music: List<DeviceItem> = emptyList(),
        val silenceHint: String? = null,
    )

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasMicPermission()) {
                permissionProblem = false
                MicController.start(this)
            } else {
                permissionProblem = true
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        ErrorLog.init(this)
        volumeControlStream = AudioManager.STREAM_MUSIC
        audio = getSystemService(AudioManager::class.java)
        catalog = DeviceCatalog(audio)
        store = SettingsStore(this)
        // Служба могла продолжать работу, пока экрана не было: тогда её настройки главнее.
        settings = if (MicController.state.value is RunState.Running) MicController.settings else store.load()
        MicController.update(settings)

        setContent {
            KaraokeTheme {
                val run by MicController.state.collectAsState()
                val howl by MicController.howl.collectAsState()
                val text = diagnostics
                if (text != null) {
                    BackHandler { diagnostics = null }
                    DiagnosticsScreen(
                        text = text,
                        onBack = { diagnostics = null },
                        onRefresh = { diagnostics = Diagnostics.build(this, catalog, settings) },
                        onCopy = { copy(text) },
                    )
                } else {
                    MainScreen(
                        ui = UiModel(
                            run = run,
                            settings = settings,
                            inputs = devices.inputs,
                            outputs = devices.outputs,
                            music = devices.music,
                            permissionProblem = permissionProblem,
                            howl = howl,
                            silenceHint = devices.silenceHint,
                        ),
                        actions = actions,
                        peak = MicController::peak,
                        limiting = MicController::limiting,
                    )
                }
            }
        }
    }

    private val actions = object : Actions {
        override fun toggle() {
            when (MicController.state.value) {
                is RunState.Running, RunState.Starting -> MicController.stop(this@MainActivity)
                else -> startMic()
            }
        }

        override fun change(s: Settings) {
            val devicesChanged = s.inputKey != settings.inputKey || s.outputKey != settings.outputKey
            settings = s
            MicController.update(s)
            store.save(s)
            if (devicesChanged) {
                when (MicController.state.value) {
                    is RunState.Running, RunState.Starting -> MicController.start(this@MainActivity)
                    else -> MicController.clearError()
                }
            }
        }

        override fun restoreVolume() {
            // Сбрасываем убавку: громкость «трогается» на единицу и возвращается к прежней.
            val s = settings
            MicController.update(s.copy(volume = if (s.volume > 0) s.volume - 1 else 1))
            handler.postDelayed({ MicController.update(settings) }, 60)
        }

        override fun openOutputSwitcher() {
            val shown = Build.VERSION.SDK_INT >= 34 && try {
                MediaRouter2.getInstance(this@MainActivity).showSystemOutputSwitcher()
            } catch (_: RuntimeException) {
                false
            }
            if (!shown) open(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        }

        override fun openBluetooth() = open(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))

        override fun openAppSettings() = open(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
        )

        override fun openDiagnostics() {
            diagnostics = Diagnostics.build(this@MainActivity, catalog, settings)
        }
    }

    private fun startMic() {
        val wanted = buildList {
            if (!hasMicPermission()) add(Manifest.permission.RECORD_AUDIO)
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        // Без уведомлений работать можно, поэтому их просим только вместе с микрофоном.
        if (Manifest.permission.RECORD_AUDIO in wanted) askPermissions.launch(wanted.toTypedArray())
        else {
            permissionProblem = false
            MicController.start(this)
        }
    }

    private fun hasMicPermission() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: RuntimeException) {
            ErrorLog.add("не открылись настройки: $e")
            Toast.makeText(this, "Откройте настройки телефона вручную", Toast.LENGTH_LONG).show()
        }
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Диагностика", text))
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
    }

    // Список устройств обновляется раз в секунду, только пока экран открыт.
    private val refresh = object : Runnable {
        override fun run() {
            devices = DeviceSnapshot(catalog.inputs(), catalog.outputs(), catalog.musicRoute(), MicController.silenceHint())
            handler.postDelayed(this, 1000)
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasMicPermission()) permissionProblem = false
        refresh.run()
    }

    override fun onStop() {
        handler.removeCallbacks(refresh)
        super.onStop()
    }
}
