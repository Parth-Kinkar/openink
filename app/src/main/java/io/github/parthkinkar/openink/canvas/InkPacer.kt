package io.github.parthkinkar.openink.canvas

import android.graphics.Color
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import androidx.ink.authoring.ExperimentalLatencyDataApi
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.authoring.latency.LatencyData
import java.time.Duration

/**
 * Which drawings of live ink are still under way. Times are in milliseconds; a drawing is known by
 * the time of its last pen sample. While drawings take at most [quickMs], [quickLimit] may be under way
 * at once (waiting would only make ink later); when they take longer, [limit]. Of these, only [unread]
 * may not have been handed to the chip yet: the library would draw several such movements in one go,
 * and then still do an empty drawing for each of the others.
 */
class PaceQueue(private val limit: Int, private val quickLimit: Int, private val quickMs: Long, private val unread: Int, private val staleMs: Long) {
    private class Drawing(val ticket: Int, val sample: Long, val at: Long) { var submitted = false }

    private val waiting = ArrayDeque<Drawing>()
    private var lastTicket = 0
    /** How long the last finished drawing took, from the pen to the chip being done. */
    private var took = 0L

    /** Whether another drawing may start. One that never reported back stops counting after [staleMs]. */
    fun isFree(now: Long): Boolean {
        while (waiting.isNotEmpty() && now - waiting.first().at >= staleMs) waiting.removeFirst()
        if (waiting.count { !it.submitted } >= unread) return false
        return waiting.size < if (took <= quickMs) quickLimit else limit
    }

    fun sent(sample: Long, now: Long) {
        waiting.addLast(Drawing(++lastTicket, sample, now))
    }

    /** The ink up to [sample] was handed to the graphics chip. The newest drawing this is news for, or null. */
    fun submitted(sample: Long): Int? {
        var newest: Int? = null
        for (d in waiting) if (!d.submitted && d.sample <= sample) { d.submitted = true; newest = d.ticket }
        return newest
    }

    /** The graphics chip is done with drawing [ticket], and so with all before it. */
    fun finished(ticket: Int, now: Long) {
        waiting.firstOrNull { it.ticket == ticket }?.let { took = now - it.at }
        while (waiting.isNotEmpty() && waiting.first().ticket <= ticket) waiting.removeFirst()
    }
}

/**
 * Hands pen movements to [layer] no faster than they can be drawn.
 *
 * The ink library starts one drawing per call of `addToStroke`, also when an earlier one has already
 * drawn everything. A pen reports about 240 movements a second; when the graphics chip is slower than
 * that, needless drawings fill its queue and new ink waits behind them. So a movement that comes while
 * drawings are under way is kept, and goes with the ones after it in a single call. No sample is lost.
 *
 * Android 14 and newer only: before that, live ink waits for the chip after every drawing, so no queue
 * builds up. Main thread only.
 */
@OptIn(ExperimentalLatencyDataApi::class)
class InkPacer(private val view: View, layer: InProgressStrokesView, private val predict: () -> MotionEvent?) {
    private val paced = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    /** Only ever another one where [LAYER_FOR_ONE_WINDOW], so never while [paced]. */
    var layer: InProgressStrokesView = layer
    private val queue = PaceQueue(LIMIT, QUICK_LIMIT, QUICK_MS, UNREAD, STALE_MS)
    private var held: MotionEvent? = null
    private var heldId: InProgressStrokeId? = null
    private var heldPredicts = false
    private var probe: ChipProbe? = null
    private val sendStale = Runnable { sendHeld() }
    private val sendNext = Runnable { if (queue.isFree(SystemClock.uptimeMillis())) send() }

    init {
        if (paced) layer.setLatencyDataCallback { data ->
            if (data.strokeAction == LatencyData.StrokeAction.ADD) queue.submitted(data.osDetectsEvent / 1_000_000)?.let(::onSubmitted)
        }
    }

    /** Adds the samples of [event] (one pointer, or [pointerId] of several) to stroke [id]; keeps no reference to it. */
    fun add(event: MotionEvent, pointerId: Int, id: InProgressStrokeId, predicts: Boolean) {
        if (held == null && (!paced || queue.isFree(SystemClock.uptimeMillis()))) {
            send(event, pointerId, id, predicts)
            return
        }
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return
        val kept = held
        if (kept == null) {
            held = event.onePointer(index)
            heldId = id
            view.postDelayed(sendStale, STALE_MS)
        } else {
            kept.append(event, index)
        }
        heldPredicts = predicts
        if (queue.isFree(SystemClock.uptimeMillis())) sendHeld()
    }

    /** Adds what is still kept, before the stroke ends. */
    fun flush() {
        heldPredicts = false
        send()
    }

    /** Forgets what is kept: its stroke was cancelled. */
    fun drop() {
        view.removeCallbacks(sendStale)
        held?.recycle()
        held = null
        heldId = null
    }

    fun release() {
        drop()
        view.removeCallbacks(sendNext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) probe?.close()
        probe = null
    }

    private fun send() {
        val event = held ?: return
        val id = heldId ?: return
        held = null
        view.removeCallbacks(sendStale)
        try { send(event, event.getPointerId(0), id, heldPredicts) } finally { event.recycle() }
    }

    private fun sendHeld() {
        if (held == null) return
        if (queue.isFree(SystemClock.uptimeMillis())) send() else view.postDelayed(sendStale, STALE_MS / 4)
    }

    private fun send(event: MotionEvent, pointerId: Int, id: InProgressStrokeId, predicts: Boolean) {
        val prediction = if (predicts) predict() else null
        try {
            layer.addToStroke(event, pointerId, id, prediction)
        } finally {
            prediction?.recycle()
        }
        if (paced) queue.sent(event.eventTime, SystemClock.uptimeMillis())
    }

    private fun onSubmitted(ticket: Int) {
        view.post(sendNext)
        // Reported as soon as the chip has the job; the probe tells when it is done.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && view.isAttachedToWindow) {
            val p = probe ?: ChipProbe { onFinished(it) }.also { probe = it }
            p.await(ticket)
        } else {
            onFinished(ticket)
        }
    }

    private fun onFinished(ticket: Int) {
        queue.finished(ticket, SystemClock.uptimeMillis())
        sendHeld()
    }

    companion object {
        /** The ink library's live layer can't come back on screen once it was taken off (Android 10 to 12). */
        val LAYER_FOR_ONE_WINDOW = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

        /** Drawings under way at once: one being drawn, and the next one ready for the chip. */
        private const val LIMIT = 2
        /** With a quick chip: measured on the Moto Pad, ink is then no later than without pacing. */
        private const val QUICK_LIMIT = 4
        private const val QUICK_MS = 16L
        /** 1 leaves no empty drawings at all, but makes ink about a millisecond later on a quick chip. */
        private const val UNREAD = 2
        private const val STALE_MS = 200L

        private fun MotionEvent.onePointer(index: Int): MotionEvent {
            val props = arrayOf(MotionEvent.PointerProperties().also { getPointerProperties(index, it) })
            val c = MotionEvent.PointerCoords()
            val first = if (historySize > 0) getHistoricalEventTime(0) else eventTime
            if (historySize > 0) getHistoricalPointerCoords(index, 0, c) else getPointerCoords(index, c)
            val copy = MotionEvent.obtain(
                downTime, first, MotionEvent.ACTION_MOVE, 1, props, arrayOf(c), metaState, buttonState,
                xPrecision, yPrecision, deviceId, 0, source, flags,
            )
            if (historySize > 0) copy.append(this, index, from = 1)
            return copy
        }

        private fun MotionEvent.append(event: MotionEvent, index: Int, from: Int = 0) {
            val c = arrayOf(MotionEvent.PointerCoords())
            for (h in from until event.historySize) {
                event.getHistoricalPointerCoords(index, h, c[0])
                addBatch(event.getHistoricalEventTime(h), c, event.metaState)
            }
            event.getPointerCoords(index, c[0])
            addBatch(event.eventTime, c, event.metaState)
        }
    }
}

/**
 * Tells when the graphics chip has done everything it was given so far: a tiny off-screen drawing goes
 * into the same queue, and Android reports when that one is finished.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class ChipProbe(private val onFinished: (Int) -> Unit) {
    private val main = Handler(android.os.Looper.getMainLooper())
    private val thread = HandlerThread("InkPacer").apply { start() }
    private val waiter = Handler(thread.looper)
    private val buffer = HardwareBuffer.create(
        SIZE, SIZE, HardwareBuffer.RGBA_8888, 1,
        HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
    )
    private val renderer = android.graphics.HardwareBufferRenderer(buffer).apply {
        setContentRoot(RenderNode("InkPacer").apply {
            setPosition(0, 0, SIZE, SIZE)
            beginRecording().drawColor(Color.BLACK)
            endRecording()
        })
    }
    private var closed = false

    fun await(ticket: Int) {
        renderer.obtainRenderRequest().draw({ waiter.post(it) }) { result ->
            result.fence.use { it.await(Duration.ofMillis(500)) }
            main.postAtFrontOfQueue { if (!closed) onFinished(ticket) }
        }
    }

    fun close() {
        closed = true
        // After the answers still on their way.
        waiter.post { renderer.close(); buffer.close(); thread.quitSafely() }
    }

    private companion object { const val SIZE = 16 }
}
