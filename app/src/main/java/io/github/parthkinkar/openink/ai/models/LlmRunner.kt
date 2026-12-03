package io.github.parthkinkar.openink.ai.models

import android.os.Debug
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** What one run of a language model measured. */
data class LlmRun(
    val backend: String,
    val loadSeconds: Double,
    val prefillTokensPerSecond: Double,
    val decodeTokensPerSecond: Double,
    /** Memory the app used while the model was loaded (MB). */
    val memoryMb: Int,
    val text: String,
)

/**
 * Runs LiteRT-LM models (`.litertlm`). Only one model is ever loaded (8 GB tablets share memory
 * with Android and the pen), and it's closed again right after use. The GPU is tried first; if the
 * model or the tablet can't use it, the CPU.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalApi::class)
object LlmRunner {
    /** LiteRT-LM version bundled in the app; imported models that need a newer one are refused. */
    const val RUNTIME_VERSION = "0.19.1"

    private val lock = Mutex()
    private val thread = Dispatchers.Default.limitedParallelism(1)

    /** Loads [model], answers [prompt] once, and unloads it. */
    suspend fun run(model: File, cacheDir: File, prompt: String, maxOutputTokens: Int): LlmRun = lock.withLock {
        withContext(thread) {
            Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
            ExperimentalFlags.enableBenchmark = true
            cacheDir.mkdirs()
            var lastError: Throwable? = null
            for (gpu in listOf(true, false)) {
                val started = System.nanoTime()
                val engine = try {
                    Engine(EngineConfig(model.path, backend = if (gpu) Backend.GPU() else Backend.CPU(), cacheDir = cacheDir.path))
                        .also { it.initialize() }
                } catch (e: Throwable) {
                    if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                    Log.w(TAG, "Loading on the ${if (gpu) "GPU" else "CPU"} failed", e)
                    lastError = e
                    continue
                }
                try {
                    val loadSeconds = (System.nanoTime() - started) / 1e9
                    val config = ConversationConfig(
                        samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 1),
                        thinkingConfig = ThinkingConfig(false),
                        maxOutputToken = maxOutputTokens,
                    )
                    engine.createConversation(config).use { conversation ->
                        val reply = conversation.sendMessage(prompt)
                        val text = reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                        val bench = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
                        val memoryMb = (Debug.getPss() / 1024).toInt()
                        return@withContext LlmRun(
                            backend = if (gpu) "GPU" else "CPU",
                            loadSeconds = loadSeconds,
                            prefillTokensPerSecond = bench?.lastPrefillTokensPerSecond ?: 0.0,
                            decodeTokensPerSecond = bench?.lastDecodeTokensPerSecond ?: 0.0,
                            memoryMb = memoryMb,
                            text = text.trim(),
                        )
                    }
                } finally {
                    engine.close()
                }
            }
            throw IllegalStateException(lastError?.message ?: "The model couldn't be loaded", lastError)
        }
    }

    /** Null when LiteRT-LM can read [file]; otherwise why not. */
    fun check(file: File): String? = try {
        ModelInfo.from(file.path).use { info ->
            val needs = runCatching { info.minRuntimeVersion() }.getOrNull().orEmpty()
            if (needs.isNotBlank() && newer(needs, RUNTIME_VERSION)) "This model needs a newer version of Openink (LiteRT-LM $needs)" else null
        }
    } catch (e: Throwable) {
        if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
        Log.w(TAG, "Not a usable model", e)
        "Openink can't read this model file (${e.message ?: e.javaClass.simpleName})"
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private const val TAG = "OpeninkLlm"
}
