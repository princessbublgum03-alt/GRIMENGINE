package com.grimengine.app.access

/**
 * Read-only adaptive policy inspired by cluster-aware scheduling concepts.
 * It recommends an operating intent; it never writes clocks, governors,
 * affinities, priorities, or thermal controls.
 */
class AdaptiveCpuPolicy {
    enum class State { IDLE_EFFICIENT, BALANCED, HIGH_DEMAND, THERMAL_LIMITED, POWER_SAVER, MEMORY_PRESSURE, LIMITED_DATA }

    data class Decision(val state: State, val title: String, val detail: String)

    private var stableState = State.BALANCED
    private var candidateState = State.BALANCED
    private var candidateSamples = 0

    @Synchronized
    fun evaluate(
        cores: List<CpuClusterMonitor.CoreReading>,
        thermalStatus: String?,
        thermalObserved: Boolean,
        batterySaver: Boolean,
        memoryPressure: String?
    ): Decision {
        val thermal = thermalStatus?.uppercase()
        if (thermalObserved && thermal in setOf("SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")) {
            return Decision(State.THERMAL_LIMITED, "THERMAL HEADROOM REDUCED",
                "Android reports $thermal. Keep system thermal management in control; GRIMENGINE does not force clocks or stop the game.")
        }
        if (batterySaver) {
            return Decision(State.POWER_SAVER, "POWER-SAVER AWARE",
                "Android Battery Saver is active. No high-performance request is made; normal system scheduling remains in control.")
        }
        if (memoryPressure == "CRITICAL" || memoryPressure == "HIGH") {
            return Decision(State.MEMORY_PRESSURE, "MEMORY PRESSURE",
                "Android reports $memoryPressure memory pressure. GRIMENGINE reduces its own background work; it does not clear RAM or kill processes.")
        }
        if (!thermalObserved || cores.isEmpty() || cores.none { it.utilizationPercent != null }) {
            return Decision(State.LIMITED_DATA, "ADAPTIVE INPUTS INCOMPLETE",
                "Waiting for observed per-core CPU and thermal telemetry. No load or clock state is guessed.")
        }

        val loads = cores.mapNotNull { it.utilizationPercent }
        val average = loads.average()
        val peak = loads.maxOrNull() ?: 0
        val desired = when {
            average < 22.0 && peak < 45 -> State.IDLE_EFFICIENT
            average >= 62.0 || peak >= 82 -> State.HIGH_DEMAND
            else -> State.BALANCED
        }
        if (desired == candidateState) candidateSamples++ else {
            candidateState = desired
            candidateSamples = 1
        }
        if (candidateSamples >= 3) stableState = candidateState

        return when (stableState) {
            State.IDLE_EFFICIENT -> Decision(stableState, "LOW-LOAD EFFICIENCY",
                "Per-core load is low (avg ${average.toInt()}%, peak $peak%). Let Android scale clocks down naturally; no minimum frequency is forced.")
            State.HIGH_DEMAND -> Decision(stableState, "HIGH CPU DEMAND",
                "Per-core load is elevated (avg ${average.toInt()}%, peak $peak%). Do not artificially cap CPU demand while thermal management is coping.")
            else -> Decision(State.BALANCED, "BALANCED CPU DEMAND",
                "Per-core load is moderate (avg ${average.toInt()}%, peak $peak%). Keep default scheduler and dynamic frequency scaling.")
        }
    }
}
