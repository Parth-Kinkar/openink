package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.focus.FocusManager
import io.github.parthkinkar.openink.focus.FocusPhaseKind
import io.github.parthkinkar.openink.focus.FocusRun
import io.github.parthkinkar.openink.focus.FocusSettings
import io.github.parthkinkar.openink.focus.FocusSound
import io.github.parthkinkar.openink.focus.FocusState
import io.github.parthkinkar.openink.storage.TaskStore
import kotlinx.coroutines.delay

/*
 * Wiring of the focus timer UI (FocusUi.kt) to [FocusManager]. The clock ticks only inside
 * [FocusScope], so a running timer recomposes just the chip / strip / card, not whole screens.
 */

/** Focus sessions per task, for the "3 ×" on task rows; empty while "Link sessions to tasks" is off. */
val LocalFocusCounts = staticCompositionLocalOf<Map<String, Int>> { emptyMap() }

private fun FocusPhaseKind.ui() = when (this) {
    FocusPhaseKind.FOCUS -> FocusPhase.FOCUS
    FocusPhaseKind.SHORT_BREAK -> FocusPhase.SHORT_BREAK
    FocusPhaseKind.LONG_BREAK -> FocusPhase.LONG_BREAK
}

private fun FocusPhase.kind() = when (this) {
    FocusPhase.FOCUS -> FocusPhaseKind.FOCUS
    FocusPhase.SHORT_BREAK -> FocusPhaseKind.SHORT_BREAK
    FocusPhase.LONG_BREAK -> FocusPhaseKind.LONG_BREAK
}

private fun option(t: io.github.parthkinkar.openink.model.TaskItem, tasks: TaskStore.State) =
    FocusTaskOption(t.id, t.title, tasks.list(t.listId)?.colorArgb, t.done)

private fun FocusSound.ui() = when (this) {
    FocusSound.OFF -> FocusSoundKind.OFF
    FocusSound.BINAURAL -> FocusSoundKind.BINAURAL
    FocusSound.WHITE -> FocusSoundKind.WHITE
    FocusSound.PINK -> FocusSoundKind.PINK
    FocusSound.BROWN -> FocusSoundKind.BROWN
}

private fun FocusSoundKind.sound() = when (this) {
    FocusSoundKind.OFF -> FocusSound.OFF
    FocusSoundKind.BINAURAL -> FocusSound.BINAURAL
    FocusSoundKind.WHITE -> FocusSound.WHITE
    FocusSoundKind.PINK -> FocusSound.PINK
    FocusSoundKind.BROWN -> FocusSound.BROWN
}

internal fun focusUi(
    st: FocusState, s: FocusSettings, now: Long, tasks: TaskStore.State,
    soundPlaying: Boolean = false, soundPaused: Boolean = false,
): FocusTimerUi {
    val every = s.longBreakEvery
    val running = st.run == FocusRun.RUNNING || st.run == FocusRun.PAUSED
    val len = s.minutes(st.phase) * 60
    val index = when {
        st.run == FocusRun.FOCUS_DONE -> st.done
        st.run == FocusRun.BREAK_OVER || st.phase == FocusPhaseKind.FOCUS -> st.done + 1
        else -> st.done
    }.coerceIn(0, every)
    return FocusTimerUi(
        status = when (st.run) {
            FocusRun.IDLE -> FocusStatus.IDLE
            FocusRun.RUNNING -> FocusStatus.RUNNING
            FocusRun.PAUSED -> FocusStatus.PAUSED
            FocusRun.FOCUS_DONE -> FocusStatus.FOCUS_DONE
            FocusRun.BREAK_OVER -> FocusStatus.BREAK_OVER
        },
        phase = st.phase.ui(),
        remainingSeconds = when {
            running -> ((st.remainingMs(now) + 999) / 1000).toInt()
            st.run == FocusRun.IDLE -> len
            else -> 0
        },
        totalSeconds = if (running) (st.totalMs / 1000).toInt() else len,
        sessionIndex = index,
        sessionsPerCycle = every,
        focusMinutes = s.focusMinutes,
        shortBreakMinutes = s.shortBreakMinutes,
        longBreakMinutes = s.longBreakMinutes,
        nextBreakMinutes = s.minutes(st.nextBreak),
        linkTasksEnabled = s.linkTasks,
        linkedTask = if (s.linkTasks) st.taskId?.let { tasks.task(it) }?.let { option(it, tasks) } else null,
        availableTasks = if (s.linkTasks) tasks.open.take(80).map { option(it, tasks) } else emptyList(),
        sound = FocusSoundUi(
            sound = s.sound.ui(),
            beat = BinauralBeat.entries.firstOrNull { it.hz == s.beatHz } ?: BinauralBeat.CALM_10,
            volume = s.soundVolume,
            expanded = s.soundOpen,
            playing = soundPlaying,
            paused = soundPaused && s.sound != FocusSound.OFF,
        ),
    )
}

/** The timer as the UI shows it, ticking once a second while it runs. */
@Composable
fun rememberFocusUi(): FocusTimerUi {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val st by app.focus.state.collectAsState()
    val s by app.focus.settings.collectAsState()
    val tasks by app.tasks.state.collectAsState()
    val soundPlaying by app.focus.soundPlaying.collectAsState()
    val soundPause by app.focus.soundPause.collectAsState()
    var now by remember { mutableLongStateOf(FocusManager.now()) }
    LaunchedEffect(st) {
        now = FocusManager.now()
        while (st.run == FocusRun.RUNNING) {
            // Wake just after the shown second changes (the time left is rounded up).
            val toNext = ((st.endAt - FocusManager.now()) % 1000).let { if (it <= 0) 1000 else it }
            delay(toNext + 15)
            now = FocusManager.now()
        }
    }
    return focusUi(st, s, now, tasks, soundPlaying, soundPause != FocusManager.SoundPause.NONE)
}

/** Runs [content] with the live timer; only this scope recomposes each second. */
@Composable
fun FocusScope(content: @Composable (FocusTimerUi) -> Unit) = content(rememberFocusUi())

/** Whether Android lets the timer's end alarm ring exactly ("Alarms & reminders", Android 12+). */
internal fun exactAlarmsAllowed(context: android.content.Context) = android.os.Build.VERSION.SDK_INT < 31 ||
    context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()

/** Opens Android's "Alarms & reminders" switch for Openink. */
internal fun openExactAlarmSettings(context: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    runCatching {
        context.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${context.packageName}"))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** Every card button, wired. The first Start without exact alarms asks once to allow them. */
private class FocusActions(val app: OpeninkApp, val ask: () -> Unit) {
    val focus get() = app.focus
    var askExact by mutableStateOf(false)
    fun start() {
        ask()
        val prefs = app.getSharedPreferences("focus_ui", android.content.Context.MODE_PRIVATE)
        if (!exactAlarmsAllowed(app) && !prefs.getBoolean("exactAsked", false)) {
            prefs.edit().putBoolean("exactAsked", true).apply()
            askExact = true
        }
        focus.start()
    }
}

@Composable
private fun ExactAlarmDialog(a: FocusActions) {
    if (!a.askExact) return
    val context = LocalContext.current
    OiDialog(onDismiss = { a.askExact = false }, width = 420.dp, gap = 14.dp) {
        DlgTitle("End on time?", Sym.Alarm)
        DlgText("While Openink is closed, Android lets it ring at the exact end of a phase only if \"Alarms & reminders\" is allowed for it. Without it, the end can come a few minutes late. You can change this later in Settings → Focus.")
        DlgActions {
            DlgButton("Not now", { a.askExact = false }, DlgKind.Quiet)
            DlgButton("Allow", { a.askExact = false; openExactAlarmSettings(context) }, DlgKind.Primary)
        }
    }
}

@Composable
private fun rememberFocusActions(): FocusActions {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val ask = rememberFocusNotificationAsk()
    return remember(ask) { FocusActions(app, ask) }
}

/** Asks once for notifications (Android 13+) when a timer starts; once allowed, shows the timer's notification. */
@Composable
private fun rememberFocusNotificationAsk(): () -> Unit {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) app.focus.repost() }
    return remember(launcher) {
        {
            val prefs = app.getSharedPreferences("focus_ui", android.content.Context.MODE_PRIVATE)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !io.github.parthkinkar.openink.tasks.TaskReminders.allowed(app) && !prefs.getBoolean("asked", false)) {
                prefs.edit().putBoolean("asked", true).apply()
                launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun WiredCard(ui: FocusTimerUi, onClose: () -> Unit) {
    val a = rememberFocusActions()
    FocusTimerCard(
        state = ui,
        onClose = onClose,
        onPickPhase = { a.focus.pick(it.kind()) },
        onStart = { a.start() },
        onPause = { a.focus.pause() },
        onResume = { a.focus.resume() },
        onAddFiveMinutes = { a.focus.addFive() },
        onSkip = { a.focus.skip() },
        onReset = { a.focus.reset() },
        onPickTask = { a.focus.linkTask(it) },
        onToggleTaskDone = { id -> a.app.tasks.state.value.task(id)?.let { a.app.tasks.setDone(id, !it.done) } },
        onPickSound = { a.focus.pickSound(it.sound()) },
        onPickBeat = { a.focus.pickBeat(it.hz) },
        onSoundVolume = { a.focus.setSoundVolume(it) },
        onSoundExpandedChange = { a.focus.setSoundOpen(it) },
    )
    ExactAlarmDialog(a)
}

/** The timer card below its button (editor cluster, Home top bar). Put it in the button's Box. */
@Composable
fun FocusCardPopup(open: Boolean, onDismiss: () -> Unit, ui: FocusTimerUi, alignEnd: Boolean = true) {
    val a = rememberFocusActions()
    FocusTimerPopup(
        expanded = open,
        state = ui,
        onDismiss = onDismiss,
        onPickPhase = { a.focus.pick(it.kind()) },
        onStart = { a.start() },
        onPause = { a.focus.pause() },
        onResume = { a.focus.resume() },
        onAddFiveMinutes = { a.focus.addFive() },
        onSkip = { a.focus.skip() },
        onReset = { a.focus.reset() },
        onPickTask = { a.focus.linkTask(it) },
        onToggleTaskDone = { id -> a.app.tasks.state.value.task(id)?.let { a.app.tasks.setDone(id, !it.done) } },
        onPickSound = { a.focus.pickSound(it.sound()) },
        onPickBeat = { a.focus.pickBeat(it.hz) },
        onSoundVolume = { a.focus.setSoundVolume(it) },
        onSoundExpandedChange = { a.focus.setSoundOpen(it) },
        alignEnd = alignEnd,
    )
    ExactAlarmDialog(a)
}

/** The timer card beside the sidebar or rail ([railWidth] wide), bottom-aligned with it. */
@Composable
fun FocusSideCardPopup(open: Boolean, onDismiss: () -> Unit, ui: FocusTimerUi, railWidth: Dp) {
    if (!open) return
    val d = LocalDensity.current
    Popup(
        alignment = Alignment.BottomStart,
        offset = with(d) { IntOffset((railWidth + 12.dp).roundToPx(), -(16.dp).roundToPx()) },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) { Box(Modifier.padding(4.dp)) { WiredCard(ui, onDismiss) } }
}

/** Home top bar: the "Focus" pill (live time while running) and its card. */
@Composable
fun FocusTopButtonWired(compact: Boolean) {
    var open by remember { mutableStateOf(false) }
    FocusScope { ui ->
        Box {
            LibraryFocusTopButton(ui, compact) { open = !open }
            FocusCardPopup(open, { open = false }, ui)
        }
    }
}

/** Settings → Focus. */
@Composable
fun FocusSettingsWired() {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.focus.settings.collectAsState()
    val log by app.focus.log.collectAsState()
    val today = log.days[FocusManager.dayOf(FocusManager.now())] ?: (0 to 0)
    fun set(f: (FocusSettings) -> FocusSettings) = app.focus.updateSettings(f)
    FocusSettingsSection(
        state = FocusSettingsUi(
            focusMinutes = s.focusMinutes, shortBreakMinutes = s.shortBreakMinutes, longBreakMinutes = s.longBreakMinutes,
            longBreakEvery = s.longBreakEvery, autoStartBreaks = s.autoStartBreaks, autoStartFocus = s.autoStartFocus,
            keepScreenOnFocus = s.keepScreenOn, alertSound = s.alertSound, alertVibrate = s.alertVibrate, linkTasks = s.linkTasks,
            todaySessions = today.first, todayMinutes = today.second,
        ),
        onFocusMinutes = { v -> set { it.copy(focusMinutes = v) } },
        onShortBreakMinutes = { v -> set { it.copy(shortBreakMinutes = v) } },
        onLongBreakMinutes = { v -> set { it.copy(longBreakMinutes = v) } },
        onLongBreakEvery = { v -> set { it.copy(longBreakEvery = v) } },
        onAutoStartBreaks = { v -> set { it.copy(autoStartBreaks = v) } },
        onAutoStartFocus = { v -> set { it.copy(autoStartFocus = v) } },
        onKeepScreenOnFocus = { v -> set { it.copy(keepScreenOn = v) } },
        onAlertSound = { v -> set { it.copy(alertSound = v) } },
        onAlertVibrate = { v -> set { it.copy(alertVibrate = v) } },
        onLinkTasks = { v -> set { it.copy(linkTasks = v) } },
    )
    // Without "Alarms & reminders" the end alarm may come late while Openink is closed.
    val context = LocalContext.current
    var exact by remember { mutableStateOf(exactAlarmsAllowed(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        exact = exactAlarmsAllowed(context)
        if (exact) app.focus.repost()
        onPauseOrDispose { }
    }
    if (!exact) {
        AiCard {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    androidx.compose.material3.Text("End on time", style = aiText(14.5f, androidx.compose.ui.text.font.FontWeight.Medium), color = Oi.colors.text)
                    androidx.compose.material3.Text(
                        "Allow \"Alarms & reminders\" so a phase ends exactly on time while Openink is closed",
                        style = aiText(12f, lineHeight = 16f), color = Oi.colors.textMuted,
                    )
                }
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 12.dp))
                OiButton("Allow", { openExactAlarmSettings(context) }, kind = OiButtonKind.Secondary)
            }
        }
    }
}

/** Task details' "Focus" section; null while "Link sessions to tasks" is off. */
class TaskFocusHook(private val app: OpeninkApp, private val counts: Map<String, Pair<Int, Int>>, private val ask: () -> Unit) {
    fun sessions(id: String) = counts[id]?.first ?: 0
    fun minutes(id: String) = counts[id]?.second ?: 0
    fun focusOn(id: String) { ask(); app.focus.focusOn(id) }
}

@Composable
fun rememberTaskFocus(): TaskFocusHook? {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.focus.settings.collectAsState()
    val log by app.focus.log.collectAsState()
    val ask = rememberFocusNotificationAsk()
    if (!s.linkTasks) return null
    return remember(log, ask) { TaskFocusHook(app, log.tasks, ask) }
}

/** App-wide: task focus counts for rows, and the screen kept on while a timer runs (if set). */
@Composable
fun focusCounts(): Map<String, Int> {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.focus.settings.collectAsState()
    val log by app.focus.log.collectAsState()
    return remember(s.linkTasks, log) { if (s.linkTasks) log.tasks.mapValues { it.value.first } else emptyMap() }
}

@Composable
fun FocusKeepScreenOn() {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val st by app.focus.state.collectAsState()
    val s by app.focus.settings.collectAsState()
    val on = s.keepScreenOn && st.run == FocusRun.RUNNING
    val view = LocalView.current
    // A view flag, separate from the editor's own "Keep screen on" window flag; only counts while visible.
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
