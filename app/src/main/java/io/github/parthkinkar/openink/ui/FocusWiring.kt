package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.focus.FocusManager
import io.github.parthkinkar.openink.focus.FocusPhaseKind
import io.github.parthkinkar.openink.focus.FocusRun
import io.github.parthkinkar.openink.focus.FocusSettings
import io.github.parthkinkar.openink.focus.FocusMix
import io.github.parthkinkar.openink.focus.FocusSoundLibrary
import io.github.parthkinkar.openink.focus.GeneratedSound
import io.github.parthkinkar.openink.focus.NatureSound
import io.github.parthkinkar.openink.focus.OwnSound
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

/** What the sound library looks like right now (downloads, own files, the "Adding…" tile, errors). */
internal data class FocusLibraryUiState(
    val downloads: Map<String, FocusSoundLibrary.Download> = emptyMap(),
    val downloadingAll: Boolean = false,
    val own: List<OwnSound> = emptyList(),
    val importing: String? = null,
    val importError: String? = null,
    val mixFull: Boolean = false,
)

private fun generatedSym(g: GeneratedSound) = when (g) {
    GeneratedSound.BINAURAL -> Sym.Headphones
    GeneratedSound.WHITE, GeneratedSound.PINK, GeneratedSound.BROWN -> Sym.GraphicEq
    GeneratedSound.WIND -> Sym.Air
    GeneratedSound.OCEAN -> Sym.Waves
}

private fun natureSym(id: String) = when (id) {
    "rain" -> Sym.Rainy
    "thunder" -> Sym.Thunderstorm
    "birds" -> Sym.Forest
    "stream" -> Sym.Water
    "fire" -> Sym.Fireplace
    "cafe" -> Sym.LocalCafe
    "crickets" -> Sym.NightsStay
    "train" -> Sym.Train
    else -> Sym.MusicNote
}

private fun generatedName(g: GeneratedSound) = when (g) {
    GeneratedSound.BINAURAL -> "Binaural"
    GeneratedSound.WHITE -> "White"
    GeneratedSound.PINK -> "Pink"
    GeneratedSound.BROWN -> "Brown"
    GeneratedSound.WIND -> "Wind"
    GeneratedSound.OCEAN -> "Ocean"
}

private fun mb(bytes: Long) = if (bytes < 1_000_000) "${(bytes / 1000).coerceAtLeast(1)} KB" else "%.1f MB".format(bytes / 1_000_000.0)

/** The ⓘ sheet for generated sounds without a sheet of their own (wind, ocean) and for nature sounds, with credits. */
private fun soundInfo(id: String): FocusSoundInfo? {
    val n = NatureSound.of(id)
    val credit = n?.let { "Recording: ${it.author} · freesound.org #${it.freesoundId} · CC0 (public domain). Cut into a seamless loop for Openink." }
    return when (id) {
        "wind" -> FocusSoundInfo(
            title = "About Wind",
            whatItIs = "Gusts through trees, made on this tablet: it rises and falls and never repeats.",
            whenToUseIt = "You want something natural that moves a little, but without any sudden sounds.",
            tryAnother = "The gusts pull your attention: Pink noise is just as soft and stays still.",
            how = "Low volume; works on speakers and headphones, and needs no download.",
            didYouKnow = "Each gust reaches one ear a moment before the other, like real wind passing you.",
        )
        "ocean" -> FocusSoundInfo(
            title = "About Ocean waves",
            whatItIs = "Slow waves rolling in and washing out every 7 to 12 seconds, made on this tablet.",
            whenToUseIt = "Calm reading or winding down: the slow rhythm is easy to breathe with.",
            tryAnother = "You need to cover voices: waves leave quiet gaps between them, so add White noise or use it instead.",
            how = "Low volume; headphones bring out the deep rumble. No download needed.",
            didYouKnow = "Every wave is different: its height, length and timing are picked at random.",
        )
        "rain" -> FocusSoundInfo("About Rain", whatItIs = "Steady, heavy rain from a porch roof, with no thunder or traffic.",
            whenToUseIt = "Any long session: it covers small noises around you and soon fades into the background.",
            tryAnother = "Voices still get through: add White noise, or mix in Thunder for a storm.",
            how = "Mix it with Thunder (a storm) or Fireplace (a rainy evening indoors).", credit = credit)
        "thunder" -> FocusSoundInfo("About Thunder", whatItIs = "Distant rolls of thunder, mostly without rain, so you choose how much rain goes with it.",
            whenToUseIt = "Under Rain, for a storm. On its own it's sparse: long quiet spells between the rolls.",
            tryAnother = "Sudden rumbles startle you: leave it out and keep Rain on its own.",
            how = "Keep its slider lower than Rain's for a far-off storm.", credit = credit)
        "birds" -> FocusSoundInfo("About Forest birds", whatItIs = "Blackbirds, tits and other birds on a forest trail on a calm spring day.",
            whenToUseIt = "Light work and mornings: a bright, lively background.",
            tryAnother = "Birdsong is too lively for hard reading: try Stream or Rain, which stay even.",
            how = "Low volume; pairs well with Stream or Wind.", credit = credit)
        "stream" -> FocusSoundInfo("About Stream", whatItIs = "Water splashing and burbling down a small stream.",
            whenToUseIt = "Long sessions where you want something natural that stays even.",
            tryAnother = "You want something deeper: Brown noise or Ocean waves.",
            how = "Works on speakers and headphones; mixes well with Forest birds.", credit = credit)
        "fire" -> FocusSoundInfo("About Fireplace", whatItIs = "A wood fire crackling softly, recorded for headphones.",
            whenToUseIt = "Evenings and cosy reading; on its own or under Rain.",
            tryAnother = "The crackles distract you: Brown noise gives the same warmth without them.",
            how = "Headphones bring out where each crackle is.", credit = credit)
        "cafe" -> FocusSoundInfo("About Café", whatItIs = "A busy café: many voices you can't make out, cups and plates.",
            whenToUseIt = "If you work best with people around you, or to cover one voice you can hear clearly.",
            tryAnother = "Chatter pulls you in: White or Pink noise cover voices without any words.",
            how = "Low volume; Rain on top makes a rainy café.", credit = credit)
        "crickets" -> FocusSoundInfo("About Night crickets", whatItIs = "Crickets chirping on a quiet summer night.",
            whenToUseIt = "Late sessions and winding down: a soft, steady texture.",
            tryAnother = "The high chirping tires you: Pink noise or Stream are softer.",
            how = "Low volume; pairs well with Wind or Stream.", credit = credit)
        "train" -> FocusSoundInfo("About Train", whatItIs = "Inside a moving train: a steady rumble and the rhythm of the rails.",
            whenToUseIt = "Steady work: the low rumble covers traffic and hums like Brown noise, with a gentle rhythm.",
            tryAnother = "The rhythm distracts you: Brown noise is the same rumble without it.",
            how = "Headphones bring out the low rumble.", credit = credit)
        else -> null
    }
}

internal fun soundUi(s: FocusSettings, lib: FocusLibraryUiState, playing: Boolean, paused: Boolean): FocusSoundUi {
    val mix = s.mix.associateBy { it.id }
    val gen = GeneratedSound.entries.map { g ->
        FocusSoundLibraryItem(
            id = g.id, name = generatedName(g), sym = generatedSym(g), category = FocusLibraryCategory.GENERATED,
            inMix = g.id in mix, volume = mix[g.id]?.volume ?: 0.7f, isBinaural = g == GeneratedSound.BINAURAL, info = soundInfo(g.id),
        )
    }
    val nature = NatureSound.ALL.map { n ->
        val d = lib.downloads[n.id]
        FocusSoundLibraryItem(
            id = n.id, name = n.label, sym = natureSym(n.id), category = FocusLibraryCategory.NATURE, sizeLabel = mb(n.bytes),
            downloadState = when (d?.state) {
                FocusSoundLibrary.Dl.DONE -> FocusDownloadState.DOWNLOADED
                FocusSoundLibrary.Dl.DOWNLOADING -> FocusDownloadState.DOWNLOADING
                FocusSoundLibrary.Dl.FAILED -> FocusDownloadState.FAILED
                else -> FocusDownloadState.NOT_DOWNLOADED
            },
            downloadProgress = d?.progress ?: 0f,
            inMix = n.id in mix && d?.state == FocusSoundLibrary.Dl.DONE, volume = mix[n.id]?.volume ?: 0.7f, info = soundInfo(n.id),
        )
    }
    val own = lib.own.map { o ->
        FocusSoundLibraryItem(
            id = o.id, name = o.name, sym = Sym.MusicNote, category = FocusLibraryCategory.OWN,
            sizeLabel = if (o.seconds >= 60) "${o.seconds / 60} min" else "${o.seconds} s",
            inMix = o.id in mix, volume = mix[o.id]?.volume ?: 0.7f,
            info = FocusSoundInfo(
                title = o.name,
                whatItIs = "A sound you added from this tablet.",
                how = if (o.seconds > 300) "It's ${o.seconds / 60} minutes long: the first 5 minutes play as a loop, the end blended into the start." else "It plays as a loop, the end blended into the start.",
            ),
        )
    }
    val items = gen + nature + own
    val missing = NatureSound.ALL.filter { lib.downloads[it.id]?.state != FocusSoundLibrary.Dl.DONE }
    val done = NatureSound.ALL.size - missing.size
    val active = items.filter { it.inMix }
    return FocusSoundUi(
        // The mix is in libraryItems (inMix); the single-sound field of 2.3.0 stays Off.
        sound = FocusSoundKind.OFF,
        beat = BinauralBeat.entries.firstOrNull { it.hz == s.beatHz } ?: BinauralBeat.CALM_10,
        volume = s.soundVolume,
        expanded = s.soundOpen,
        playing = playing,
        paused = paused && active.isNotEmpty(),
        libraryItems = items,
        maxMixSounds = FocusMix.MAX,
        showMaxMixHint = lib.mixFull,
        downloadAll = FocusDownloadAllUi(
            totalLabel = mb(missing.sumOf { it.bytes }),
            downloading = lib.downloadingAll,
            completedCount = done,
            totalCount = NatureSound.ALL.size,
            progressLabel = if (lib.downloadingAll) "$done of ${NatureSound.ALL.size}" else "",
            allDownloaded = missing.isEmpty(),
        ),
        ownImport = FocusOwnImportUi(addingFileName = lib.importing, errorMessage = lib.importError),
    )
}

internal fun focusUi(
    st: FocusState, s: FocusSettings, now: Long, tasks: TaskStore.State,
    soundPlaying: Boolean = false, soundPaused: Boolean = false, lib: FocusLibraryUiState = FocusLibraryUiState(),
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
        sound = soundUi(s, lib, soundPlaying, soundPaused),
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
    val downloads by app.focus.library.downloads.collectAsState()
    val downloadingAll by app.focus.library.downloadingAll.collectAsState()
    val own by app.focus.library.own.collectAsState()
    val importing by app.focus.library.importing.collectAsState()
    val importError by app.focus.library.importError.collectAsState()
    val mixFull by app.focus.mixFull.collectAsState()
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
    return focusUi(
        st, s, now, tasks, soundPlaying, soundPause != FocusManager.SoundPause.NONE,
        FocusLibraryUiState(downloads, downloadingAll, own, importing, importError, mixFull),
    )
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
private class FocusActions(val app: OpeninkApp, val ask: () -> Unit, val pickFile: () -> Unit) {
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
    // "+ Add" in the sound library: Android's file picker, audio files only (copied into the app).
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { app.focus.addOwnSound(it) } }
    return remember(ask, picker) { FocusActions(app, ask) { runCatching { picker.launch(arrayOf("audio/*")) } } }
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
        onPickBeat = { a.focus.pickBeat(it.hz) },
        onSoundVolume = { a.focus.setSoundVolume(it) },
        onSoundExpandedChange = { a.focus.setSoundOpen(it) },
        onToggleLibrarySound = { a.focus.toggleSound(it) },
        onSoundMixVolume = { id, v -> a.focus.setLayerVolume(id, v) },
        onClearMix = { a.focus.clearMix() },
        onDownloadSound = { a.focus.downloadSound(it) },
        onDownloadAllSounds = { a.focus.downloadAllSounds() },
        onCancelDownload = { a.focus.cancelDownload(it) },
        onDeleteSound = { a.focus.deleteSound(it) },
        onRenameSound = { id, name -> a.focus.renameSound(id, name) },
        onAddOwnSound = { a.pickFile() },
        onDismissImportError = { a.focus.library.dismissImportError() },
        onDismissMaxMixHint = { a.focus.dismissMixFull() },
        onStats = { onClose(); FocusStatsPage.open = true },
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
        onPickBeat = { a.focus.pickBeat(it.hz) },
        onSoundVolume = { a.focus.setSoundVolume(it) },
        onSoundExpandedChange = { a.focus.setSoundOpen(it) },
        onToggleLibrarySound = { a.focus.toggleSound(it) },
        onSoundMixVolume = { id, v -> a.focus.setLayerVolume(id, v) },
        onClearMix = { a.focus.clearMix() },
        onDownloadSound = { a.focus.downloadSound(it) },
        onDownloadAllSounds = { a.focus.downloadAllSounds() },
        onCancelDownload = { a.focus.cancelDownload(it) },
        onDeleteSound = { a.focus.deleteSound(it) },
        onRenameSound = { id, name -> a.focus.renameSound(id, name) },
        onAddOwnSound = { a.pickFile() },
        onDismissImportError = { a.focus.library.dismissImportError() },
        onDismissMaxMixHint = { a.focus.dismissMixFull() },
        onStats = { onDismiss(); FocusStatsPage.open = true },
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

/** Home top bar, beside "Focus": the focus stats. */
@Composable
fun StatsTopButton(compact: Boolean) {
    val c = Oi.colors
    OiPill({ FocusStatsPage.open = true }, height = if (compact) 44.dp else 46.dp, padding = PaddingValues(start = if (compact) 10.dp else 12.dp, end = if (compact) 12.dp else 14.dp)) {
        SymIcon(Sym.BarChart, size = 18.dp, tint = c.textMuted)
        Text("Stats", style = OiType.Button.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1)
    }
}

/** Settings → Focus. */
@Composable
fun FocusSettingsWired(highlightStats: Boolean = false) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.focus.settings.collectAsState()
    val log by app.focus.history.collectAsState()
    val today = log.days[FocusManager.dayOf(FocusManager.now())] ?: (0 to 0)
    fun set(f: (FocusSettings) -> FocusSettings) = app.focus.updateSettings(f)
    // Without "Alarms & reminders" the end alarm may come late while Openink is closed.
    val context = LocalContext.current
    var exact by remember { mutableStateOf(exactAlarmsAllowed(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        exact = exactAlarmsAllowed(context)
        if (exact) app.focus.repost()
        onPauseOrDispose { }
    }
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp)) {
    SettingsGroup {
        SettingsValueChevronRow(
            "Focus stats", "Time per day, notebook and task, a daily goal and your streak",
            highlighted = highlightStats, onClick = { FocusStatsPage.open = true },
        )
    }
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
        showHeaderTotal = false,
    )
    if (!exact) {
        SettingsGroup {
            SettingsActionPillRow(
                title = "End on time",
                hint = "Allow \"Alarms & reminders\" so a phase ends exactly on time while Openink is closed",
                actionLabel = "Allow",
                onClick = { openExactAlarmSettings(context) },
            )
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
    val log by app.focus.history.collectAsState()
    val ask = rememberFocusNotificationAsk()
    if (!s.linkTasks) return null
    return remember(log, ask) { TaskFocusHook(app, log.tasks, ask) }
}

/** App-wide: task focus counts for rows, and the screen kept on while a timer runs (if set). */
@Composable
fun focusCounts(): Map<String, Int> {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.focus.settings.collectAsState()
    val log by app.focus.history.collectAsState()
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
