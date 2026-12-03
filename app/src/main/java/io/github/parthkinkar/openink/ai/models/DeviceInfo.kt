package io.github.parthkinkar.openink.ai.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/** What the tablet has, read from the device (never hard-coded): shown on the AI models page. */
data class DeviceInfo(
    val chip: String,
    val totalRamBytes: Long,
    val freeRamBytes: Long,
    val freeStorageBytes: Long,
    val android: String,
) {
    companion object {
        fun read(context: Context, modelsDir: File): DeviceInfo {
            val am = context.getSystemService(ActivityManager::class.java)
            val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val chip = if (Build.VERSION.SDK_INT >= 31) {
                listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" ")
            } else ""
            modelsDir.mkdirs()
            return DeviceInfo(
                chip = chip.ifEmpty { Build.HARDWARE },
                totalRamBytes = mem.totalMem,
                freeRamBytes = mem.availMem,
                freeStorageBytes = modelsDir.usableSpace,
                android = "Android ${Build.VERSION.RELEASE}",
            )
        }
    }
}

/** How well a model suits this tablet, from its memory need and the free storage. */
enum class Fit(val label: String) {
    RECOMMENDED("Recommended"),
    WORKS("Works"),
    SLOW("May be slow"),
    NO_MEMORY("Not enough memory"),
    NO_STORAGE("Not enough storage"),
}

object FitRules {
    /** Room left on the tablet after a download, so Android and the notes have space. */
    const val STORAGE_RESERVE = 1_000_000_000L

    /**
     * Android, the app and other apps need most of the memory, so a model may use at most 40% of
     * the total to run comfortably; up to 60% it runs but other apps get closed and it may stutter.
     */
    fun memoryFit(memoryMb: Int, device: DeviceInfo): Fit {
        val share = memoryMb * 1_048_576.0 / device.totalRamBytes
        return when {
            share <= 0.40 -> Fit.WORKS
            share <= 0.60 -> Fit.SLOW
            else -> Fit.NO_MEMORY
        }
    }

    /** [downloaded]: the file is already on the tablet, so storage no longer matters. */
    fun fit(memoryMb: Int, sizeBytes: Long, downloaded: Boolean, device: DeviceInfo): Fit {
        val memory = memoryFit(memoryMb, device)
        if (memory == Fit.NO_MEMORY) return memory
        if (!downloaded && device.freeStorageBytes < sizeBytes + STORAGE_RESERVE) return Fit.NO_STORAGE
        return memory
    }

    /** The best catalogue model of [task] that runs comfortably here, or null. */
    fun recommended(task: ModelTask, device: DeviceInfo): CatalogModel? =
        ModelCatalog.forTask(task).filter { memoryFit(it.memoryMb, device) == Fit.WORKS }.maxByOrNull { it.quality }

    /** Imported models: we don't know their need, so estimate it from the file size. */
    fun estimateMemoryMb(task: ModelTask, sizeBytes: Long): Int = when (task) {
        ModelTask.SUMMARY -> (sizeBytes / 1_048_576 * 0.8).toInt() + 400
        ModelTask.SPEECH -> (sizeBytes / 1_048_576 * 1.5).toInt() + 100
    }
}
