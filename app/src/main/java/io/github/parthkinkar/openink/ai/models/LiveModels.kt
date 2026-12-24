package io.github.parthkinkar.openink.ai.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The live model list (Settings → AI → "Find more models on Hugging Face"): Google's
 * `litert-community` text models, fetched only when the user taps. Each model becomes a
 * [CatalogModel] with `tested = false`, pinned to the repository commit seen at fetch time and
 * carrying the file's size and SHA-256 from Hugging Face, so the download check works as for the
 * tested list. Only public API calls without an account; nothing about the user is sent.
 */
object HuggingFaceModels {
    private const val HF = "https://huggingface.co"
    private const val AUTHOR = "litert-community"

    /** Repositories that aren't for writing summaries: embeddings, speech, tools, coders, chip builds… */
    private val repoSkip = listOf(
        "embedding", "functiongemma", "asr", "whisper", "parakeet", "moonshine", "code", "weight-space",
        "translator", "shield", "guard", "npu", "medgemma", "fastvlm", "vl", "vision", "math", "reward", "rerank",
        "audio", "tts", "base", "-pt", "ocr", "vla", "docling",
        // Reasoning models write long working-out before answering: slow, poor for summaries.
        "think", "reasoning", "r1",
    )

    /** Models from these labs only (the base model's owner), so the list stays to well-known models. */
    private val labs = setOf(
        "google", "qwen", "microsoft", "huggingfacetb", "mistralai", "deepseek-ai", "allenai", "ibm-granite",
        "liquidai", "nvidia", "tiiuae", "openbmb", "meta-llama", "coherelabs", "openai", "baidu", "moonshotai",
        "sakanaai", "xiaomi-research",
    )

    /** How many models the list keeps (the most downloaded on Hugging Face). */
    private const val MAX_MODELS = 25
    private val pipelineOk = setOf("text-generation", "image-text-to-text", "")

    /** Files built for one chip or platform (other chips, the web, Apple, Intel, NPUs). */
    private val fileSkip = listOf(
        "_google_tensor_", "_qualcomm_", "qualcomm.", "mediatek", ".mt6", "_mt6", "-web", "_web", "_npu", "npu_",
        "_intel_", "_coreai", "_ane", "mac_gpu", "_aot_", "_g3.", "_g4.", "_g5.", "_g6.",
    )

    private val makers = mapOf(
        "google" to "Google", "qwen" to "Alibaba Qwen", "microsoft" to "Microsoft", "huggingfacetb" to "Hugging Face",
        "mistralai" to "Mistral AI", "deepseek-ai" to "DeepSeek", "allenai" to "Ai2", "liquidai" to "Liquid AI",
        "openbmb" to "OpenBMB", "sakanaai" to "Sakana AI", "meta-llama" to "Meta", "apple" to "Apple",
        "weiboai" to "Weibo AI", "menlo" to "Menlo Research", "ibm-granite" to "IBM",
    )

    private val languageNames = mapOf(
        "en" to "English", "ja" to "Japanese", "zh" to "Chinese", "fr" to "French", "de" to "German",
        "es" to "Spanish", "it" to "Italian", "pt" to "Portuguese", "ko" to "Korean", "hi" to "Hindi",
    )

    /** Fetches the list. [testedRepos]: repositories already in our tested list (their pinned file stands). */
    suspend fun fetch(testedRepos: Set<String>): List<CatalogModel> = withContext(Dispatchers.IO) {
        // Hugging Face pages the list (Link: <…>; rel="next").
        val listed = mutableListOf<JSONObject>()
        var next: String? = "$HF/api/models?author=$AUTHOR&limit=500&full=true&cardData=true"
        var pages = 0
        while (next != null && pages++ < 10) {
            val (body, link) = getWithLink(next)
            val a = JSONArray(body)
            (0 until a.length()).mapTo(listed) { a.getJSONObject(it) }
            next = link?.let { Regex("<([^>]+)>;\\s*rel=\"next\"").find(it)?.groupValues?.get(1) }
        }
        val candidates = listed.filter { m ->
            val repo = m.getString("id")
            val name = repo.substringAfter('/').lowercase()
            val gated = m.opt("gated").let { it != null && it != false && it.toString() != "false" }
            val pipeline = m.optString("pipeline_tag", "").let { if (it == "null") "" else it }
            val hasFile = m.optJSONArray("siblings")?.let { s ->
                (0 until s.length()).any { s.getJSONObject(it).optString("rfilename").endsWith(".litertlm") }
            } == true
            val card = m.optJSONObject("cardData") ?: JSONObject()
            val base = card.opt("base_model").let { if (it is JSONArray) it.optString(0) else it?.toString().orEmpty() }
            val lab = base.substringBefore('/', "").lowercase()
            hasFile && !gated && pipeline in pipelineOk && repo !in testedRepos && lab in labs && repoSkip.none { it in name }
        }.sortedByDescending { it.optLong("downloads") }.take(MAX_MODELS - testedRepos.size)
        val limit = Semaphore(6)
        coroutineScope {
            candidates.map { m -> async { limit.withPermit { runCatching { describe(m) }.getOrNull() } } }.awaitAll()
        }.filterNotNull().sortedBy { it.name.lowercase() }
    }

    /** One repository → its best general-purpose file, pinned to the current commit. */
    private fun describe(listed: JSONObject): CatalogModel? {
        val repo = listed.getString("id")
        val info = JSONObject(get("$HF/api/models/${repo.split('/').joinToString("/") { enc(it) }}?blobs=true"))
        val commit = info.getString("sha")
        val siblings = info.getJSONArray("siblings")
        data class F(val name: String, val size: Long, val sha: String)
        val files = (0 until siblings.length()).map { siblings.getJSONObject(it) }.mapNotNull { s ->
            val name = s.optString("rfilename")
            val sha = s.optJSONObject("lfs")?.optString("sha256").orEmpty()
            val size = s.optJSONObject("lfs")?.optLong("size") ?: s.optLong("size")
            if (!name.endsWith(".litertlm") || '/' in name || sha.length != 64 || size <= 0) null else F(name, size, sha)
        }.filter { f -> fileSkip.none { it in f.name.lowercase() } }
        if (files.isEmpty()) return null
        // Prefer files without a GPU-only build, then a "long prompt fix" release, then the smallest.
        val general = files.filter { "gpu" !in it.name.lowercase() }.ifEmpty { files }
        val fixed = general.filter { "long_prompt_fix" in it.name.lowercase() }.ifEmpty { general }
        val file = fixed.minBy { it.size }

        val card = info.optJSONObject("cardData") ?: listed.optJSONObject("cardData") ?: JSONObject()
        val base = card.opt("base_model").let { if (it is JSONArray) it.optString(0) else it?.toString().orEmpty() }
        val org = base.substringBefore('/', "").lowercase()
        val maker = makers[org] ?: base.substringBefore('/', "").ifBlank { "Hugging Face" }
        val licence = card.optString("license", "").let { if (it.isBlank() || it == "other") "See the model page" else it }
        val languages = card.opt("language").let { l ->
            val codes = when (l) { is JSONArray -> (0 until l.length()).map { l.optString(it) }; is String -> listOf(l); else -> emptyList() }
            when {
                codes.isEmpty() -> "Not given"
                codes.size == 1 -> languageNames[codes[0]] ?: codes[0]
                codes.size <= 3 -> codes.joinToString(", ") { languageNames[it] ?: it }
                else -> "${codes.size} languages"
            }
        }
        val repoName = repo.substringAfter('/')
        val size = file.size
        return CatalogModel(
            id = "hf:$repoName",
            task = ModelTask.SUMMARY,
            name = displayName(repoName),
            bestFor = when {
                size < 1_200_000_000L -> "Small and quick; shorter, simpler summaries"
                size < 2_800_000_000L -> "A balance of quality and speed"
                else -> "Larger: better results, but slower and needs more memory"
            },
            languages = languages,
            licence = licence,
            url = "$HF/$repo/resolve/$commit/${enc(file.name)}",
            fileName = "hf-" + "$repoName-${file.name}".replace(Regex("[^A-Za-z0-9._-]"), "_"),
            sizeBytes = size,
            sha256 = file.sha,
            memoryMb = FitRules.estimateMemoryMb(ModelTask.SUMMARY, size),
            quality = 0,
            tested = false,
            maker = maker,
            page = "$HF/$repo",
        )
    }

    private fun displayName(repo: String) = repo
        .removeSuffix("-litert-lm").removeSuffix("-LiteRT").removeSuffix("-litert")
        .replace('-', ' ').replace('_', ' ')
        .replace(Regex("(?i)^gemma"), "Gemma").replace(Regex("(?i)\\bit\\b"), "").trim().replace(Regex(" +"), " ")
        .replaceFirstChar { it.uppercase() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun get(url: String): String = getWithLink(url).first

    private fun getWithLink(url: String): Pair<String, String?> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "Openink")
        try {
            if (c.responseCode !in 200..299) throw IOException("Hugging Face answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() } to c.getHeaderField("Link")
        } finally {
            c.disconnect()
        }
    }

    // ---- Saved copy (models/live.json) --------------------------------------------------------

    fun toJson(models: List<CatalogModel>, fetchedAt: Long): String = JSONObject()
        .put("fetchedAt", fetchedAt)
        .put("models", JSONArray(models.map { m ->
            JSONObject().put("id", m.id).put("name", m.name).put("bestFor", m.bestFor).put("languages", m.languages)
                .put("licence", m.licence).put("url", m.url).put("file", m.fileName).put("size", m.sizeBytes)
                .put("sha256", m.sha256).put("memoryMb", m.memoryMb).put("maker", m.maker).put("page", m.page)
        }))
        .toString(2)

    fun fromJson(text: String): Pair<List<CatalogModel>, Long> {
        val o = JSONObject(text)
        val a = o.optJSONArray("models") ?: JSONArray()
        val models = (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
            CatalogModel(
                id = j.getString("id"), task = ModelTask.SUMMARY, name = j.getString("name"), bestFor = j.optString("bestFor"),
                languages = j.optString("languages"), licence = j.optString("licence"), url = j.getString("url"),
                fileName = j.getString("file"), sizeBytes = j.getLong("size"), sha256 = j.getString("sha256"),
                memoryMb = j.optInt("memoryMb"), quality = 0, tested = false, maker = j.optString("maker"), page = j.optString("page"),
            )
        }
        return models to o.optLong("fetchedAt")
    }
}
