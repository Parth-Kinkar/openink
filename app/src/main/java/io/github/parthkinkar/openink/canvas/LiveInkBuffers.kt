package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Parcel
import android.util.Log
import androidx.annotation.Keep
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Keeps the ink library from flooding Android with "new memory" on Android 10 to 12. There it takes a new
 * [HardwareBuffer] (a handle to the live line's picture) for every pen movement, about 200 a second, and never closes
 * it; on some chips also a new [Bitmap] around it. Android counts each as new memory as large as the screen, so it
 * cleans up memory non-stop while the pen writes. Each clean-up goes through everything in memory: with a
 * very full note open or kept, the line lagged behind (#42).
 *
 * Called by the library itself: `CloseLiveInkBuffers` in `app/build.gradle.kts` puts the calls into its
 * `CanvasBufferedRendererV29`. It draws one picture at a time, each finished before the next begins.
 */
@Keep
object LiveInkBuffers {
    /** Of each of the library's renderers: a bitmap per picture, by the picture's id. */
    private val bitmaps = WeakHashMap<Any, HashMap<Long, Bitmap>>()

    /**
     * In place of `images.remove(buffer)`, where the library gives a picture back. If the chip keeps the picture
     * between drawings ([keepsPicture]), it's on screen by then and nothing uses the handle again.
     */
    @JvmStatic
    fun remove(images: HashMap<*, *>, buffer: Any, keepsPicture: Boolean): Any? {
        val image = images.remove(buffer)
        if (keepsPicture) (buffer as HardwareBuffer).close()
        return image
    }

    /** On other chips the library draws the [last] picture again under the new one. That one is done now. */
    @JvmStatic
    fun drawn(last: HardwareBuffer?, new: HardwareBuffer) {
        if (last !== new) last?.close()
    }

    /**
     * In place of `Bitmap.wrapHardwareBuffer`, for drawing the last picture again. The library goes round a few
     * pictures, so a few bitmaps do.
     */
    @JvmStatic
    fun wrap(buffer: HardwareBuffer, colors: ColorSpace, renderer: Any): Bitmap? {
        if (!LiveInkCheck.passed) return Bitmap.wrapHardwareBuffer(buffer, colors)
        return synchronized(bitmaps) { reuse(bitmaps.getOrPut(renderer) { HashMap() }, buffer, colors) }
    }

    internal fun reuse(known: HashMap<Long, Bitmap>, buffer: HardwareBuffer, colors: ColorSpace): Bitmap? {
        val id = idOf(buffer) ?: return Bitmap.wrapHardwareBuffer(buffer, colors)
        known[id]?.let { return it }
        // More than it ever goes round: they are new ones each time, and the old ones only take up memory.
        if (known.size >= MOST) known.clear()
        return Bitmap.wrapHardwareBuffer(buffer, colors)?.also { known[id] = it }
    }

    /**
     * The picture's own number, the same for every handle to it. Android has `getId` only from 14 on, but writes the
     * number down when a picture is handed to another app: length, number of files, then the picture's
     * description ("GB01", width, height, stride, format, layers, usage, and the id in two halves).
     */
    private fun idOf(buffer: HardwareBuffer): Long? {
        val parcel = Parcel.obtain()
        try {
            buffer.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            if (parcel.dataSize() < 4 * 11) return null
            val head = IntArray(11) { parcel.readInt() }
            if (head[2] != GB01 || head[3] != buffer.width || head[4] != buffer.height) return null
            return (head[9].toLong() shl 32) or (head[10].toLong() and 0xFFFFFFFFL)
        } finally {
            parcel.recycle()
        }
    }

    private const val GB01 = 0x47423031
    private const val MOST = 6
}

/**
 * Does a bitmap around a picture show what was drawn into that picture later? It does as far as we know, but graphics
 * chips differ. So this draws a row of pictures out of sight, each with the last one under it as the ink library
 * does, and looks whether everything drawn is still there. Once per start of the app; if not, bitmaps aren't reused.
 */
internal object LiveInkCheck {
    /** False until the check is done. */
    @Volatile var passed = false
        private set
    private var started = false

    /** Main thread. Newer Android versions draw live ink another way. */
    fun start() {
        if (started || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        started = true
        thread(name = "LiveInkCheck") {
            val from = System.nanoTime()
            passed = try { check() } catch (e: Throwable) { Log.w(TAG, "check failed, not reusing bitmaps", e); false }
            Log.i(TAG, "passed: $passed, ${(System.nanoTime() - from) / 1_000_000} ms")
        }
    }

    @SuppressLint("WrongConstant")
    private fun check(): Boolean {
        val usage = HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY
        val colors = ColorSpace.get(ColorSpace.Named.SRGB)
        val reader = ImageReader.newInstance(SIZE, SIZE, PixelFormat.RGBA_8888, 2, usage)
        val node = RenderNode(TAG).apply { setPosition(0, 0, SIZE, SIZE) }
        val renderer = HardwareRenderer().apply { isOpaque = false; setContentRoot(node); setSurface(reader.surface); start() }
        val known = HashMap<Long, Bitmap>()
        val copy = Paint().apply { blendMode = BlendMode.SRC }
        val mark = Paint().apply { color = Color.BLACK }
        var last: HardwareBuffer? = null
        try {
            for (i in 0 until CELLS * CELLS) {
                val c = node.beginRecording()
                c.drawColor(Color.BLACK, BlendMode.CLEAR)
                last?.let { c.drawBitmap(LiveInkBuffers.reuse(known, it, colors) ?: return false, 0f, 0f, copy) }
                val x = i % CELLS * CELL; val y = i / CELLS * CELL
                c.drawRect(x + 4f, y + 4f, x + CELL - 4f, y + CELL - 4f, mark)
                node.endRecording()
                val done = CountDownLatch(1)
                renderer.createRenderRequest().setFrameCommitCallback({ it.run() }, { done.countDown() }).syncAndDraw()
                if (!done.await(1, TimeUnit.SECONDS)) return false
                val image = reader.acquireNextImage() ?: return false
                val buffer = image.hardwareBuffer
                image.close()
                last?.close()
                last = buffer ?: return false
            }
            // Never the same picture twice: nothing was tried.
            if (known.size >= CELLS * CELLS - 1) return false
            val shown = Bitmap.wrapHardwareBuffer(last ?: return false, colors)?.copy(Bitmap.Config.ARGB_8888, false) ?: return false
            return (0 until CELLS * CELLS).all { Color.alpha(shown.getPixel(it % CELLS * CELL + CELL / 2, it / CELLS * CELL + CELL / 2)) == 255 }
        } finally {
            last?.close()
            renderer.stop(); renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }

    private const val TAG = "LiveInkCheck"
    private const val CELLS = 5
    private const val CELL = 64
    private const val SIZE = CELLS * CELL
}
