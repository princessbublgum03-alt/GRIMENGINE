package com.grimengine.core.telemetry

import com.grimengine.core.model.Reading
import com.grimengine.core.model.ReadingState
import java.io.File
import java.util.Locale

/**
 * Conservative, read-only CPU telemetry.
 *
 * Utilization is calculated from two /proc/stat samples. Frequency is read only
 * from standard CPUFreq sysfs attributes when the device exposes them to this UID.
 * No privileged command, sysfs write, or guessed value is used.
 */
class CpuTelemetryReader(
    private val procStatFile: File = File("/proc/stat"),
    private val cpuFreqRoot: File = File("/sys/devices/system/cpu/cpufreq"),
    private val cpu0FreqRoot: File = File("/sys/devices/system/cpu/cpu0/cpufreq")
) {
    private var previousCounters: CpuCounters? = null

    @Synchronized
    fun read(procStatContent: String? = null): CpuTelemetry {
        val statText = procStatContent ?: runCatching { procStatFile.readText() }.getOrNull()
        val current = statText
            ?.lineSequence()
            ?.firstOrNull { it.startsWith("cpu ") }
            ?.let { parseAggregateCpuLine(it) }

        val load = when {
            current == null -> unavailable("Aggregate /proc/stat CPU counters unavailable")
            previousCounters == null -> {
                previousCounters = current
                unavailable("Waiting for a second CPU sample")
            }
            else -> {
                val previous = previousCounters
                previousCounters = current
                val percent = if (previous == null) null else calculateUsagePercent(previous, current)
                if (percent == null) unavailable("CPU counters did not advance consistently")
                else Reading(
                    value = String.format(Locale.US, "%.0f%%", percent),
                    state = ReadingState.OBSERVED,
                    source = if (procStatContent != null) "Shizuku UserService /proc/stat (read-only)" else "/proc/stat aggregate CPU counters"
                )
            }
        }

        return CpuTelemetry(load = load, frequency = readFrequency())
    }

    private fun readFrequency(): Reading<String> {
        val policyDirs = runCatching {
            cpuFreqRoot.listFiles { file -> file.isDirectory && file.name.startsWith("policy") }
                ?.sortedBy { it.name }
                .orEmpty()
        }.getOrDefault(emptyList())

        val roots = if (policyDirs.isNotEmpty()) policyDirs else listOf(cpu0FreqRoot)
        val readings = roots.mapNotNull { root ->
            readKHz(root.resolve("scaling_cur_freq"))
                ?: readKHz(root.resolve("cpuinfo_cur_freq"))
        }.distinct()

        if (readings.isEmpty()) {
            return unavailable("CPUFreq current-frequency nodes are absent or unreadable")
        }

        val min = readings.minOrNull() ?: return unavailable("CPU frequency unavailable")
        val max = readings.maxOrNull() ?: min
        val label = if (min == max) {
            String.format(Locale.US, "%.0f MHz", min / 1000.0)
        } else {
            String.format(Locale.US, "%.0f–%.0f MHz", min / 1000.0, max / 1000.0)
        }
        return Reading(
            value = label,
            state = ReadingState.OBSERVED,
            source = "CPUFreq scaling_cur_freq / cpuinfo_cur_freq (read-only)"
        )
    }

    private fun readKHz(file: File): Long? = runCatching {
        file.readText().trim().toLongOrNull()?.takeIf { it in MIN_VALID_KHZ..MAX_VALID_KHZ }
    }.getOrNull()

    companion object {
        private const val MIN_VALID_KHZ = 100_000L
        private const val MAX_VALID_KHZ = 10_000_000L

        fun parseAggregateCpuLine(line: String): CpuCounters? {
            val fields = line.trim().split(Regex("\\s+"))
            if (fields.firstOrNull() != "cpu" || fields.size < 5) return null
            val values = fields.drop(1).take(8).map { it.toLongOrNull() ?: return null }
            if (values.any { it < 0L }) return null
            val idle = values[3] + (values.getOrNull(4) ?: 0L)
            val total = values.sum()
            if (total <= 0L || idle > total) return null
            return CpuCounters(total = total, idle = idle)
        }

        fun calculateUsagePercent(previous: CpuCounters, current: CpuCounters): Double? {
            val totalDelta = current.total - previous.total
            val idleDelta = current.idle - previous.idle
            if (totalDelta <= 0L || idleDelta < 0L || idleDelta > totalDelta) return null
            return ((totalDelta - idleDelta).toDouble() / totalDelta.toDouble() * 100.0)
                .coerceIn(0.0, 100.0)
        }

        private fun unavailable(reason: String) = Reading<String>(
            state = ReadingState.UNAVAILABLE,
            reason = reason
        )
    }

    private fun unavailable(reason: String) = Reading<String>(
        state = ReadingState.UNAVAILABLE,
        reason = reason
    )
}

data class CpuCounters(val total: Long, val idle: Long)

data class CpuTelemetry(
    val load: Reading<String>,
    val frequency: Reading<String>
)
