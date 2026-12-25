package com.smanager.karaokemic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAndDevicesTest {
    private val phoneMic = DeviceItem(1, 15, Kind.BUILT_IN, "Микрофон телефона")
    private val am8 = DeviceItem(2, 22, Kind.USB, "fifine Microphone")
    private val webcam = DeviceItem(3, 11, Kind.USB, "Webcam")
    private val jbl = DeviceItem(4, 8, Kind.BLUETOOTH, "JBL Flip 5")
    private val buds = DeviceItem(5, 8, Kind.BLUETOOTH, "Buds")
    private val am8Phones = DeviceItem(6, 22, Kind.USB, "fifine Microphone")

    @Test fun builtInMicIsNeverChosenSilently() {
        assertNull(DeviceChooser.input(listOf(phoneMic), null))
        assertNull(DeviceChooser.input(listOf(phoneMic), am8.key))
    }

    @Test fun builtInMicCanBeChosenByHand() {
        assertEquals(phoneMic, DeviceChooser.input(listOf(phoneMic, am8), phoneMic.key))
        assertTrue(DeviceItem.isBuiltInKey(phoneMic.key))
    }

    @Test fun autoPrefersAm8AndJbl() {
        assertEquals(am8, DeviceChooser.input(listOf(phoneMic, webcam, am8), null))
        assertEquals(webcam, DeviceChooser.input(listOf(phoneMic, webcam), null))
        assertEquals(jbl, DeviceChooser.output(listOf(am8Phones, buds, jbl), null))
    }

    @Test fun autoOutputNeverUsesAm8Headphones() {
        assertNull(DeviceChooser.output(listOf(am8Phones), null))
    }

    @Test fun deviceIsRecognisedAfterReconnect() {
        assertEquals(77, DeviceChooser.input(listOf(am8.copy(id = 77)), am8.key)?.id)
    }

    @Test fun volumeScale() {
        assertEquals(0f, Settings.volumeToGain(0), 0f)
        assertEquals(1f, Settings.volumeToGain(50), 0f)
        assertEquals(4f, Settings.volumeToGain(100), 0f)
    }

    @Test fun settingsReachTheVoiceChain() {
        val p = Settings(effectsOn = false, echo = 50, echoRepeats = 100, highPassHz = 120).toVoiceParams()
        assertEquals(false, p.effectsOn)
        assertEquals(0.5f, p.echoMix, 1e-6f)
        assertEquals(0.75f, p.echoFeedback, 1e-6f)
        assertEquals(120f, p.highPassHz, 0f)
    }
}
