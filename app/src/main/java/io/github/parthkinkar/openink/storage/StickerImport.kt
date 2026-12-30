package io.github.parthkinkar.openink.storage

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Makes stickers of picture files. Not for the main thread. */
object StickerImport {
    class Sticker(val bytes: ByteArray, val type: String, val width: Int, val height: Int)

    /** Longest side of a sticker: huge pictures are made smaller while they're read. */
    private const val MAX_PX = 1600
    private const val SVG_PX = 1024
    private const val MAX_BYTES = 64 * 1024 * 1024

    /** Reads PNG, WebP, SVG and whatever else Android can; clear parts stay clear. */
    fun read(resolver: ContentResolver, uri: Uri): Sticker {
        val bytes = resolver.openInputStream(uri)?.use { ElementLibrary.readLimited(it, MAX_BYTES) } ?: throw IOException("The picture couldn't be opened")
        val bitmap = if (SvgImage.looksLikeSvg(bytes)) SvgImage.render(SvgImage.parse(bytes.decodeToString()), SVG_PX) else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_PX) {
                    val f = MAX_PX.toFloat() / longest
                    decoder.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
                }
            }
        }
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
