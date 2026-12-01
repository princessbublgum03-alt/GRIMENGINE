package com.grimengine.core.telemetry

import com.grimengine.core.model.DeviceSnapshot
import com.grimengine.core.model.Reading
import com.grimengine.core.model.ReadingState

interface TelemetryProvider {
    fun snapshot(): DeviceSnapshot
}

/** Unavailable measurements stay unavailable until a verified platform source is connected. */
class SafeTelemetryProvider : TelemetryProvider {
    override fun snapshot() = DeviceSnapshot(
        fps = Reading(state = ReadingState.UNAVAILABLE, reason = "No frame-rate source connected"),
        cpu = Reading(state = ReadingState.UNAVAILABLE, reason = "No CPU telemetry source connected"),
        temperature = Reading(state = ReadingState.UNAVAILABLE, reason = "No thermal source connected"),
        sourceLabel = "SAFE TELEMETRY"
    )
}
