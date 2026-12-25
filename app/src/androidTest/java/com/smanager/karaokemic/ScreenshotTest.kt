package com.smanager.karaokemic

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.smanager.karaokemic.audio.RunState
import com.smanager.karaokemic.ui.Actions
import com.smanager.karaokemic.ui.DiagnosticsScreen
import com.smanager.karaokemic.ui.KaraokeTheme
import com.smanager.karaokemic.ui.MainScreen
import com.smanager.karaokemic.ui.UiModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Снимки экрана в разных состояниях и проверка кнопок. */
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val am8 = DeviceItem(2, 22, Kind.USB, "fifine Microphone")
    private val phoneMic = DeviceItem(1, 15, Kind.BUILT_IN, "Микрофон телефона")
    private val jbl = DeviceItem(4, 8, Kind.BLUETOOTH, "JBL Flip 5")

    private var changed: Settings? = null
    private var toggles = 0
    private val actions = object : Actions {
        override fun toggle() { toggles++ }
        override fun change(s: Settings) { changed = s }
        override fun restoreVolume() {}
        override fun openOutputSwitcher() {}
        override fun openBluetooth() {}
        override fun openAppSettings() {}
        override fun openDiagnostics() {}
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        save(name)
    }

    private fun save(name: String) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "shots")
        dir.mkdirs()
        val image = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
            .copy(Bitmap.Config.ARGB_8888, false)
        val small = Bitmap.createScaledBitmap(image, 540, image.height * 540 / image.width, true)
        File(dir, "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }
    }

    private fun show(ui: UiModel) = compose.setContent {
        KaraokeTheme { MainScreen(ui, actions, peak = { 0.35f }, limiting = { false }) }
    }

    @Test fun ready() {
        show(UiModel(inputs = listOf(phoneMic, am8), outputs = listOf(jbl), music = listOf(jbl)))
        shot("1-ready")
        compose.onNodeWithText("Включить микрофон").performClick()
        assertEquals(1, toggles)
        compose.onNodeWithText("Размер зала").performScrollTo()
        shot("2-effects")
        compose.onNodeWithText("Без эффектов").performScrollTo().performClick()
        assertEquals(false, changed?.effectsOn)
        compose.onNodeWithText("Диагностика").performScrollTo()
        shot("3-bottom")
    }

    @Test fun nothingConnected() {
        show(UiModel(inputs = listOf(phoneMic), music = listOf(am8)))
        shot("4-nothing")
    }

    @Test fun musicGoesToAm8() {
        compose.mainClock.autoAdvance = false
        show(UiModel(RunState.Running(am8.title, jbl.title), Settings(), listOf(am8), listOf(jbl), listOf(am8)))
        compose.mainClock.advanceTimeBy(500)
        save("5-running")
    }

    @Test fun phoneMicNeedsConfirmation() {
        show(UiModel(inputs = listOf(phoneMic), outputs = listOf(jbl), music = listOf(jbl)))
        compose.onNodeWithText("Авто: USB-микрофон").performScrollTo().performClick()
        compose.onNodeWithText("Микрофон телефона").performClick()
        assertEquals(null, changed)
        compose.onNode(isDialog()).assertExists()
        compose.onNodeWithText("Включить для проверки").performClick()
        assertEquals(phoneMic.key, changed?.inputKey)
    }

    @Test fun diagnostics() {
        compose.setContent {
            KaraokeTheme { DiagnosticsScreen("КАРАОКЕ-МИКРОФОН 1.0.1\nТелефон: realme\nAndroid 16", {}, {}, {}) }
        }
        shot("6-diagnostics")
    }
}
