package com.grimengine.core.model

enum class ReadingState { OBSERVED, UNAVAILABLE, NOT_SUPPORTED, REQUESTED }

data class Reading<T>(
    val value: T? = null,
    val state: ReadingState,
    val source: String? = null,
    val reason: String? = null
) {
    val display: String
        get() = when (state) {
            ReadingState.OBSERVED -> value?.toString() ?: "—"
            ReadingState.REQUESTED -> "Requested"
            ReadingState.NOT_SUPPORTED -> "N/A"
            ReadingState.UNAVAILABLE -> "—"
        }
}

data class DeviceSnapshot(
    val fps: Reading<Int>,
    val cpu: Reading<String>,
    val temperature: Reading<String>,
    val sourceLabel: String
)
