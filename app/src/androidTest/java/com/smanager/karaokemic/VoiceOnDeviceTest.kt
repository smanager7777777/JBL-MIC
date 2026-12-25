package com.smanager.karaokemic

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.smanager.karaokemic.audio.AudioEngine
import com.smanager.karaokemic.audio.MicController
import com.smanager.karaokemic.audio.MicService
import com.smanager.karaokemic.audio.RunState
import com.smanager.karaokemic.audio.StopReason
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Проверки на эмуляторе: встроенный микрофон и динамик вместо AM8 и JBL. */
@RunWith(AndroidJUnit4::class)
class VoiceOnDeviceTest {
    @get:Rule
    val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val am = context.getSystemService(AudioManager::class.java)

    @Before fun prepare() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
        MicController.clearError()
        MicController.update(Settings())
    }

    @After fun cleanUp() {
        DeviceCatalog.speakerAllowedInTests = false
        shell("input keyevent KEYCODE_WAKEUP")
        MicController.stop(context)
        waitFor(3000) { MicController.state.value !is RunState.Running }
    }

    private fun waitFor(ms: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private fun shell(cmd: String): String =
        instrumentation.uiAutomation.executeShellCommand(cmd).use { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).readBytes().decodeToString()
        }

    @Test fun engineRunsAndDoesNotTakeAudioFocus() {
        val focusEvents = CopyOnWriteArrayList<Int>()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener({ focusEvents.add(it) }, android.os.Handler(android.os.Looper.getMainLooper()))
            .build()
        val mic = am.getDevices(AudioManager.GET_DEVICES_INPUTS).first { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).first { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        var running = false
        var stopped: StopReason? = null
        var detail = ""
        ActivityScenario.launch(MainActivity::class.java).use {
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, am.requestAudioFocus(request))
            val engine = AudioEngine(context, mic, speaker, { Settings().toVoiceParams() }, object : AudioEngine.Listener {
                override fun onRunning() { running = true }
                override fun onStopped(reason: StopReason, d: String) { detail = d; stopped = reason }
                override fun onHowl() {}
            })
            engine.start()
            assertTrue("не запустился: $stopped $detail", waitFor(8000) { running || stopped != null } && running)
            val before = engine.framesOut
            Thread.sleep(5000)
            engine.checkHealth()
            val text = engine.diagnostics()
            Log.i("KARAOKE", text)
            println(text)
            assertTrue(text, engine.framesOut - before > 48000 * 3)
            assertEquals(AudioManager.MODE_NORMAL, am.mode)
            engine.stop()
            assertTrue(waitFor(3000) { stopped != null })
            assertEquals(detail, StopReason.USER, stopped)
        }
        assertTrue("аудиофокус потерян: $focusEvents", focusEvents.isEmpty())
        am.abandonAudioFocusRequest(request)
    }

    @Test fun withoutUsbMicShowsWarningInsteadOfUsingPhoneMic() {
        ActivityScenario.launch(MainActivity::class.java).use {
            it.onActivity { a -> MicController.start(a) }
            assertTrue(waitFor(5000) { MicController.state.value is RunState.Failed })
            assertEquals(RunState.Failed(MicService.NO_MIC), MicController.state.value)
        }
    }

    @Test fun withoutBluetoothSpeakerDoesNotUsePhoneSpeaker() {
        val catalog = DeviceCatalog(am)
        val phoneMic = catalog.inputs().first { it.kind == Kind.BUILT_IN }
        assertTrue(catalog.outputs().none { it.kind == Kind.BUILT_IN })
        ActivityScenario.launch(MainActivity::class.java).use {
            MicController.update(Settings(inputKey = phoneMic.key))
            it.onActivity { a -> MicController.start(a) }
            assertTrue(waitFor(5000) { MicController.state.value is RunState.Failed })
            assertEquals(RunState.Failed(MicService.NO_SPEAKER), MicController.state.value)
        }
    }

    @Test fun keepsWorkingWithScreenOffAndStopsFromNotification() {
        DeviceCatalog.speakerAllowedInTests = true
        val catalog = DeviceCatalog(am)
        val phoneMic = catalog.inputs().first { it.kind == Kind.BUILT_IN }
        val speaker = catalog.outputs().first { it.kind == Kind.BUILT_IN }
        ActivityScenario.launch(MainActivity::class.java).use {
            MicController.update(Settings(inputKey = phoneMic.key, outputKey = speaker.key))
            it.onActivity { a -> MicController.start(a) }
            assertTrue("${MicController.state.value}", waitFor(10000) { MicController.state.value is RunState.Running })

            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(1000)
            shell("input keyevent KEYCODE_SLEEP")
            Thread.sleep(8000) // дольше, чем система терпит микрофон в фоне без службы
            val engine = MicController.engine!!
            val before = engine.framesOut
            Thread.sleep(4000)
            assertTrue("${MicController.state.value}", MicController.state.value is RunState.Running)
            assertTrue(engine.framesOut - before > 48000 * 2)
            assertTrue("система заглушила микрофон в фоне", !engine.isSilenced())

            val nm = context.getSystemService(NotificationManager::class.java)
            val note = nm.activeNotifications.firstOrNull { n -> n.notification.actions?.any { a -> a.title == "Стоп" } == true }
            assertNotNull("нет уведомления с кнопкой «Стоп»", note)
            note!!.notification.actions.first { a -> a.title == "Стоп" }.actionIntent.send()
            assertTrue(waitFor(4000) { MicController.state.value == RunState.Idle })
            shell("input keyevent KEYCODE_WAKEUP")
        }
    }
}
