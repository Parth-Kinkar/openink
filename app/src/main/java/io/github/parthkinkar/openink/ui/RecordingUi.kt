package io.github.parthkinkar.openink.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.audio.Bookmark
import io.github.parthkinkar.openink.audio.InkPlayback
import io.github.parthkinkar.openink.audio.Quiet
import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.audio.RecordingManager
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

// Audio recordings in the notebook: the microphone button of the top-right cluster (a red timer
// while recording), its card (record, stop, the list) and the player bar at the bottom.

/** The microphone button's state. */
class RecordButtonUi(val live: RecordingManager.Live?, val open: Boolean, val onClick: () -> Unit)

private val RecordRed = Color(0xFFE5484D)
private val Tabular = aiText(13f, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum")

/** The time since [live] began, ticking. */
@Composable
private fun elapsedText(live: RecordingManager.Live): String {
    var ms by remember(live) { mutableLongStateOf(live.elapsed()) }
    LaunchedEffect(live) {
        while (true) {
            ms = live.elapsed()
            if (live.paused) break
            delay(1000 - ms % 1000 + 5)
        }
    }
    return InkPlayback.clock(ms)
}

/** The microphone, or while recording a red chip with the time (an outlined one while paused) and a bookmark button. */
@Composable
internal fun RecordTrigger(ui: RecordButtonUi) {
    val live = ui.live
    if (live == null) {
        ClusterButton(Sym.Mic, if (ui.open) "Close audio recording" else "Audio recording", on = ui.open, onClick = ui.onClick)
        return
    }
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.hoverName(if (live.paused) "Recording paused" else "Recording").height(36.dp).clip(shape)
            .then(if (live.paused) Modifier.background(RecordRed.copy(alpha = 0.12f)).border(1.dp, RecordRed, shape) else Modifier.background(RecordRed))
            .clickable(onClick = ui.onClick).semantics { contentDescription = if (live.paused) "Recording paused" else "Recording audio" }
            .padding(start = 11.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (live.paused) SymIcon(Sym.Pause, size = 14.dp, tint = RecordRed, filled = true)
        else Box(Modifier.size(8.dp).background(Color.White, CircleShape))
        Text(elapsedText(live), style = Tabular, color = if (live.paused) Oi.colors.text else Color.White, maxLines = 1)
    }
    val audio = (LocalContext.current.applicationContext as OpeninkApp).recordings
    val marked = justMarked(live)
    ClusterButton(if (marked) Sym.Check else Sym.BookmarkAdd, if (marked) "Bookmarked" else "Bookmark this moment", on = marked) { audio.bookmarkLive() }
}

/** True for a moment after a bookmark was added to the recording being made: the button's answer to the tap. */
@Composable
private fun justMarked(live: RecordingManager.Live): Boolean {
    var seen by remember(live.id) { mutableStateOf(live.bookmarks.size) }
    val n = live.bookmarks.size
    LaunchedEffect(live.id, n) { if (n > seen) { delay(1200); seen = n } }
    return n > seen
}

/** A recording about to get a name. [fresh]: it was just made. [fromCard]: the card comes back after. */
internal class Naming(val notebookId: String, val recording: Recording, val fresh: Boolean = false, val fromCard: Boolean = false)

/** What the recordings card asks the user (its dialogs outlive the card). */
@Stable
internal class RecordingsState {
    var open by mutableStateOf(false)
    var renaming by mutableStateOf<Naming?>(null)
    /** Waits for the tap that says where it goes on the page. */
    var placing by mutableStateOf<Recording?>(null)
    var deleting by mutableStateOf<Recording?>(null)
    var problem by mutableStateOf<String?>(null)
    var micRefused by mutableStateOf(false)
}

/** The card under the microphone button. Put it in the box of the top-right cluster. */
@Composable
internal fun RecordingsCard(state: RecordingsState, notebookId: String, viewOnly: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val audio = app.recordings
    val live by audio.live.collectAsState()
    val saving by audio.saving.collectAsState()
    val lists by audio.lists.collectAsState()
    val player by audio.player.collectAsState()
    val scope = rememberCoroutineScope()

    fun begin() {
        state.micRefused = false
        state.problem = audio.start(notebookId)
        if (state.problem == null) state.open = false
    }
    // The microphone, and on Android 13+ notifications (for the one with the Stop button).
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got[Manifest.permission.RECORD_AUDIO] == true) begin() else state.micRefused = true
    }
    fun record() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
        else ask.launch(listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 }).toTypedArray())
    }

    if (state.open) ClusterPanel(alignEnd = true, width = 348.dp, onDismiss = { state.open = false }) {
        val c = Oi.colors
        Text("Audio recording", style = OiType.DialogTitle.copy(fontSize = aiText(17f).fontSize), color = c.text, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
        val now = live
        if (now != null) {
            val elsewhere = if (now.notebookId == notebookId) null else app.library.state.value.notebook(now.notebookId)?.title ?: "another notebook"
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(RecordRed.copy(alpha = 0.12f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (now.paused) SymIcon(Sym.Pause, size = 16.dp, tint = RecordRed, filled = true) else Box(Modifier.size(10.dp).background(RecordRed, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(elapsedText(now) + if (now.paused) " · Paused" else "", style = Tabular.copy(fontSize = aiText(16f).fontSize), color = c.text)
                    val about = if (elsewhere != null) "In \"$elsewhere\"" else "Writing is linked"
                    Text(about + bookmarkCount(now.bookmarks.size), style = aiText(12f), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DlgButton("Stop", { audio.stop { state.open = false; state.renaming = Naming(now.notebookId, it, fresh = true) } }, DlgKind.Danger, sym = Sym.Stop, height = 40.dp)
              }
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (now.paused) DlgButton("Resume", { audio.resumeRecording() }, DlgKind.Secondary, Modifier.weight(1f), sym = Sym.Mic, height = 40.dp)
                else DlgButton("Pause", { audio.pauseRecording() }, DlgKind.Secondary, Modifier.weight(1f), sym = Sym.Pause, height = 40.dp)
                val marked = justMarked(now)
                DlgButton(if (marked) "Added" else "Bookmark", { audio.bookmarkLive() }, DlgKind.Secondary, Modifier.weight(1f), sym = if (marked) Sym.Check else Sym.BookmarkAdd, height = 40.dp)
              }
            }
        } else {
            DlgButton("Record", ::record, DlgKind.Danger, Modifier.fillMaxWidth(), sym = Sym.Mic, enabled = !viewOnly, height = 46.dp)
            if (viewOnly) Text("Turn off View only to record.", style = aiText(12.5f), color = c.textMuted, modifier = Modifier.padding(horizontal = 4.dp))
        }
        if (state.micRefused) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Openink may not use the microphone.", style = aiText(13f, FontWeight.Medium), color = c.danger)
                DlgButton("Open Android's settings", {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, DlgKind.Secondary, height = 38.dp, fontSize = 13f)
            }
        }
        state.problem?.let { Text(it, style = aiText(13f, FontWeight.Medium, 18f), color = c.danger, modifier = Modifier.padding(horizontal = 4.dp)) }

        val items = lists[notebookId].orEmpty()
        if (items.isEmpty() && notebookId !in saving) {
            if (now == null) Text(
                "What you write while recording is linked to the sound. Play it back later and tap a word to hear what was said.",
                style = aiText(12.5f, lineHeight = 18f), color = c.textMuted, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        } else Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (notebookId in saving) Text("Saving the recording…", style = aiText(13f), color = c.textMuted, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
            for (item in items.asReversed()) key2(item.recording.id) {
                RecordingRow(
                    item, playing = player?.recording?.id == item.recording.id, canPlay = now == null,
                    onPlay = {
                        if (audio.open(notebookId, item.recording)) state.open = false
                        else state.problem = "This recording can't be played."
                    },
                    onPlace = if (viewOnly) null else ({ state.open = false; state.placing = item.recording }),
                    onShare = { scope.launch { shareRecording(context, app, notebookId, item.recording) } },
                    onRename = { state.open = false; state.renaming = Naming(notebookId, item.recording, fromCard = true) },
                    onDelete = { state.open = false; state.deleting = item.recording },
                )
            }
        }
    }

    state.deleting?.let { rec ->
        DeleteDialog2(
            "Delete \"${rec.name}\"?", "${InkPlayback.clock(rec.durationMs)} of sound will be gone for good. Your writing stays.",
            onDelete = { audio.delete(notebookId, rec); state.deleting = null }, onDismiss = { state.deleting = null },
        )
    }
}

/** Asks for a recording's name: after Stop, or to change it. */
@Composable
internal fun RecordingNameDialog(state: RecordingsState) {
    val audio = (LocalContext.current.applicationContext as OpeninkApp).recordings
    val asked = state.renaming ?: return
    val rec = asked.recording
    RenameDialog2(
        if (asked.fresh) "Name this recording" else "Rename recording", rec.name,
        { name -> if (name != rec.name) audio.rename(asked.notebookId, rec.id, name); state.renaming = null; if (asked.fromCard) state.open = true },
        { state.renaming = null },
        confirmLabel = if (asked.fresh) "Save" else "Rename", cancelLabel = if (asked.fresh) "Keep \"${rec.name}\"" else "Cancel",
    )
}

/** The menu of a recording that's held on the page. [gone]: it was deleted, so all that's left is to remove it. */
@Composable
internal fun RecordingMarkMenu(name: String, gone: Boolean, onPlay: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    FloatingSurface(18.dp, Modifier.width(240.dp)) {
        Column(Modifier.padding(6.dp)) {
            Text(name, style = aiText(13f, FontWeight.SemiBold), color = Oi.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            if (!gone) {
                OiMenuItem("Play", Sym.PlayArrow, onPlay)
                OiMenuItem("Rename", Sym.Edit, onRename)
            }
            OiMenuItem("Remove from page", Sym.Close, onRemove)
        }
    }
}

private fun bookmarkCount(n: Int) = when (n) { 0 -> ""; 1 -> " · 1 bookmark"; else -> " · $n bookmarks" }

@Composable
private fun key2(id: String, content: @Composable () -> Unit) = androidx.compose.runtime.key(id) { content() }

@Composable
private fun RecordingRow(
    item: RecordingManager.Item, playing: Boolean, canPlay: Boolean,
    onPlay: () -> Unit, onPlace: (() -> Unit)?, onShare: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
) {
    val c = Oi.colors
    val rec = item.recording
    val shape = RoundedCornerShape(14.dp)
    val enabled = item.here && canPlay
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (playing) c.primarySoft else c.field)
            .clickable(enabled = enabled, onClick = onPlay).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(if (playing) Sym.GraphicEq else Sym.PlayArrow, size = 22.dp, tint = if (enabled) c.primary else c.textFaint, filled = true, contentDescription = "Play ${rec.name}")
        Column(Modifier.weight(1f)) {
            Text(rec.name, style = aiText(14f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val date = remember(rec.createdAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(rec.createdAt)) }
            Text(if (item.here) "${InkPlayback.clock(rec.durationMs)} · $date" else "The sound isn't on this tablet", style = aiText(12f), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ContextMenuButton("More for ${rec.name}", null, width = 200.dp, icon = { SymIcon(Sym.MoreVert, size = 20.dp, tint = it) }) { close ->
            if (onPlace != null) OiMenuItem("Place on page", Sym.TouchApp, { close(); onPlace() })
            if (item.here) OiMenuItem("Share", Sym.Share, { close(); onShare() })
            OiMenuItem("Rename", Sym.Edit, { close(); onRename() })
            OiMenuItem("Delete", Sym.Delete, { close(); onDelete() }, danger = true)
        }
    }
}

/**
 * The player: play, 10 seconds back and forward, the slider (quiet parts thinner, bookmarks red), add a
 * bookmark, their list, skip silence, the speed, share and close. While it's open, [surface] shows
 * writing of later moments pale and follows along. In a narrow place the slider has its own row.
 */
@Composable
internal fun RecordingPlayerBar(surface: InkSurfaceView, notebookId: String, onRename: (Recording) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val audio = app.recordings
    val player by audio.player.collectAsState()
    val p = player?.takeIf { it.notebookId == notebookId } ?: return
    val scope = rememberCoroutineScope()
    val rec = p.recording
    var at by remember(rec.id) { mutableLongStateOf(audio.position()) }
    var drag by remember(rec.id) { mutableFloatStateOf(-1f) }

    LaunchedEffect(rec.id) {
        while (true) {
            if (drag < 0) at = audio.position()
            surface.setPlayback(rec.id, InkPlayback.shown(at, rec.durationMs))
            delay(40)
        }
    }
    DisposableEffect(rec.id) { onDispose { surface.setPlayback(null, 0) } }

    val c = Oi.colors
    val skipping = app.settings.state.collectAsState().value.skipSilence
    var renaming by remember { mutableStateOf<Bookmark?>(null) }
    // Tapped before the quiet parts were known: says so once they are, if there are none.
    var asked by remember(rec.id) { mutableStateOf(false) }
    LaunchedEffect(asked, p.quiet) {
        if (asked && p.quiet?.isEmpty() == true) Toast.makeText(context, "This recording has no quiet parts to skip", Toast.LENGTH_SHORT).show()
        if (p.quiet != null) asked = false
    }
    fun jump(ms: Long) { surface.followPlayback(); audio.seek(InkPlayback.startFor(ms)); audio.play() }

    val playButton: @Composable () -> Unit = {
        Box(
            Modifier.hoverName(if (p.playing) "Pause" else "Play").size(42.dp).clip(CircleShape).background(c.primary)
                .clickable { if (p.playing) audio.pause() else audio.play() }
                .semantics { contentDescription = if (p.playing) "Pause" else "Play" },
            contentAlignment = Alignment.Center,
        ) { SymIcon(if (p.playing) Sym.Pause else Sym.PlayArrow, size = 24.dp, tint = c.onPrimary, filled = true) }
        Spacer(Modifier.width(4.dp))
        ContextSymButton(Sym.Replay10, "10 seconds back") { surface.followPlayback(); audio.skip(-InkPlayback.SKIP_MS) }
        ContextSymButton(Sym.Forward10, "10 seconds forward") { surface.followPlayback(); audio.skip(InkPlayback.SKIP_MS) }
    }
    // Its name, above the slider: a tap renames it.
    val title: @Composable () -> Unit = {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { onRename(rec) }.semantics { contentDescription = "Rename ${rec.name}" }.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(rec.name, style = aiText(13f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            SymIcon(Sym.Edit, size = 14.dp, tint = c.textMuted)
        }
    }
    val track: @Composable RowScope.() -> Unit = {
        Text(InkPlayback.clock(at), style = Tabular, color = c.text, maxLines = 1, modifier = Modifier.padding(start = 6.dp, end = 10.dp))
        val total = rec.durationMs.coerceAtLeast(1)
        OiSlider(
            if (drag >= 0) drag else (at.toFloat() / total).coerceIn(0f, 1f),
            { drag = it; at = (it * total).toLong(); surface.followPlayback() },
            Modifier.weight(1f),
            onDone = { if (drag >= 0) { audio.seek((drag * total).toLong()); drag = -1f } },
            marks = { left, width, y -> drawMoments(p.quiet.orEmpty(), rec.bookmarks, total, left, width, y, c.card, c.textFaint.copy(alpha = 0.55f)) },
        )
        Text(InkPlayback.clock(rec.durationMs), style = Tabular, color = c.textMuted, maxLines = 1, modifier = Modifier.padding(start = 10.dp, end = 6.dp))
    }
    val more: @Composable () -> Unit = {
        var marked by remember { mutableStateOf(false) }
        LaunchedEffect(marked) { if (marked) { delay(1200); marked = false } }
        ContextSymButton(if (marked) Sym.Check else Sym.BookmarkAdd, "Bookmark this moment") { audio.bookmarkPlayed(); marked = true }
        BookmarksButton(rec.bookmarks, ::jump, { renaming = it }, { audio.deleteBookmark(it.ms) })
        ContextSymButton(Sym.FastForward, if (skipping) "Skip silence is on" else "Skip silence", selected = skipping) {
            app.settings.setSkipSilence(!skipping)
            asked = !skipping
            if (asked && p.quiet == null) Toast.makeText(context, "Looking for quiet parts. They're skipped once they're found.", Toast.LENGTH_SHORT).show()
        }
        SpeedButton(p.speed, audio::setSpeed)
        ContextSymButton(Sym.Share, "Share recording") { scope.launch { shareRecording(context, app, notebookId, rec) } }
        ContextSymButton(Sym.Close, "Close player") { audio.closePlayer() }
    }

    BoxWithConstraints(modifier.widthIn(max = 860.dp)) {
        val narrow = maxWidth < 660.dp
        FloatingSurface(28.dp) {
            if (narrow) Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                title()
                Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) { track() }
                Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    playButton()
                    Spacer(Modifier.weight(1f))
                    more()
                }
            } else Row(
                Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                playButton()
                Column(Modifier.weight(1f)) {
                    title()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { track() }
                }
                ContextDivider()
                more()
            }
        }
    }

    renaming?.let { b ->
        RenameDialog2("Rename bookmark", b.name, { audio.renameBookmark(b.ms, it); renaming = null }, { renaming = null })
    }
}

/** On the player's track: quiet parts thinner, a red mark at every bookmark. */
private fun DrawScope.drawMoments(quiet: List<Quiet>, bookmarks: List<Bookmark>, total: Long, left: Float, width: Float, y: Float, back: Color, line: Color) {
    fun x(ms: Long) = left + width * (ms.toFloat() / total).coerceIn(0f, 1f)
    val h = 4.dp.toPx()
    val thin = 1.5.dp.toPx()
    for (q in quiet) {
        val size = (x(q.end) - x(q.start)).coerceAtLeast(1f)
        drawRect(back, Offset(x(q.start), y - h / 2), Size(size, h))
        drawRect(line, Offset(x(q.start), y - thin / 2), Size(size, thin))
    }
    val w = 3.dp.toPx()
    val tall = 14.dp.toPx()
    for (b in bookmarks) drawRoundRect(RecordRed, Offset(x(b.ms) - w / 2, y - tall / 2), Size(w, tall), CornerRadius(w / 2))
}

/** The list of a recording's bookmarks: tap to go there, rename, delete. */
@Composable
private fun BookmarksButton(bookmarks: List<Bookmark>, onJump: (Long) -> Unit, onRename: (Bookmark) -> Unit, onDelete: (Bookmark) -> Unit) {
    val c = Oi.colors
    ContextMenuButton("Bookmarks", "Bookmarks", width = 320.dp, icon = { SymIcon(Sym.Bookmarks, size = 20.dp, tint = it) }) { close ->
        if (bookmarks.isEmpty()) Text(
            "None yet. Add one while recording or playing, and find that moment again here.",
            style = aiText(13f, lineHeight = 18f), color = c.textMuted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        for (b in bookmarks) key2("${b.ms}") {
            Row(
                Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).clickable { close(); onJump(b.ms) }.padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(InkPlayback.clock(b.ms), style = Tabular, color = c.primary, maxLines = 1, modifier = Modifier.widthIn(min = 46.dp))
                Text(b.name, style = aiText(14f, FontWeight.Medium), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                ContextSymButton(Sym.Edit, "Rename ${b.name}") { close(); onRename(b) }
                ContextSymButton(Sym.Delete, "Delete ${b.name}", danger = true) { onDelete(b) }
            }
        }
    }
}

@Composable
private fun SpeedButton(speed: Float, onPick: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val c = Oi.colors
    Box {
        Box(
            Modifier.hoverName("Speed").height(34.dp).clip(RoundedCornerShape(17.dp)).background(c.field)
                .then(if (open) Modifier.border(1.dp, c.primary, RoundedCornerShape(17.dp)) else Modifier)
                .clickable { open = true }.semantics { contentDescription = "Playback speed" }.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(speedLabel(speed), style = Tabular, color = c.text, maxLines = 1) }
        OiMenu(expanded = open, onDismiss = { open = false }, width = 160.dp) {
            for (s in InkPlayback.SPEEDS) OiMenuItem(speedLabel(s), null, { open = false; onPick(s) }, selected = s == speed)
        }
    }
}

private fun speedLabel(s: Float) = (if (s % 1f == 0f) s.toInt().toString() else s.toString()) + "×"

/** Shares the sound as "Notebook - Recording 1.m4a". */
private suspend fun shareRecording(context: Context, app: OpeninkApp, notebookId: String, rec: Recording) {
    val title = app.library.state.value.notebook(notebookId)?.title.orEmpty()
    val name = listOf(title, rec.name).filter { it.isNotBlank() }.joinToString(" - ").replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").take(100)
    val file = File(File(context.cacheDir, "shared").apply { mkdirs() }, "$name.m4a")
    val copied = withContext(Dispatchers.IO) { runCatching { app.recordings.file(notebookId, rec).copyTo(file, overwrite = true) }.isSuccess }
    if (!copied) { Toast.makeText(context, "Couldn't prepare the recording", Toast.LENGTH_SHORT).show(); return }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share recording"))
}
