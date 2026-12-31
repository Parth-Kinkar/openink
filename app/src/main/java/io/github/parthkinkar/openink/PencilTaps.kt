package io.github.parthkinkar.openink

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Honor's and Huawei's pencils: their systems tell the app in front about a double tap with a
 * broadcast, not with a pen button. Honor's guide (MagicOS 7 and later) says to listen only while
 * the window has the focus: https://developer.honor.com/cn/docs/11013/guides/feature-doubleclick
 * (The Choice Pencil sends key 755 as well; reacting to both would switch twice.)
 * Huawei's: https://developer.huawei.com/consumer/cn/doc/connectivity-Guides/double-click-function-0000001166918053
 * Its newer pencils send a key instead, see [StylusButtons].
 *
 * The system sends it, so the receiver has to be open to other apps; all it can do is switch
 * between the pen and the eraser.
 */
class PencilTaps(private val activity: Activity) {
    private var listening = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action in DOUBLE_TAPS) StylusButtons.doubleTapped()
        }
    }

    fun focusChanged(hasFocus: Boolean) {
        if (hasFocus == listening) return
        listening = hasFocus
        if (hasFocus) {
            val filter = IntentFilter()
            DOUBLE_TAPS.forEach(filter::addAction)
            ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        } else {
            activity.unregisterReceiver(receiver)
        }
    }

    private companion object {
        val DOUBLE_TAPS = listOf("com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK", "com.huawei.stylus.action.BUTTON_DOUBLE_PRESSED")
    }
}
