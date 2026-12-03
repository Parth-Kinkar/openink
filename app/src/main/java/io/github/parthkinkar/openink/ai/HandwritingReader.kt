package io.github.parthkinkar.openink.ai

import androidx.ink.strokes.StrokeInput
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import java.io.Closeable

/**
 * Turns lines of ink into text with ML Kit Digital Ink Recognition, on the tablet. It reads the pen
 * samples themselves (positions and timing), not a picture. The language model must be downloaded.
 * Holds the model in memory until [close].
 */
class HandwritingReader(language: String) : Closeable {

    private val client = DigitalInkRecognition.getClient(
        DigitalInkRecognizerOptions.builder(RecognitionModels.model(language)).setMaxResultCount(CANDIDATES).build(),
    )

    /** Likely readings of [line], best first (empty if nothing was recognised). */
    suspend fun read(line: InkLine, textBefore: String = ""): List<String> {
        val ink = Ink.builder()
        val sample = StrokeInput()
        var clock = 0L
        for (placed in line.strokes) {
            val inputs = placed.stroke.inputs
            val stroke = Ink.Stroke.builder()
            var last = 0L
            for (i in 0 until inputs.size) {
                inputs.populate(i, sample)
                last = sample.elapsedTimeMillis
                stroke.addPoint(Ink.Point.create(sample.x + placed.dx - line.box.left, sample.y + placed.dy - line.box.top, clock + last))
            }
            // Only the time within a stroke is saved; strokes are spaced as if written steadily.
            clock += last + PEN_LIFT_MS
            ink.addStroke(stroke.build())
        }
        val context = RecognitionContext.builder()
            .setPreContext(textBefore.takeLast(20))
            .setWritingArea(WritingArea(line.box.width().coerceAtLeast(1f), line.box.height().coerceAtLeast(1f)))
            .build()
        return client.recognize(ink.build(), context).await().candidates.map { it.text }.filter { it.isNotBlank() }
    }

    override fun close() = client.close()

    private companion object {
        const val CANDIDATES = 4
        const val PEN_LIFT_MS = 150L
    }
}
