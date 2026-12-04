package com.grimengine.core.telemetry

import com.grimengine.core.model.Reading
import com.grimengine.core.model.ReadingState
import java.io.File
import java.util.Locale

/**
 * Conservative read-only GPU frequency discovery through the Linux devfreq class.
 * A node is accepted only when its advertised device name identifies GPU/Mali/3D
 * and its current frequency is a plausible value expressed in Hz.
 */
class GpuTelemetryReader(
    private val devfreqRoot: File = File("/sys/class/devfreq")
) {
    fun read(): Reading<String> {
        val devices = runCatching {
            devfreqRoot.listFiles()?.filter { it.isDirectory }.orEmpty()
        }.getOrDefault(emptyList())

        val gpuDevices = devices.mapNotNull { directory ->
            val name = runCatching { File(directory, "name").readText().trim() }.getOrNull()
                ?: directory.name
            val normalized = name.lowercase(Locale.ROOT)
            if (listOf("gpu", "mali", "3d").none { normalized.contains(it) }) return@mapNotNull null
            val frequency = runCatching {
                File(directory, "cur_freq").readText().trim().toLongOrNull()
            }.getOrNull()?.takeIf { it in MIN_VALID_HZ..MAX_VALID_HZ } ?: return@mapNotNull null
            name to frequency
        }

        if (gpuDevices.isEmpty()) {
            return Reading(
                state = ReadingState.UNAVAILABLE,
                reason = "No readable GPU-named devfreq cur_freq node with a valid Hz value"
            )
        }

        val frequencies = gpuDevices.map { it.second }
        val min = frequencies.minOrNull() ?: return Reading(
            state = ReadingState.UNAVAILABLE,
            reason = "GPU devfreq frequency unavailable"
        )
        val max = frequencies.maxOrNull() ?: min
        val value = if (min == max) {
            String.format(Locale.US, "%.0f MHz", min / 1_000_000.0)
        } else {
            String.format(Locale.US, "%.0f–%.0f MHz", min / 1_000_000.0, max / 1_000_000.0)
        }
        val names = gpuDevices.map { it.first }.distinct().joinToString(", ").take(80)
        return Reading(
            value = value,
            state = ReadingState.OBSERVED,
            source = "Linux devfreq GPU cur_freq (Hz, read-only; $names)"
        )
    }

    private companion object {
        const val MIN_VALID_HZ = 100_000_000L
        const val MAX_VALID_HZ = 3_000_000_000L
    }
}
