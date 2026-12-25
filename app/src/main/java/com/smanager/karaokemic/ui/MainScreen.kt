package com.smanager.karaokemic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smanager.karaokemic.DeviceChooser
import com.smanager.karaokemic.DeviceItem
import com.smanager.karaokemic.Kind
import com.smanager.karaokemic.R
import com.smanager.karaokemic.Settings
import com.smanager.karaokemic.audio.RunState
import kotlinx.coroutines.delay
import kotlin.math.log10
import kotlin.math.roundToInt

data class UiModel(
    val run: RunState = RunState.Idle,
    val settings: Settings = Settings(),
    val inputs: List<DeviceItem> = emptyList(),
    val outputs: List<DeviceItem> = emptyList(),
    val music: List<DeviceItem> = emptyList(),
    val permissionProblem: Boolean = false,
    val howl: Boolean = false,
    val silenceHint: String? = null,
)

interface Actions {
    fun toggle()
    fun change(s: Settings)
    fun restoreVolume()
    fun openOutputSwitcher()
    fun openBluetooth()
    fun openAppSettings()
    fun openDiagnostics()
}

@Composable
fun MainScreen(ui: UiModel, actions: Actions, peak: () -> Float, limiting: () -> Boolean) {
    val s = ui.settings
    val mic = DeviceChooser.input(ui.inputs, s.inputKey)
    val speaker = DeviceChooser.output(ui.outputs, s.outputKey)
    val running = ui.run is RunState.Running

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "Караоке-микрофон",
            style = MaterialTheme.typography.headlineMedium,
            color = Palette.text,
            modifier = Modifier.semantics { heading() },
        )

        Routes(ui, mic, speaker)
        PowerButton(ui.run, actions::toggle)
        LevelMeter(running, peak, limiting)
        Warnings(ui, mic, speaker, actions)

        Section("Громкость голоса") {
            LabeledSlider("Громкость", s.volume, 0..100, "%") { actions.change(s.copy(volume = it)) }
        }

        Section("Эффекты") {
            Button(
                onClick = { actions.change(s.copy(effectsOn = !s.effectsOn)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                shape = RoundedCornerShape(16.dp),
                colors = if (s.effectsOn) {
                    ButtonDefaults.buttonColors(containerColor = Palette.raised, contentColor = Palette.text)
                } else {
                    ButtonDefaults.buttonColors(containerColor = Palette.amber, contentColor = Palette.onAmber)
                },
            ) {
                Text(if (s.effectsOn) "Без эффектов" else "Вернуть эффекты", style = MaterialTheme.typography.labelLarge)
            }
            if (s.effectsOn) {
                LabeledSlider("Эхо", s.echo, 0..100, "%") { actions.change(s.copy(echo = it)) }
                LabeledSlider("Пауза между повторами", s.echoDelayMs, 80..600, " мс") { actions.change(s.copy(echoDelayMs = it)) }
                LabeledSlider("Число повторов", s.echoRepeats, 0..100, "%") { actions.change(s.copy(echoRepeats = it)) }
                LabeledSlider("Реверберация (зал)", s.reverb, 0..100, "%") { actions.change(s.copy(reverb = it)) }
                LabeledSlider("Размер зала", s.reverbSize, 0..100, "%") { actions.change(s.copy(reverbSize = it)) }
            } else {
                Text("Сейчас звучит чистый голос.", style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
            }
        }

        DeviceSection(ui, mic, speaker, actions)

        Section("Защита от свиста") {
            ToggleRow(
                "Убавлять голос при свисте",
                "Если колонка засвистела, приложение само сделает голос тише.",
                s.howlGuard,
            ) { actions.change(s.copy(howlGuard = it)) }
            LabeledSlider("Срез низких частот", s.highPassHz, 60..250, " Гц") { actions.change(s.copy(highPassHz = it)) }
            Text(
                "Больше — меньше гула и стука. Обычно хватает 100 Гц. Ограничитель громкости включён всегда.",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.muted,
            )
        }

        Section("Чтобы не выключалось с погашенным экраном") {
            Text(
                "Откройте настройки приложения, найдите пункт про батарею и разрешите работу в фоне.",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.text,
            )
            BigOutlined("Настройки приложения", actions::openAppSettings)
        }

        BigOutlined("Диагностика", actions::openDiagnostics)
        Text(
            "Голос не записывается и никуда не отправляется. Доступа к интернету у приложения нет.",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.muted,
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
}

// ---------- Что куда идёт ----------

@Composable
private fun Routes(ui: UiModel, mic: DeviceItem?, speaker: DeviceItem?) {
    val run = ui.run
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (run is RunState.Running) {
            RouteLine("Микрофон работает", run.mic, true)
            RouteLine("Голос звучит в", run.speaker, true)
        } else {
            RouteLine("Микрофон", mic?.title ?: "не найден", mic != null)
            RouteLine("Колонка", speaker?.title ?: "не найдена", speaker != null)
        }
        val music = ui.music.joinToString { it.title }.ifEmpty { "неизвестно" }
        RouteLine("Музыка телефона идёт в", music, ui.music.none { musicProblem(it, speaker) })
    }
}

@Composable
private fun RouteLine(label: String, value: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(if (ok) Palette.live else Palette.hot))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
        }
    }
}

/** Музыка идёт не туда: в сам микрофон (AM8) или в динамик, хотя колонка есть. */
private fun musicProblem(music: DeviceItem, speaker: DeviceItem?): Boolean = when {
    speaker != null -> music.type != speaker.type || music.name != speaker.name
    else -> music.kind == Kind.USB
}

// ---------- Главная кнопка ----------

@Composable
private fun PowerButton(run: RunState, onClick: () -> Unit) {
    val on = run is RunState.Running
    val busy = run is RunState.Starting
    val container = if (on) Palette.live else if (busy) Palette.raised else Palette.amber
    val content = if (on) Palette.onLive else if (busy) Palette.text else Palette.onAmber
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(148.dp),
        shape = RoundedCornerShape(32.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Icon(
                painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(52.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    on -> "Выключить микрофон"
                    busy -> "Включаю…"
                    else -> "Включить микрофон"
                },
                fontSize = 23.sp,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ---------- Индикатор уровня ----------

@Composable
private fun LevelMeter(running: Boolean, peak: () -> Float, limiting: () -> Boolean) {
    var level by remember { mutableFloatStateOf(0f) }
    var hot by remember { mutableStateOf(false) }
    LaunchedEffect(running) {
        level = 0f
        hot = false
        var hotUntil = 0
        while (running) {
            // Шкала от −48 дБ до предела.
            val db = 20f * log10(peak().coerceAtLeast(1e-6f))
            val now = ((db + 48f) / 48f).coerceIn(0f, 1f)
            level = maxOf(now, level - 0.04f)
            hotUntil = if (limiting()) 10 else hotUntil - 1
            hot = hotUntil > 0
            delay(50)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = "Уровень голоса" },
        ) {
            val count = 24
            val gap = 4.dp.toPx()
            val w = (size.width - gap * (count - 1)) / count
            for (i in 0 until count) {
                val lit = level * count > i + 0.01f
                val color: Color = when {
                    !lit -> Palette.raised
                    i >= 22 -> Palette.hot
                    i >= 17 -> Palette.amber
                    else -> Palette.live
                }
                drawRoundRect(
                    color,
                    topLeft = androidx.compose.ui.geometry.Offset(i * (w + gap), 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
            }
        }
        Text(
            when {
                !running -> "Уровень голоса"
                hot -> "Слишком громко: ограничитель сдерживает звук"
                else -> "Уровень голоса в норме"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (hot) Palette.amber else Palette.muted,
        )
    }
}

// ---------- Предупреждения ----------

@Composable
private fun Warnings(ui: UiModel, mic: DeviceItem?, speaker: DeviceItem?, actions: Actions) {
    val run = ui.run
    if (run is RunState.Failed) Warning("Микрофон остановлен", run.message)
    if (ui.permissionProblem) {
        Warning(
            "Нет доступа к микрофону",
            "Без него приложение не услышит голос. Откройте настройки приложения → «Разрешения» → «Микрофон» → «Разрешить».",
            "Открыть настройки", actions::openAppSettings,
        )
    }
    if (ui.howl) {
        Warning(
            "Похоже на свист, голос убавлен",
            "Отойдите с микрофоном подальше от колонок или сделайте голос тише.",
            "Вернуть громкость", actions::restoreVolume,
        )
    }
    ui.silenceHint?.let { Warning("Голоса не слышно", it) }

    if (run is RunState.Running || run is RunState.Starting) {
        if (speaker != null && ui.music.any { musicProblem(it, speaker) }) MusicHint(ui, actions)
        return
    }
    if (mic == null) {
        Warning(
            if (ui.settings.inputKey == null) "USB-микрофон не найден" else "Выбранный микрофон не найден",
            "Подключите AM8 к телефону и включите OTG в настройках телефона. " +
                "Микрофон телефона сам не включится; для проверки его можно выбрать ниже.",
        )
    }
    if (speaker == null) {
        Warning(
            if (ui.settings.outputKey == null) "Bluetooth-колонка не найдена" else "Выбранная колонка не найдена",
            "Если JBL уже подключена, телефон мог переключить звук на AM8. Нажмите кнопку и выберите JBL Flip 5 в списке.",
            "Выбрать, куда идёт звук", actions::openOutputSwitcher,
            "Настройки Bluetooth", actions::openBluetooth,
        )
    } else if (ui.music.any { musicProblem(it, speaker) }) {
        MusicHint(ui, actions)
    }
}

@Composable
private fun MusicHint(ui: UiModel, actions: Actions) = Warning(
    "Музыка идёт не в ту колонку",
    "Сейчас: ${ui.music.joinToString { it.title }}. Нажмите кнопку и выберите JBL Flip 5. " +
        "Или вручную: опустите шторку, на плитке Poweramp нажмите значок устройства и выберите JBL.",
    "Выбрать, куда идёт музыка", actions::openOutputSwitcher,
)

@Composable
private fun Warning(
    title: String,
    text: String,
    button: String? = null,
    onClick: () -> Unit = {},
    second: String? = null,
    onSecond: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.warn).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.onWarn)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.onWarn)
        if (button != null) {
            Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(16.dp)) {
                Text(button, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
        if (second != null) {
            TextButton(onSecond, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(second, style = MaterialTheme.typography.labelLarge, color = Palette.onWarn)
            }
        }
    }
}

// ---------- Выбор устройств ----------

@Composable
private fun DeviceSection(ui: UiModel, mic: DeviceItem?, speaker: DeviceItem?, actions: Actions) {
    var choosing by remember { mutableStateOf<String?>(null) }
    var confirmBuiltIn by remember { mutableStateOf<DeviceItem?>(null) }
    val s = ui.settings

    Section("Устройства") {
        PickerRow("Микрофон", if (s.inputKey == null) "Авто: USB-микрофон" else mic?.title ?: "выбранный не подключён") { choosing = "in" }
        PickerRow("Колонка для голоса", if (s.outputKey == null) "Авто: Bluetooth-колонка" else speaker?.title ?: "выбранная не подключена") { choosing = "out" }
    }

    when (choosing) {
        "in" -> PickerDialog(
            "Микрофон", "Авто: USB-микрофон", ui.inputs, s.inputKey, { choosing = null },
        ) { d ->
            choosing = null
            if (d?.kind == Kind.BUILT_IN) confirmBuiltIn = d else actions.change(s.copy(inputKey = d?.key))
        }
        "out" -> PickerDialog(
            "Колонка для голоса", "Авто: Bluetooth-колонка", ui.outputs, s.outputKey, { choosing = null },
        ) { d ->
            choosing = null
            actions.change(s.copy(outputKey = d?.key))
        }
    }

    confirmBuiltIn?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmBuiltIn = null },
            title = { Text("Включить микрофон телефона?") },
            text = {
                Text(
                    "Он подходит только для проверки и рядом с колонкой легко засвистит. " +
                        "Убавьте громкость голоса. После перезапуска приложения снова будет выбран USB-микрофон.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            confirmButton = {
                TextButton({ confirmBuiltIn = null; actions.change(s.copy(inputKey = d.key)) }) {
                    Text("Включить для проверки", style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton({ confirmBuiltIn = null }) { Text("Отмена", style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
}

@Composable
private fun PickerRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.raised)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
        }
        Text("Изменить", style = MaterialTheme.typography.labelLarge, color = Palette.amber)
    }
}

@Composable
private fun PickerDialog(
    title: String,
    auto: String,
    list: List<DeviceItem>,
    selected: String?,
    onDismiss: () -> Unit,
    onPick: (DeviceItem?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PickerOption(auto, selected == null) { onPick(null) }
                list.forEach { d -> PickerOption(d.title, selected == d.key) { onPick(d) } }
                if (list.isEmpty()) {
                    Text("Подключённых устройств пока нет.", style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Закрыть", style = MaterialTheme.typography.labelLarge) } },
    )
}

@Composable
private fun PickerOption(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
    }
}

// ---------- Кирпичики ----------

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = Palette.text,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

@Composable
private fun LabeledSlider(label: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Column {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Palette.text)
            Text("$value$unit", style = MaterialTheme.typography.labelLarge, color = Palette.amber)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { v -> v.roundToInt().let { if (it != value) onChange(it) } },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.fillMaxWidth().height(52.dp).semantics { contentDescription = label },
        )
    }
}

@Composable
private fun ToggleRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange, Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun BigOutlined(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 58.dp), shape = RoundedCornerShape(16.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = Palette.text)
    }
}

// ---------- Диагностика ----------

@Composable
fun DiagnosticsScreen(text: String, onBack: () -> Unit, onRefresh: () -> Unit, onCopy: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Диагностика", style = MaterialTheme.typography.headlineMedium, color = Palette.text)
        Button(onCopy, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Скопировать", style = MaterialTheme.typography.labelLarge)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onRefresh, Modifier.weight(1f).heightIn(min = 54.dp), shape = RoundedCornerShape(16.dp)) {
                Text("Обновить", style = MaterialTheme.typography.labelLarge, color = Palette.text)
            }
            OutlinedButton(onBack, Modifier.weight(1f).heightIn(min = 54.dp), shape = RoundedCornerShape(16.dp)) {
                Text("Назад", style = MaterialTheme.typography.labelLarge, color = Palette.text)
            }
        }
        SelectionContainer(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)).background(Palette.card)
                .verticalScroll(rememberScrollState()).padding(14.dp),
        ) {
            Text(text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = Palette.text)
        }
    }
}
