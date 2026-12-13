package ru.czalarm

import android.Manifest
import android.app.NotificationManager
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.media.AudioManager
import android.os.PowerManager
import java.time.Instant
import java.time.ZoneId
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private var skippedAlarm: Alarm? = null
    private lateinit var scheduler: AlarmScheduler
    private var screenState by mutableStateOf<AlarmScreenState?>(null)
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshScreen() }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshScreen()
            showRingingAlarm()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        scheduler = AlarmScheduler(this)
        RingService.ensureChannel(this)
        val bars = if (Ui.dark(this)) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            screenState?.let { state ->
                AlarmScreen(
                    state = state,
                    onEdit = ::editAlarm,
                    onToggle = ::toggleAlarm,
                    onSkip = ::skipAlarm,
                    onUndo = ::undoSkip,
                    onExpire = {
                        skippedAlarm = null
                        refreshScreen()
                    },
                    onVacation = ::vacation,
                    onTheme = ::chooseTheme,
                    onDiagnostics = ::diagnostics,
                    onSound = { startActivity(Intent(this, SoundSettingsActivity::class.java)) },
                    onUpdates = { startActivity(Intent(this, UpdateActivity::class.java)) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Ui.watch(
            this, changes, AlarmScheduler.CHANGED, RingService.RING_CHANGED,
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
        )
    }

    override fun onResume() {
        super.onResume()
        scheduler.restore(false)
        refreshScreen()
        showRingingAlarm()
        if (Build.VERSION.SDK_INT >= 33 && RingService.session() == null &&
            !getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            !getPreferences(MODE_PRIVATE).getBoolean(NOTIFICATION_ASKED, false)
        ) {
            requestNotifications()
        }
    }

    override fun onStop() {
        unregisterReceiver(changes)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showRingingAlarm()
    }

    private fun showRingingAlarm() {
        val session = RingService.session()
        if (session != null && hasWindowFocus()) startActivity(RingService.screen(this, session))
    }

    private fun refreshScreen() {
        screenState = AlarmScreenState(
            scheduler.load(), LocalDate.now(), permissionPrompt(), scheduler.vacation(), skippedAlarm
        )
    }

    private fun editAlarm(alarm: Alarm?) {
        AlarmEditor(this, scheduler, alarm).show()
    }

    private fun toggleAlarm(alarm: Alarm, enabled: Boolean) {
        scheduler.update(
            Alarm(alarm.id, alarm.label, alarm.hour, alarm.minute, alarm.days, alarm.interval, enabled)
        )
    }

    private fun skipAlarm(alarm: Alarm) {
        if (scheduler.skipUpcoming(alarm.id, alarm.armedAt)) skippedAlarm = alarm
        refreshScreen()
    }

    private fun undoSkip(alarm: Alarm) {
        if (!scheduler.undoSkip(alarm)) {
            Toast.makeText(this, "Не удалось восстановить звонок. Проверьте расписание", Toast.LENGTH_LONG).show()
        }
        skippedAlarm = null
        refreshScreen()
    }

    private fun chooseTheme() {
        AlertDialog.Builder(this).setTitle("Тема")
            .setSingleChoiceItems(arrayOf("Как в системе", "Светлая", "Тёмная"), Ui.themeMode(this)) { dialog, mode ->
                dialog.dismiss()
                Ui.setThemeMode(this, mode)
                recreate()
            }.setNegativeButton("Отмена", null).show()
    }

    private fun vacation() {
        val tomorrow = LocalDate.now().plusDays(1)
        val current = scheduler.vacation()
        val initial = current ?: tomorrow
        val dialog = AlertDialog.Builder(this).setTitle("Режим отпуска")
            .setMessage(
                "Выберите первый день, когда будильники снова должны звонить. " +
                    "Разовые сигналы перенесутся на этот день. Текущие звонки и повторы прекратятся."
            )
            .setPositiveButton("Выбрать дату") { _, _ ->
                DatePickerDialog(this, { _, year, month, day ->
                    val date = LocalDate.of(year, month + 1, day)
                    if (date > LocalDate.now()) {
                        skippedAlarm = null
                        scheduler.setVacation(date)
                        refreshScreen()
                    }
                }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                    datePicker.minDate = tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.show()
            }.setNegativeButton("Назад", null)
        if (current != null) dialog.setNeutralButton("Завершить отпуск") { _, _ ->
            skippedAlarm = null
            scheduler.setVacation(null)
            refreshScreen()
        }
        dialog.show()
    }

    private fun diagnostics() {
        val manager = getSystemService(NotificationManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val alarms = scheduler.load().filter { it.enabled }
        val next = alarms.minOfOrNull { it.armedAt }
        val overlayAllowed = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)
        val schedule = when {
            next == null -> "Нет включённых будильников"
            !scheduler.canSchedule() || next <= System.currentTimeMillis() -> "Проверьте расписание и разрешения"
            else -> {
                val time = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
                "По расписанию · ${Ui.date(time.toLocalDate())}, ${Ui.time(time.hour, time.minute)}"
            }
        }
        val report = listOf(
            if (scheduler.canSchedule()) "Точные будильники разрешены" else "Нет разрешения на точные будильники",
            when {
                !manager.areNotificationsEnabled() -> "Уведомления отключены"
                RingService.ensureChannel(this).importance < NotificationManager.IMPORTANCE_HIGH ->
                    "Уведомления сигнала ограничены"
                else -> "Уведомления включены"
            },
            if (needsFullScreenPermission(manager)) "Полноэкранный показ запрещён" else "Полноэкранный показ разрешён",
            if (overlayAllowed) "Показ поверх приложений разрешён" else "Показ поверх приложений ограничен",
            when {
                audio.isStreamMute(AudioManager.STREAM_ALARM) || volume == 0 -> "Звук будильника выключен"
                volume * 4 <= max -> "Низкая громкость · $volume из $max"
                else -> "Громкость будильника · $volume из $max"
            },
            if (power.isIgnoringBatteryOptimizations(packageName)) "Оптимизация батареи отключена"
                else "Оптимизация батареи включена",
            schedule,
            "Проверка работает и в отпуске. При совпадении с будильником прозвучит обычный сигнал."
        )
        AlertDialog.Builder(this).setTitle("Диагностика будильника")
            .setMessage(report.joinToString("\n\n"))
            .setPositiveButton("Проверить через 10 секунд") { _, _ ->
                val message = when {
                    RingService.session() != null -> "Сначала завершите текущий звонок"
                    scheduler.scheduleTest() -> "Проверка через 10 секунд. Можно заблокировать экран"
                    else -> "Не удалось запланировать проверку. Разрешите точные будильники"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun permissionPrompt(): PermissionPrompt? {
        val manager = getSystemService(NotificationManager::class.java)
        val app = Uri.fromParts("package", packageName, null)
        return when {
            !scheduler.canSchedule() -> PermissionPrompt("Разрешить точные будильники") {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            }
            !manager.areNotificationsEnabled() -> PermissionPrompt(
                "Разрешить уведомления будильника", ::requestNotifications
            )
            RingService.ensureChannel(this).importance < NotificationManager.IMPORTANCE_HIGH ->
                PermissionPrompt("Включить показ сигнала на экране") {
                    startActivity(
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, RingService.CHANNEL)
                    )
                }
            needsFullScreenPermission(manager) ->
                PermissionPrompt("Разрешить будильник поверх блокировки") {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
                }
            Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(this) ->
                PermissionPrompt("Показывать будильник поверх других приложений") {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, "Настройка недоступна на этом устройстве", Toast.LENGTH_SHORT).show()
                    }
                }
            else -> null
        }
    }

    private fun needsFullScreenPermission(manager: NotificationManager): Boolean =
        Build.VERSION.SDK_INT >= 34 && !manager.canUseFullScreenIntent()

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!getPreferences(MODE_PRIVATE).getBoolean(NOTIFICATION_ASKED, false) ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        ) {
            getPreferences(MODE_PRIVATE).edit { putBoolean(NOTIFICATION_ASKED, true) }
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    private companion object {
        const val NOTIFICATION_ASKED = "notificationAsked"
    }
}
