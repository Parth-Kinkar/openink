package io.github.parthkinkar.openink.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.writeAtomically
import io.github.parthkinkar.openink.sync.OpenNotebooks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Audio recordings of notebooks: one is made or played at a time in the whole app. All functions are
 * for the main thread unless noted.
 *
 * While recording, the sound goes to `files/recording/<id>.aac`, a format that is complete at every
 * moment, so a crash or an empty battery costs nothing. Afterwards it's repacked (not re-encoded) as
 * the notebook's `recordings/<id>.m4a`, which can be searched exactly and opens everywhere.
 */
class RecordingManager(private val app: OpeninkApp, private val scope: CoroutineScope) {

    // ---- Recording -------------------------------------------------------------------------------

    /**
     * The recording being made. [startedAt]: `SystemClock.elapsedRealtime()`, moved on by every pause.
     * [pausedAt]: how long the recording is, while paused; writing done meanwhile belongs to that moment.
     */
    data class Live(
        val notebookId: String, val id: String, val startedAt: Long, val createdAt: Long,
        val pausedAt: Long? = null, val bookmarks: List<Bookmark> = emptyList(),
    ) {
        val paused get() = pausedAt != null
        fun elapsed() = pausedAt ?: (SystemClock.elapsedRealtime() - startedAt)
        fun mark() = InkMark(id, elapsed())
    }

    private val _live = MutableStateFlow<Live?>(null)
    val live: StateFlow<Live?> = _live.asStateFlow()
    /** Notebooks whose last recording is being put away right now. */
    private val _saving = MutableStateFlow<Set<String>>(emptySet())
    val saving: StateFlow<Set<String>> = _saving.asStateFlow()

    private var recorder: MediaRecorder? = null
    private val workDir = File(app.filesDir, "recording")
    private fun soundFile(id: String) = File(workDir, "$id.aac")
    private fun noteFile(id: String) = File(workDir, "$id.json")

    /** Starts recording for a notebook (microphone permission given). Returns what went wrong, or null. */
    fun start(notebookId: String): String? {
        if (_live.value != null) return null
        closePlayer()
        workDir.mkdirs()
        if (workDir.usableSpace < MIN_SPACE) return "There isn't enough free space on this tablet to record."
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            // Written first, so a recording cut short is found again and put in its notebook.
            noteFile(id).writeText(note(notebookId, now, emptyList()))
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(BIT_RATE)
            r.setOutputFile(soundFile(id).path)
            r.setOnErrorListener { _, what, extra -> Log.w(TAG, "Recorder error $what/$extra"); stop() }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start recording", e)
            r.release()
            soundFile(id).delete(); noteFile(id).delete()
            return "The microphone can't be used right now. Another app may be using it."
        }
        recorder = r
        OpenNotebooks.recording += notebookId
        _live.value = Live(notebookId, id, SystemClock.elapsedRealtime(), now)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, RecordingService::class.java)) }
            .onFailure { Log.w(TAG, "No recording service", it) }
        return null
    }

    private fun note(notebookId: String, createdAt: Long, bookmarks: List<Bookmark>) =
        JSONObject().put("notebookId", notebookId).put("createdAt", createdAt).put("bookmarks", Bookmarks.write(bookmarks)).toString()

    /** Stops listening until [resume]; the recording stays one file, without the pause. */
    fun pauseRecording() {
        val l = _live.value?.takeIf { !it.paused } ?: return
        runCatching { recorder?.pause() }.onFailure { Log.w(TAG, "Couldn't pause", it); return }
        _live.value = l.copy(pausedAt = l.elapsed())
        RecordingService.instance?.refresh()
    }

    fun resumeRecording() {
        val l = _live.value ?: return
        val at = l.pausedAt ?: return
        runCatching { recorder?.resume() }.onFailure { Log.w(TAG, "Couldn't resume", it); return }
        _live.value = l.copy(startedAt = SystemClock.elapsedRealtime() - at, pausedAt = null)
        RecordingService.instance?.refresh()
    }

    /** Bookmarks the moment being recorded. */
    fun bookmarkLive() {
        val l = _live.value ?: return
        val marked = Bookmarks.add(l.bookmarks, l.elapsed())
        if (marked === l.bookmarks) return
        _live.value = l.copy(bookmarks = marked)
        RecordingService.instance?.refresh()
        // Kept on disk at once, for a recording that is cut short.
        scope.launch(DiskDispatcher) {
            runCatching { writeAtomically(noteFile(l.id)) { it.write(note(l.notebookId, l.createdAt, marked).toByteArray()) } }
                .onFailure { Log.w(TAG, "Couldn't keep a bookmark", it) }
        }
    }

    /** Ends the recording and puts it in its notebook; [onSaved] gets it then, unless nothing was recorded. */
    fun stop(onSaved: ((Recording) -> Unit)? = null) {
        val l = _live.value ?: return
        endRecorder()
        _saving.update { it + l.notebookId }
        scope.launch {
            putAway(l.id, l.bookmarks)
            _saving.update { it - l.notebookId }
            if (_live.value?.notebookId != l.notebookId) OpenNotebooks.recording -= l.notebookId
            if (onSaved != null) _lists.value[l.notebookId]?.firstOrNull { it.recording.id == l.id }?.let { onSaved(it.recording) }
        }
    }

    private fun endRecorder() {
        val r = recorder ?: return
        recorder = null
        _live.value = null
        // Fails when nothing was recorded yet; the file is then empty and dropped.
        runCatching { r.stop() }.onFailure { Log.w(TAG, "Recorder didn't stop cleanly", it) }
        r.release()
        RecordingService.instance?.halt()
    }

    /** Notebooks were deleted: a recording being made or played for one of them ends, unsaved. */
    fun notebooksDeleted(ids: List<String>) {
        if (_player.value?.notebookId in ids) closePlayer()
        _live.value?.takeIf { it.notebookId in ids }?.let { l ->
            endRecorder()
            OpenNotebooks.recording -= l.notebookId
            scope.launch(DiskDispatcher) { soundFile(l.id).delete(); noteFile(l.id).delete() }
        }
        _lists.update { it - ids.toSet() }
    }

    /** At app start: recordings that were cut short (crash, empty battery) go to their notebooks. */
    fun recover() {
        scope.launch {
            val ids = withContext(Dispatchers.IO) { workDir.listFiles().orEmpty().filter { it.extension == "json" }.map { it.nameWithoutExtension } }
            for (id in ids) if (_live.value?.id != id) putAway(id)
        }
    }

    /** Turns `files/recording/<id>` into a recording of its notebook. */
    private suspend fun putAway(id: String, bookmarks: List<Bookmark>? = null) {
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val note = JSONObject(noteFile(id).readText())
                val notebookId = note.getString("notebookId")
                val packed = File(workDir, "$id.m4a")
                val length = if (soundFile(id).length() > 0) repack(soundFile(id), packed) else 0
                if (length <= 0) {
                    listOf(packed, soundFile(id), noteFile(id)).forEach { it.delete() }
                    return@runCatching null
                }
                withContext(DiskDispatcher) {
                    val store = app.notebookStore
                    if (store.notebookDir(notebookId).exists()) {
                        val list = store.readRecordings(notebookId)
                        val rec = Recording(id, RecordingIndex.nextName(list), note.optLong("createdAt"), length,
                            (bookmarks ?: Bookmarks.parse(note.optJSONArray("bookmarks"))).map { it.copy(ms = it.ms.coerceAtMost(length)) }.distinctBy { it.ms })
                        val to = File(store.recordingsDir(notebookId).apply { mkdirs() }, rec.fileName)
                        check(packed.renameTo(to)) { "Couldn't move the recording" }
                        store.writeRecordings(notebookId, list.filter { it.id != id } + rec)
                    }
                    listOf(packed, soundFile(id), noteFile(id)).forEach { it.delete() }
                }
                notebookId
            }.onFailure { Log.w(TAG, "Couldn't save recording $id; it's kept for the next start", it) }.getOrNull()
        } ?: return
        load(saved)
        if (app.library.state.value.notebook(saved) != null) app.library.markModified(saved)
    }

    /** Copies the sound as it is from ADTS into an MP4 container; returns its length in ms. */
    private fun repack(from: File, to: File): Long {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(from.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return 0
            extractor.selectTrack(track)
            val m = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val out = m.addTrack(extractor.getTrackFormat(track))
            m.start()
            val buffer = ByteBuffer.allocate(64 * 1024)
            val info = MediaCodec.BufferInfo()
            var last = 0L
            var frames = 0
            while (true) {
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                last = extractor.sampleTime
                info.set(0, n, last, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                m.writeSampleData(out, buffer, info)
                frames++
                extractor.advance()
            }
            if (frames == 0) return 0
            m.stop()
            return (last / 1000 + 23).coerceAtLeast(1) // + the last frame
        } finally {
            extractor.release()
            runCatching { muxer?.release() }
        }
    }

    // ---- The lists -------------------------------------------------------------------------------

    /** A recording as listed; [here]: its sound is on this device (not only in the synced list). */
    data class Item(val recording: Recording, val here: Boolean)

    private val _lists = MutableStateFlow<Map<String, List<Item>>>(emptyMap())
    /** Recordings by notebook id, newest last; only of notebooks asked for with [reload]. */
    val lists: StateFlow<Map<String, List<Item>>> = _lists.asStateFlow()

    fun file(notebookId: String, rec: Recording) = File(app.notebookStore.recordingsDir(notebookId), rec.fileName)

    /** Reads a notebook's list again (any thread). */
    fun reload(notebookId: String) { scope.launch { load(notebookId) } }

    private suspend fun load(notebookId: String) {
        val items = withContext(DiskDispatcher) {
            app.notebookStore.readRecordings(notebookId).map { Item(it, file(notebookId, it).exists()) }
        }
        _lists.update { it + (notebookId to items) }
    }

    private fun edit(notebookId: String, change: (List<Recording>) -> List<Recording>) {
        scope.launch {
            withContext(DiskDispatcher) {
                val store = app.notebookStore
                if (store.notebookDir(notebookId).exists()) store.writeRecordings(notebookId, change(store.readRecordings(notebookId)))
            }
            load(notebookId)
            if (app.library.state.value.notebook(notebookId) != null) app.library.markModified(notebookId)
        }
    }

    fun rename(notebookId: String, id: String, name: String) {
        edit(notebookId) { l -> l.map { if (it.id == id) it.copy(name = name.take(120)) else it } }
        _player.update { p -> if (p?.recording?.id == id) p.copy(recording = p.recording.copy(name = name.take(120))) else p }
    }

    fun delete(notebookId: String, rec: Recording) {
        if (_player.value?.recording?.id == rec.id) closePlayer()
        io.github.parthkinkar.openink.canvas.RecordingMarks.forget(rec.id)
        measuring?.let { (which, job) -> if (which == rec.id) job.cancel() }
        edit(notebookId) { l -> l.filter { it.id != rec.id }.also { file(notebookId, rec).delete(); quietFile(rec.id).delete() } }
    }

    // ---- Bookmarks of the recording in the player ------------------------------------------------

    /** Bookmarks the moment being played. */
    fun bookmarkPlayed() { val at = position(); editBookmarks { Bookmarks.add(it, at) } }
    fun renameBookmark(ms: Long, name: String) = editBookmarks { Bookmarks.rename(it, ms, name) }
    fun deleteBookmark(ms: Long) = editBookmarks { Bookmarks.delete(it, ms) }

    private fun editBookmarks(change: (List<Bookmark>) -> List<Bookmark>) {
        val p = _player.value ?: return
        val now = change(p.recording.bookmarks)
        if (now == p.recording.bookmarks) return
        _player.value = p.copy(recording = p.recording.copy(bookmarks = now))
        edit(p.notebookId) { l -> l.map { if (it.id == p.recording.id) it.copy(bookmarks = now) else it } }
    }

    // ---- Playing ---------------------------------------------------------------------------------

    /** The recording open in the player bar. [quiet]: its quiet parts, null until they're known. */
    data class Player(val notebookId: String, val recording: Recording, val playing: Boolean, val speed: Float, val quiet: List<Quiet>? = null)

    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()
    private var media: MediaPlayer? = null
    /** Where a seek under way is going (the player still tells the old place until it's there). */
    private var seekingTo: Long? = null
    private var speed = 1f

    /** Opens a recording in the player and starts it. False when its file can't be played. */
    fun open(notebookId: String, rec: Recording): Boolean {
        if (_live.value != null) return false
        closePlayer()
        val m = MediaPlayer()
        try {
            m.setAudioAttributes(ATTRS)
            m.setDataSource(file(notebookId, rec).path)
            m.prepare()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't play ${rec.id}", e)
            m.release()
            return false
        }
        m.setOnSeekCompleteListener { seekingTo = null }
        m.setOnCompletionListener { abandonFocus(); _player.update { it?.copy(playing = false) } }
        m.setOnErrorListener { _, what, extra -> Log.w(TAG, "Player error $what/$extra"); closePlayer(); true }
        media = m
        _player.value = Player(notebookId, rec.copy(durationMs = m.duration.toLong().takeIf { it > 0 } ?: rec.durationMs), false, speed)
        findQuiet(file(notebookId, rec), rec.id)
        play()
        return true
    }

    // Quiet parts: measured once per recording, when it's first opened in the player, and kept in the
    // cache. The sound itself is never changed.
    private fun quietFile(id: String) = File(app.cacheDir, "quiet/$id.json")
    /** What is being measured. It goes on when the player closes, so a long lecture is ready the next time. */
    private var measuring: Pair<String, Job>? = null

    private fun findQuiet(sound: File, id: String) {
        measuring?.let { (which, job) -> if (which == id && job.isActive) return else job.cancel() }
        measuring = id to scope.launch {
            val quiet = withContext(Dispatchers.IO) {
                runCatching { Silence.parse(quietFile(id).readText()) }.getOrNull() ?: runCatching {
                    LoudnessReader.read(sound) { isActive }?.let(Silence::find)?.also { q ->
                        runCatching { writeAtomically(quietFile(id)) { it.write(Silence.write(q).toByteArray()) } }
                    }
                }.onFailure { Log.w(TAG, "Couldn't measure $id", it) }.getOrDefault(emptyList())
            } ?: return@launch
            _player.update { if (it?.recording?.id == id) it.copy(quiet = quiet) else it }
        }
    }

    private val skipping get() = app.settings.state.value.skipSilence
    private val main = Handler(Looper.getMainLooper())
    /** While playing: jumps to the end of a quiet part when one is reached. */
    private val skipQuiet = object : Runnable {
        override fun run() {
            val p = _player.value?.takeIf { it.playing } ?: return
            if (skipping && seekingTo == null) p.quiet?.let { Silence.jump(it, position()) }?.let(::seek)
            main.postDelayed(this, 50)
        }
    }

    fun position(): Long {
        val p = _player.value ?: return 0
        return (seekingTo ?: media?.currentPosition?.toLong() ?: 0).coerceIn(0, p.recording.durationMs)
    }

    fun play() {
        val m = media ?: return
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (!noisyOn) {
            ContextCompat.registerReceiver(app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyOn = true
        }
        // From the end it starts over.
        if (position() >= (_player.value?.recording?.durationMs ?: 0) - 200) seek(0)
        m.start()
        applySpeed()
        _player.update { it?.copy(playing = true) }
        main.removeCallbacks(skipQuiet)
        main.post(skipQuiet)
    }

    fun pause() {
        media?.takeIf { it.isPlaying }?.pause()
        abandonFocus()
        _player.update { it?.copy(playing = false) }
    }

    fun seek(ms: Long) {
        val p = _player.value ?: return
        val to = ms.coerceIn(0, p.recording.durationMs)
        seekingTo = to
        media?.seekTo(to, MediaPlayer.SEEK_CLOSEST)
    }

    /** With quiet parts skipped, only what is heard counts: 10 seconds back never land in one. */
    fun skip(by: Long) = seek(_player.value?.quiet?.takeIf { skipping }?.let { Silence.move(it, position(), by) } ?: (position() + by))

    /** 0.75x to 2x; voices keep their pitch. Stays for the next recordings, until the app closes. */
    fun setSpeed(value: Float) {
        speed = value
        // Setting it on a paused player would start it.
        if (_player.value?.playing == true) applySpeed()
        _player.update { it?.copy(speed = value) }
    }

    private fun applySpeed() {
        val m = media ?: return
        runCatching { if (m.playbackParams.speed != speed) m.playbackParams = m.playbackParams.setSpeed(speed).setPitch(1f) }
            .onFailure { Log.w(TAG, "Couldn't change the speed", it) }
    }

    fun closePlayer() {
        media?.release()
        media = null
        seekingTo = null
        abandonFocus()
        if (noisyOn) { app.unregisterReceiver(noisy); noisyOn = false }
        _player.value = null
    }

    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRS)
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
        }, Handler(Looper.getMainLooper()))
        .build()

    private fun abandonFocus() { audio.abandonAudioFocusRequest(focus) }

    /** Headphones unplugged: pause instead of playing out loud. */
    private var noisyOn = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { pause() }
    }

    private companion object {
        const val TAG = "Recordings"
        /** Clear speech at about 29 MB an hour. */
        const val BIT_RATE = 64_000
        const val MIN_SPACE = 100L * 1024 * 1024
        val ATTRS: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}
