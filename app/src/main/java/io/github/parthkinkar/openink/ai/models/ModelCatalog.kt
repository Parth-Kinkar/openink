package io.github.parthkinkar.openink.ai.models

/** What a model is for. Each task has its own group on the AI models page. */
enum class ModelTask(val title: String, val fileHint: String) {
    SUMMARY("Summaries", "a LiteRT-LM model (.litertlm)"),
    SPEECH("Speech to text", "a whisper.cpp model (ggml .bin)"),
}

/**
 * A model in our short, tested list. Files come from Hugging Face (public, no login); [sha256] and
 * [sizeBytes] are checked after download, so a changed or broken file is never used.
 */
data class CatalogModel(
    val id: String,
    val task: ModelTask,
    val name: String,
    val bestFor: String,
    val languages: String,
    val licence: String,
    val url: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Memory it needs while running (MB), from the makers' measurements; used for the fit label. */
    val memoryMb: Int,
    /** Higher = better results. The best one that fits is "Recommended". */
    val quality: Int,
)

object ModelCatalog {
    private const val HF = "https://huggingface.co"

    val all: List<CatalogModel> = listOf(
        CatalogModel(
            id = "gemma-4-e2b",
            task = ModelTask.SUMMARY,
            name = "Gemma 4 E2B",
            bestFor = "Good summaries of long notes; the best balance for most tablets",
            languages = "English",
            licence = "Apache-2.0 (Google)",
            url = "$HF/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            fileName = "gemma-4-E2B-it.litertlm",
            sizeBytes = 2_588_147_712,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            memoryMb = 1800,
            quality = 2,
        ),
        CatalogModel(
            id = "gemma-4-e4b",
            task = ModelTask.SUMMARY,
            name = "Gemma 4 E4B",
            bestFor = "The most careful summaries; slow, and needs a lot of memory",
            languages = "English",
            licence = "Apache-2.0 (Google)",
            url = "$HF/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            fileName = "gemma-4-E4B-it.litertlm",
            sizeBytes = 3_659_530_240,
            sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
            memoryMb = 3400,
            quality = 3,
        ),
        CatalogModel(
            id = "qwen3-1.7b",
            task = ModelTask.SUMMARY,
            name = "Qwen3 1.7B",
            bestFor = "Quick summaries of short notes; small download",
            languages = "English",
            licence = "Apache-2.0 (Alibaba)",
            url = "$HF/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            sizeBytes = 977_184_032,
            sha256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8",
            memoryMb = 2000,
            quality = 1,
        ),
        CatalogModel(
            id = "whisper-small-en",
            task = ModelTask.SPEECH,
            name = "Whisper small (English)",
            bestFor = "Accurate transcripts of lectures and meetings",
            languages = "English",
            licence = "MIT (OpenAI, whisper.cpp)",
            url = "$HF/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
            fileName = "ggml-small.en-q5_1.bin",
            sizeBytes = 190_098_681,
            sha256 = "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30",
            memoryMb = 500,
            quality = 2,
        ),
        CatalogModel(
            id = "whisper-base-en",
            task = ModelTask.SPEECH,
            name = "Whisper base (English)",
            bestFor = "Fast transcripts of clear speech; small download",
            languages = "English",
            licence = "MIT (OpenAI, whisper.cpp)",
            url = "$HF/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin",
            fileName = "ggml-base.en-q5_1.bin",
            sizeBytes = 59_721_011,
            sha256 = "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f",
            memoryMb = 250,
            quality = 1,
        ),
    )

    fun byId(id: String): CatalogModel? = all.firstOrNull { it.id == id }

    fun forTask(task: ModelTask): List<CatalogModel> = all.filter { it.task == task }

    /** The first bytes every model file of this task starts with (checked on import). */
    fun magic(task: ModelTask): ByteArray = when (task) {
        ModelTask.SUMMARY -> "LITERTLM".toByteArray()
        ModelTask.SPEECH -> "lmgg".toByteArray() // "ggml", stored little-endian
    }
}
