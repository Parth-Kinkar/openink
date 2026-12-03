package io.github.parthkinkar.openink

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Debug builds only: logs what the stylus sends for its buttons (button state on touch and hover,
 * button press/release events, and key events such as a Bluetooth pen's clicks), so we can see
 * which presses the app can react to. Read it with `adb logcat -s OpeninkPen`.
 */
object PenButtonLog {
    private const val TAG = "OpeninkPen"
    private var enabled = false
    private var lastButtons = 0

    fun init(context: Context) {
        enabled = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** Touches and hover: only presses, lifts, button events and button-state changes (not every move). */
    fun motion(event: MotionEvent, where: String) {
        if (!enabled) return
        val tool = event.getToolType(event.actionIndex)
        if (tool != MotionEvent.TOOL_TYPE_STYLUS && tool != MotionEvent.TOOL_TYPE_ERASER) return
        val action = event.actionMasked
        val changed = event.buttonState != lastButtons
        val interesting = changed || action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE ||
            action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_EXIT
        if (!interesting) return
        lastButtons = event.buttonState
        Log.i(
            TAG,
            "$where ${MotionEvent.actionToString(event.action)} tool=${toolName(tool)} " +
                "buttons=${buttonNames(event.buttonState)} actionButton=${buttonNames(event.actionButton)} " +
                "device=${event.device?.name}",
        )
    }

    fun key(event: KeyEvent) {
        if (!enabled) return
        Log.i(
            TAG,
            "key ${if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"} ${KeyEvent.keyCodeToString(event.keyCode)} " +
                "scan=${event.scanCode} repeat=${event.repeatCount} source=0x${Integer.toHexString(event.source)} " +
                "stylus=${event.isFromSource(InputDevice.SOURCE_STYLUS)} device=${event.device?.name}",
        )
    }

    private fun toolName(tool: Int) = when (tool) {
        MotionEvent.TOOL_TYPE_STYLUS -> "STYLUS"
        MotionEvent.TOOL_TYPE_ERASER -> "ERASER"
        else -> tool.toString()
    }

    private fun buttonNames(state: Int): String {
        if (state == 0) return "none"
        val names = listOf(
            MotionEvent.BUTTON_STYLUS_PRIMARY to "STYLUS_PRIMARY",
            MotionEvent.BUTTON_STYLUS_SECONDARY to "STYLUS_SECONDARY",
            MotionEvent.BUTTON_PRIMARY to "PRIMARY",
            MotionEvent.BUTTON_SECONDARY to "SECONDARY",
            MotionEvent.BUTTON_TERTIARY to "TERTIARY",
        ).filter { (bit, _) -> state and bit != 0 }.map { it.second }
        return names.joinToString("+").ifEmpty { "0x" + Integer.toHexString(state) }
    }
}
