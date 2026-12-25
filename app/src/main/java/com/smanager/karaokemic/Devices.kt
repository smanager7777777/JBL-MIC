package com.smanager.karaokemic

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager

enum class Kind { USB, BLUETOOTH, WIRED, BUILT_IN, OTHER }

/** Устройство в понятном для экрана виде. */
data class DeviceItem(val id: Int, val type: Int, val kind: Kind, val name: String) {
    /** Номер id меняется при каждом подключении, поэтому запоминаем тип и имя. */
    val key: String get() = "$type|$name"

    val title: String
        get() = when (kind) {
            Kind.USB -> "$name (USB)"
            Kind.BLUETOOTH -> "$name (Bluetooth)"
            Kind.WIRED -> "$name (провод)"
            Kind.BUILT_IN -> name
            Kind.OTHER -> name
        }

    companion object {
        fun isBuiltInKey(key: String) = key.startsWith("${AudioDeviceInfo.TYPE_BUILTIN_MIC}|")
    }
}

/** Правила выбора устройств. Отдельно от Android, чтобы их можно было проверить тестами. */
object DeviceChooser {
    /** «Авто» — только USB-микрофон. Встроенный микрофон сам не выбирается никогда. */
    fun input(list: List<DeviceItem>, key: String?): DeviceItem? =
        if (key != null) list.firstOrNull { it.key == key }
        else preferred(list.filter { it.kind == Kind.USB }, "fifine", "am8")

    /** «Авто» — только Bluetooth-колонка. */
    fun output(list: List<DeviceItem>, key: String?): DeviceItem? =
        if (key != null) list.firstOrNull { it.key == key }
        else preferred(list.filter { it.kind == Kind.BLUETOOTH }, "jbl", "flip")

    private fun preferred(list: List<DeviceItem>, vararg names: String) =
        list.firstOrNull { d -> names.any { d.name.contains(it, ignoreCase = true) } } ?: list.firstOrNull()
}

class DeviceCatalog(private val am: AudioManager) {
    fun inputs(): List<DeviceItem> = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        .filter { it.type in INPUT_TYPES }.map(::item).distinctBy { it.key }

    fun outputs(): List<DeviceItem> = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.type in OUTPUT_TYPES || (speakerAllowedInTests && it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) }.map(::item).distinctBy { it.key }

    fun find(item: DeviceItem, input: Boolean): AudioDeviceInfo? =
        am.getDevices(if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.id == item.id }

    /** Куда система сейчас отправляет обычную музыку, в том числе Poweramp. */
    fun musicRoute(): List<DeviceItem> = try {
        am.getAudioDevicesForAttributes(MEDIA).map(::item)
    } catch (_: RuntimeException) {
        emptyList()
    }

    companion object {
        /** Включается только автотестами на эмуляторе, где нет Bluetooth-колонки. */
        internal var speakerAllowedInTests = false

        val MEDIA: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val USB = setOf(
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        )
        private val WIRED = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE,
        )
        private val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        private val BUILT_IN = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        )

        // Bluetooth-микрофонов здесь нет намеренно: они включают режим звонка (SCO) и портят музыку.
        private val INPUT_TYPES = USB + setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_MIC)

        // Динамика телефона здесь нет намеренно: рядом с микрофоном он засвистит.
        private val OUTPUT_TYPES = USB + WIRED + BLUETOOTH + setOf(AudioDeviceInfo.TYPE_HDMI)

        fun item(d: AudioDeviceInfo): DeviceItem = item(d.id, d.type, d.productName?.toString().orEmpty())

        private fun item(id: Int, type: Int, rawName: String): DeviceItem {
            val kind = when (type) {
                in USB -> Kind.USB
                in BLUETOOTH -> Kind.BLUETOOTH
                in WIRED -> Kind.WIRED
                in BUILT_IN -> Kind.BUILT_IN
                else -> Kind.OTHER
            }
            val name = when (type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Микрофон телефона"
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Динамик телефона"
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Разговорный динамик"
                else -> rawName.removePrefix("USB-Audio - ").trim().ifEmpty { typeName(type) }
            }
            return DeviceItem(id, type, kind, name)
        }

        fun typeName(type: Int): String = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILTIN_SPEAKER"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "BUILTIN_EARPIECE"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "BUILTIN_SPEAKER_SAFE"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB_ACCESSORY"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "BLE_SPEAKER"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HEADPHONES"
            AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "REMOTE_SUBMIX"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            else -> "TYPE_$type"
        }
    }
}
