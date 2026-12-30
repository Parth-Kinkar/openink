package io.github.parthkinkar.openink.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/** What the app shows right now, with where its top left corner is on the screen. */
internal class ScreenPicture(val bitmap: Bitmap, val left: Int, val top: Int)

/** Takes a picture of the editor, without the cards and dialogs over it; null when the tablet won't give one. */
internal fun takeScreenPicture(context: Context, onDone: (ScreenPicture?) -> Unit) {
    val window = context.activity()?.window
    val view = window?.peekDecorView()
    if (view == null || view.width <= 0 || view.height <= 0) { onDone(null); return }
    val at = IntArray(2).also(view::getLocationOnScreen)
    try {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(window, bitmap, { result ->
            onDone(if (result == PixelCopy.SUCCESS) ScreenPicture(bitmap, at[0], at[1]) else null)
        }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        onDone(null) // the window has no surface (yet)
    } catch (_: OutOfMemoryError) {
        onDone(null)
    }
}

/** The editor to pick a colour from: a magnifier follows the finger or pen, and lifting it picks. */
@Composable
internal fun EyedropperOverlay(picture: ScreenPicture, onPick: (Color) -> Unit, onCancel: () -> Unit) {
    Dialog(onCancel, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val image = remember(picture) { picture.bitmap.asImageBitmap() }
        var at by remember { mutableStateOf<Offset?>(null) }
        // The picture lies exactly over what it shows, also where the dialog starts somewhere else.
        fun shift(): Offset { val here = IntArray(2).also(view::getLocationOnScreen); return Offset((picture.left - here[0]).toFloat(), (picture.top - here[1]).toFloat()) }
        fun pixel(p: Offset): IntOffset = (p - shift()).let {
            IntOffset(it.x.roundToInt().coerceIn(0, picture.bitmap.width - 1), it.y.roundToInt().coerceIn(0, picture.bitmap.height - 1))
        }
        fun colour(p: Offset) = pixel(p).let { Color(ColorValues.solid(picture.bitmap.getPixel(it.x, it.y))) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Canvas(
                Modifier.fillMaxSize().semantics { contentDescription = "Touch a colour to pick it" }
                    .trackPointer(onUp = { p -> onPick(colour(p)) }) { p, _ -> at = p },
            ) {
                val s = shift()
                drawImage(image, s)
                val p = at ?: return@Canvas
                val r = 52.dp.toPx()
                val gap = 28.dp.toPx()
                // Above the finger, where it can be seen; below it near the top.
                val y = if (p.y - gap - 2 * r > 0) p.y - gap - r else p.y + gap + r
                val c = Offset(p.x.coerceIn(r, size.width - r), y)
                val px = pixel(p)
                val cells = 11
                val cell = 2 * r / cells
                clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }) {
                    drawRect(Color.Black, c - Offset(r, r), Size(2 * r, 2 * r))
                    drawImage(
                        image, IntOffset(px.x - cells / 2, px.y - cells / 2), IntSize(cells, cells),
                        IntOffset((c.x - r).roundToInt(), (c.y - r).roundToInt()), IntSize((2 * r).roundToInt(), (2 * r).roundToInt()), filterQuality = FilterQuality.None,
                    )
                }
                val picked = colour(p)
                drawCircle(picked, r, c, style = Stroke(9.dp.toPx()))
                drawCircle(Color.White, r + 5.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
                drawRect(Color.Black, c - Offset(cell / 2 + 1, cell / 2 + 1), Size(cell + 2, cell + 2), style = Stroke(1.dp.toPx()))
                drawRect(Color.White, c - Offset(cell / 2, cell / 2), Size(cell, cell), style = Stroke(1.dp.toPx()))
            }
            val c = Oi.colors
            Row(
                Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(top = 12.dp).height(44.dp).clip(RoundedCornerShape(22.dp))
                    .background(c.card).border(1.dp, c.outline, RoundedCornerShape(22.dp)).padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val p = at
                if (p != null) Box(Modifier.size(20.dp).background(colour(p), CircleShape).border(1.dp, c.outline, CircleShape))
                Text(p?.let { ColorValues.hex(colour(it).toArgb()) } ?: "Touch a colour to pick it", style = CardLabelStyle, color = c.text)
                SmallRoundButton(Sym.Close, "Cancel", size = 32.dp, onClick = onCancel)
            }
        }
    }
}
