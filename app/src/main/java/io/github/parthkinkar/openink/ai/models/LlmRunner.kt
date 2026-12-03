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

    /**
     * Loads [model] and keeps it loaded until the session is closed (one model at a time: a second
     * [open] waits for the first session to close). GPU first, then the CPU.
     */
    suspend fun open(model: File, cacheDir: File): LlmSession {
        lock.lock()
        try {
            return withContext(thread) {
                Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
                cacheDir.mkdirs()
                var lastError: Throwable? = null
                for (gpu in listOf(true, false)) {
                    try {
                        val engine = Engine(
                            EngineConfig(
                                model.path, backend = if (gpu) Backend.GPU() else Backend.CPU(),
                                maxNumTokens = LlmSession.CONTEXT_TOKENS, cacheDir = cacheDir.path,
                            ),
                        ).also { it.initialize() }
                        return@withContext LlmSession(engine, if (gpu) "GPU" else "CPU", thread) { lock.unlock() }
                    } catch (e: Throwable) {
                        if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                        Log.w(TAG, "Loading on the ${if (gpu) "GPU" else "CPU"} failed", e)
                        lastError = e
                    }
                }
                throw IllegalStateException(lastError?.message ?: "The model couldn't be loaded", lastError)
            }
        } catch (e: Throwable) {
            lock.unlock()
            throw e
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

/**
 * A loaded model (from [LlmRunner.open]). Each [generate] starts a fresh conversation, so earlier
 * answers don't fill the model's memory. Close it when done: that unloads the model.
 */
@OptIn(ExperimentalApi::class)
class LlmSession internal constructor(
    private val engine: Engine,
    val backend: String,
    private val thread: kotlinx.coroutines.CoroutineDispatcher,
    private val onClosed: () -> Unit,
) : AutoCloseable, io.github.parthkinkar.openink.ai.TextGenerator {
    /** Set by whoever opened it, e.g. "Qwen3 1.7B, on this tablet". */
    override var label: String = "On this tablet"
    // Prompt and answer share 4,096 tokens: about 2,000 tokens (~7,000 characters) of notes.
    override val maxNotesChars = 7000
    override val readsImages = false
    @Volatile private var closed = false
    /** Held while answering, so closing waits for a cancelled answer to stop first. */
    private val busy = Mutex()

    /** Answers [prompt]; [onText] gets the whole answer so far each time a piece arrives. [image] is ignored (text-only models). */
    override suspend fun generate(prompt: String, maxOutputTokens: Int, image: ByteArray?, onText: (String) -> Unit): String = busy.withLock { withContext(thread) {
        check(!closed) { "The model was closed" }
        val config = ConversationConfig(
            samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.3, seed = 1),
            thinkingConfig = ThinkingConfig(false),
            maxOutputToken = maxOutputTokens,
        )
        engine.createConversation(config).use { conversation ->
            val out = StringBuilder()
            var finished = false
            try {
                conversation.sendMessageAsync(prompt).collect { message ->
                    val piece = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                    if (piece.isNotEmpty()) {
                        out.append(piece)
                        onText(out.toString())
                    }
                }
                finished = true
            } finally {
                if (!finished) runCatching { conversation.cancelProcess() }
            }
            out.toString().trim()
        }
    } }

    /** Unloads the model once any answer in progress has stopped (cancel that first). */
    suspend fun closeWhenIdle() = busy.withLock { withContext(thread) { close() } }

    override fun close() {
        if (closed) return
        closed = true
        try {
            engine.close()
        } finally {
            onClosed()
        }
    }

    companion object {
        /** Prompt + answer must fit in this many tokens (Qwen3 1.7B's files are made for 4,096). */
        const val CONTEXT_TOKENS = 4096
    }
}
