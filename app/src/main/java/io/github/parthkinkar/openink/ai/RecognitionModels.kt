package io.github.parthkinkar.openink.ai

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import java.util.Locale

/** A language handwriting can be read in. */
data class HandwritingLanguage(val tag: String, val name: String)

/** ML Kit's handwriting models: one download (about 20 MB) per language, kept on the tablet. */
object RecognitionModels {

    const val DEFAULT_LANGUAGE = "en-US"

    val languages: List<HandwritingLanguage> by lazy {
        DigitalInkRecognitionModelIdentifier.allModelIdentifiers()
            .map { it.languageTag }
            // "zxx…" are not languages (emoji, shapes, drawings); "-x-gesture" are editing gestures.
            .filter { !it.startsWith("zxx") && !it.contains("-x-") }
            .map { HandwritingLanguage(it, nameOf(it)) }
            .sortedBy { it.name }
    }

    fun nameOf(tag: String): String =
        Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH).ifBlank { tag }

    internal fun model(tag: String): DigitalInkRecognitionModel {
        val id = requireNotNull(DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag)) { "No handwriting model for $tag" }
        return DigitalInkRecognitionModel.builder(id).build()
    }

    private val manager get() = RemoteModelManager.getInstance()

    suspend fun isDownloaded(tag: String): Boolean = manager.isModelDownloaded(model(tag)).await()

    suspend fun download(tag: String) {
        manager.download(model(tag), DownloadConditions.Builder().build()).await()
    }

    suspend fun delete(tag: String) {
        manager.deleteDownloadedModel(model(tag)).await()
    }
}
