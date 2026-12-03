package io.github.parthkinkar.openink

import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Stylus button presses that arrive as key events (not as `MotionEvent.buttonState`).
 *
 * The Moto Pen Pro sends its side button over Bluetooth as Motorola's own key codes: 600 single
 * click (the system takes it for its pen menu), 601 double click, 603/604 press-and-hold. Only the
 * double click reaches the app whole, so that's the one we use. Other pens will need their own codes.
 */
object StylusButtons {
    private const val MOTO_PEN_DOUBLE_CLICK = 601

    private val _doubleClicks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** One item per double click of the pen's side button. */
    val doubleClicks: SharedFlow<Unit> = _doubleClicks

    /** Set while a screen reacts to the button (the editor); otherwise key events pass through. */
    var listening = false

    /** Returns true if the key event was the pen button and has been handled. */
    fun handle(event: KeyEvent): Boolean {
        if (!listening || event.keyCode != MOTO_PEN_DOUBLE_CLICK) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) _doubleClicks.tryEmit(Unit)
        return true
    }
}
