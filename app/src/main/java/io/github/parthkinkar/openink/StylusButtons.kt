package io.github.parthkinkar.openink

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Stylus button presses that arrive as key events (not as `MotionEvent.buttonState`).
 *
 * The Moto Pen Pro sends its side button over Bluetooth as Motorola's own key codes: 600 single
 * click (the system takes it for its pen menu), 601 double click, 603/604 press-and-hold. Only the
 * double click reaches the app whole, so that's the one we use. Huawei's M-Pencil 3 sends 718 for a
 * double tap, two presses for each. Broadcasts of Honor's and Huawei's pencils: see [PencilTaps].
 */
object StylusButtons {
    private const val MOTO_PEN_DOUBLE_CLICK = 601
    private const val HUAWEI_PENCIL_DOUBLE_TAP = 718

    private val _doubleClicks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** One item per double click of the pen's side button. */
    val doubleClicks: SharedFlow<Unit> = _doubleClicks

    /** Set while a screen reacts to the button (the editor); otherwise key events pass through. */
    var listening = false

    private val taps = PencilTapRule()

    /** A pencil's double tap, however it came. */
    fun doubleTapped() {
        if (listening && taps.isNew(SystemClock.uptimeMillis())) _doubleClicks.tryEmit(Unit)
    }

    /** Returns true if the key event was the pen button and has been handled. */
    fun handle(event: KeyEvent): Boolean {
        if (!listening) return false
        val pressed = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        when (event.keyCode) {
            MOTO_PEN_DOUBLE_CLICK -> if (pressed) _doubleClicks.tryEmit(Unit)
            HUAWEI_PENCIL_DOUBLE_TAP -> if (pressed) doubleTapped()
            else -> return false
        }
        return true
    }
}

/** One double tap can be reported twice, as two keys or as a key and a broadcast: only the first counts. */
class PencilTapRule {
    private var last: Long? = null

    fun isNew(ms: Long): Boolean {
        val before = last
        if (before != null && ms - before < SAME_TAP_MS) return false
        last = ms
        return true
    }

    private companion object { const val SAME_TAP_MS = 500L }
}
