package io.github.parthkinkar.openink.storage

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Makes stickers of picture files. Not for the main thread. */
object StickerImport {
    class Sticker(val bytes: ByteArray, val type: String, val width: Int, val height: Int)

    /** Longest side of a sticker: huge pictures are made smaller while they're read. */
    private const val MAX_PX = 1600
    private const val SVG_PX = 1024
    /** Longest side of a picture that comes in a pack: as with Insert image. */
    private const val MAX_PACK_PX = 2400
    private const val MAX_BYTES = 64 * 1024 * 1024

    /** Reads PNG, WebP, SVG and whatever else Android can; clear parts stay clear. */
    fun read(resolver: ContentResolver, uri: Uri): Sticker {
        val bytes = resolver.openInputStream(uri)?.use { ElementLibrary.readLimited(it, MAX_BYTES) } ?: throw IOException("The picture couldn't be opened")
        val bitmap = if (SvgImage.looksLikeSvg(bytes)) SvgImage.render(SvgImage.parse(bytes.decodeToString()), SVG_PX) else decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), MAX_PX)
        return sticker(bitmap)
    }

    /** A picture of a pack in a size that can be drawn, and its type; null when it is already. */
    fun fitted(file: File): Pair<ByteArray, String>? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
        if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("The picture is damaged")
        if (maxOf(size.outWidth, size.outHeight) <= MAX_PACK_PX) return null
        return sticker(decode(ImageDecoder.createSource(file), MAX_PACK_PX)).let { it.bytes to it.type }
    }

    private fun decode(source: ImageDecoder.Source, maxPx: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > maxPx) {
            val f = maxPx.toFloat() / longest
            decoder.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
        }
    }

    private fun sticker(bitmap: Bitmap): Sticker {
        val clear = bitmap.hasAlpha()
        val out = ByteArrayOutputStream()
        bitmap.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, out)
        return Sticker(out.toByteArray(), if (clear) "png" else "jpg", bitmap.width, bitmap.height).also { bitmap.recycle() }
    }

    /** The file's name without its ending. */
    fun nameOf(resolver: ContentResolver, uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull().orEmpty().substringBeforeLast('.').replace('_', ' ').replace('-', ' ')
}
