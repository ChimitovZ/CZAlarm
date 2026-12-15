package ru.czalarm

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun SettingsScreen(
    state: AlarmScreenState, onBack: () -> Unit, onVacation: () -> Unit,
    onTheme: () -> Unit, onTest: () -> Unit,
) {
    val context = LocalContext.current
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    val back = { if (diagnostics) diagnostics = false else onBack() }
    BackHandler(onBack = back)
    val settingsScroll = rememberScrollState()
    val diagnosticScroll = rememberScrollState()
    MaterialTheme(colorScheme = alarmColors()) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 22.dp)) {
                    TextButton(onClick = back) { Text("‹  Назад") }
                    Column(
                        Modifier.verticalScroll(if (diagnostics) diagnosticScroll else settingsScroll)
                            .padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(if (diagnostics) "Диагностика" else "Настройки",
                            style = MaterialTheme.typography.headlineLarge)
                        if (diagnostics) {
                            Diagnostics(state, onTest)
                        } else {
                            Section("Будильник")
                            Option("Звук", remember(state) { AlarmSound.title(context) }) {
                                context.startActivity(Intent(context, SoundSettingsActivity::class.java))
                            }
                            Option("Режим отпуска", state.resume?.let { "До ${Ui.date(it)}" } ?: "Выключен", onVacation)
                            Option("Диагностика", "Разрешения, громкость и пробный звонок") { diagnostics = true }
                            Text("Звонок продолжается до выключения или повтора. Кнопки громкости откладывают сигнал.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Section("Оформление")
                            Option("Тема", listOf("Как в системе", "Светлая", "Тёмная")[Ui.themeMode(context)], onTheme)
                            Backgrounds.HOME.Picker("Фон главного экрана")
                            Backgrounds.CARD.Picker("Картинка ближайшего будильника")
                            Backgrounds.RING.Picker("Фон звонка")
                            Section("Приложение")
                            Option("Обновления", "CZAlarm " + context.packageManager.getPackageInfo(context.packageName, 0).versionName) {
                                context.startActivity(Intent(context, UpdateActivity::class.java))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Option(title: String, description: String, action: () -> Unit) {
    Card(onClick = action, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
            Text("›", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

private data class Check(val title: String, val hint: String, val intent: Intent? = null, val optional: Boolean = false)

private fun Context.checks(state: AlarmScreenState): List<Check> = buildList {
    val app = Uri.fromParts("package", packageName, null)
    val manager = getSystemService(NotificationManager::class.java)
    val audio = getSystemService(AudioManager::class.java)
    val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    val exact = AlarmScheduler(this@checks).canSchedule()
    add(if (!exact) Check("Точные будильники",
        "Выберите CZAlarm и разрешите установку будильников и напоминаний.",
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
    else Check("Точные будильники", "Разрешены"))
    add(when {
        !manager.areNotificationsEnabled() -> Check("Уведомления", "Включите уведомления CZAlarm.",
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        RingService.ensureChannel(this@checks).importance < NotificationManager.IMPORTANCE_HIGH ->
            Check("Уведомления сигнала", "Включите канал «Сигнал будильника» и всплывающие уведомления.",
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, RingService.CHANNEL))
        else -> Check("Уведомления", "Показ сигнала разрешён")
    })
    if (Build.VERSION.SDK_INT >= 34) add(if (!manager.canUseFullScreenIntent())
        Check("Экран блокировки", "Разрешите CZAlarm показывать полноэкранные уведомления.",
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
    else Check("Экран блокировки", "Полноэкранный показ разрешён"))
    if (Build.VERSION.SDK_INT >= 29) add(if (!Settings.canDrawOverlays(this@checks))
        Check("Поверх приложений", "Чтобы видеть звонок при работе с телефоном, выберите CZAlarm и разрешите показ поверх других приложений.",
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app), true)
    else Check("Поверх приложений", "Разрешено"))
    val muted = volume == 0 || audio.isStreamMute(AudioManager.STREAM_ALARM)
    add(if (muted || volume * 2 < max)
        Check("Громкость · $volume из $max", (if (muted) "Звук выключен." else "Громкость низкая.") +
            " Выберите среднюю или высокую громкость и прослушайте мелодию.",
            Intent(this@checks, SoundSettingsActivity::class.java), !muted)
    else Check("Громкость", "$volume из $max"))
    val battery = when (Build.MANUFACTURER.lowercase()) {
        "xiaomi", "poco", "redmi" -> "В настройках CZAlarm выберите «Контроль активности» или «Экономия заряда», затем «Нет ограничений». Проверьте фоновый автозапуск."
        "samsung" -> "В разделе «Батарея» выберите «Без ограничений». Проверьте, что CZAlarm не в списке приложений в глубоком сне."
        "huawei", "honor" -> "В разделе «Запуск приложений» отключите автоматическое управление для CZAlarm и разрешите автозапуск и работу в фоне."
        else -> "Откройте «Батарея» или «Использование батареи» и разрешите работу CZAlarm в фоне без ограничений."
    }
    add(if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
        Check("Батарея", "Оптимизация отключена")
    else Check("Батарея", "Если сигнал запаздывает, проверьте ограничения. $battery",
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app), true))
    val next = state.alarms.filter { it.enabled }.minOfOrNull { it.armedAt }
    add(when {
        next == null -> Check("Расписание", "Нет включённых будильников", optional = true)
        next <= System.currentTimeMillis() -> Check("Расписание", "Проверьте разрешение на точные будильники и заново включите будильник.",
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
        else -> {
            val time = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
            Check("Ближайший звонок", "${Ui.date(time.toLocalDate())}, ${Ui.time(time.hour, time.minute)}")
        }
    })
}

private fun Context.openSetting(intent: Intent) {
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    for (target in listOf(intent, fallback, Intent(Settings.ACTION_SETTINGS))) {
        try {
            startActivity(target)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
    Toast.makeText(this, "Откройте настройки Android вручную", Toast.LENGTH_LONG).show()
}

@Composable
private fun Diagnostics(state: AlarmScreenState, onTest: () -> Unit) {
    val context = LocalContext.current
    val checks = remember(state) { context.checks(state) }
    val colors = MaterialTheme.colorScheme
    Text("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
    Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text("Проверить через 10 секунд") }
    Text("Можно заблокировать экран. Проверка длится до минуты и работает даже в отпуске. Обычный звонок имеет приоритет.",
        style = MaterialTheme.typography.bodyMedium)
    checks.sortedBy { if (it.intent == null) 2 else if (it.optional) 1 else 0 }.forEach { check ->
        val issue = check.intent != null
        val color = when {
            !issue -> colors.primary
            check.optional -> if (Ui.dark(context)) Color(0xffffcc80) else Color(0xff895000)
            else -> colors.error
        }
        Card(colors = CardDefaults.cardColors(containerColor = if (issue) color.copy(alpha = 0.10f) else colors.surface,
            contentColor = colors.onSurface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val status = when {
                    !issue -> if (check.optional) "" else "✓ "
                    check.optional -> "Рекомендация · "
                    else -> "Исправить · "
                }
                Text(status + check.title, color = color, style = MaterialTheme.typography.titleMedium)
                Text(check.hint, style = MaterialTheme.typography.bodyMedium)
                check.intent?.let {
                    TextButton(onClick = { context.openSetting(it) }) { Text("Открыть настройки", color = color) }
                }
            }
        }
    }
}
