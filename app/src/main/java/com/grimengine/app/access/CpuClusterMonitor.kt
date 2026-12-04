package com.grimengine.app.access

/**
 * Parses the fixed-format per-core payload returned by GrimCpuUserService.
 * Utilization is observed from consecutive /proc/stat deltas; the first sample
 * is intentionally a baseline and therefore has no percentage.
 */
class CpuClusterMonitor {
    data class CoreReading(
        val id: Int,
        val utilizationPercent: Int?,
        val frequencyMhz: Int?
    )

    private data class Counters(val total: Long, val idle: Long)
    private var previous: Map<Int, Counters> = emptyMap()
    var lastUpdateStatus: String = "NOT_SAMPLED"
        private set
    var validCoreCount: Int = 0
        private set
    var observedSampleCount: Int = 0
        private set

    @Synchronized
    fun update(payload: String?): List<CoreReading> {
        if (payload.isNullOrBlank()) { lastUpdateStatus = "NO_PAYLOAD"; validCoreCount = 0; observedSampleCount = 0; return emptyList() }
        if (payload.length > 8192) { lastUpdateStatus = "PAYLOAD_TOO_LARGE"; validCoreCount = 0; observedSampleCount = 0; return emptyList() }
        val current = linkedMapOf<Int, Counters>()
        val frequencies = mutableMapOf<Int, Int?>()
        payload.lineSequence().take(32).forEach { line ->
            val parts = line.split('|')
            if (parts.size != 3) return@forEach
            val id = parts[0].removePrefix("cpu").toIntOrNull() ?: return@forEach
            val values = parts[1].split(',').mapNotNull { it.toLongOrNull() }.take(8)
            if (values.size < 4 || values.any { it < 0L }) return@forEach
            val total = values.sum()
            val idle = values[3] + (values.getOrNull(4) ?: 0L)
            current[id] = Counters(total, idle)
            val khz = parts[2].toLongOrNull()
            frequencies[id] = khz?.takeIf { it in 100_000L..8_000_000L }?.div(1000L)?.toInt()
        }
        if (current.isEmpty()) { lastUpdateStatus = "NO_VALID_CPU_LINES"; validCoreCount = 0; observedSampleCount = 0; return emptyList() }
        val result = current.map { (id, counters) ->
            val old = previous[id]
            val totalDelta = old?.let { counters.total - it.total } ?: 0L
            val idleDelta = old?.let { counters.idle - it.idle } ?: 0L
            val load = if (old != null && totalDelta > 0L && idleDelta in 0..totalDelta) {
                (((totalDelta - idleDelta) * 100L) / totalDelta).toInt().coerceIn(0, 100)
            } else null
            CoreReading(id, load, frequencies[id])
        }
        previous = current
        validCoreCount = result.size
        observedSampleCount = if (result.any { it.utilizationPercent != null }) observedSampleCount + 1 else 0
        lastUpdateStatus = if (result.any { it.utilizationPercent != null }) "OBSERVED" else "BASELINE"
        return result
    }
}
