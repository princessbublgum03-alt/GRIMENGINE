package com.grimengine.core.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import com.grimengine.core.model.DeviceSnapshot
import com.grimengine.core.model.Reading
import com.grimengine.core.model.ReadingState
import java.util.Locale

interface TelemetryProvider {
    fun snapshot(): DeviceSnapshot
}

/**
 * Reads only public Android platform signals. Values are marked unavailable when
 * the platform does not provide a valid reading; no estimates or synthetic values.
 */
class AndroidTelemetryProvider(private val context: Context) : TelemetryProvider {
    private val cpuTelemetryReader = CpuTelemetryReader()
    private val gpuTelemetryReader = GpuTelemetryReader()
    override fun snapshot(): DeviceSnapshot = snapshot(procStatContent = null)

    fun snapshot(procStatContent: String?): DeviceSnapshot {
        val batteryIntent = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )

        val batteryLevel = batteryIntent?.let { intent ->
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0 && level <= scale) {
                Reading(
                    value = (level * 100) / scale,
                    state = ReadingState.OBSERVED,
                    source = "ACTION_BATTERY_CHANGED"
                )
            } else {
                unavailable<Int>("Battery level not reported")
            }
        } ?: unavailable("Battery broadcast unavailable")

        val batteryTemperature = batteryIntent?.let { intent ->
            val raw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (raw != Int.MIN_VALUE && raw >= 0) {
                Reading(
                    value = String.format(Locale.US, "%.1f °C", raw / 10f),
                    state = ReadingState.OBSERVED,
                    source = "ACTION_BATTERY_CHANGED"
                )
            } else {
                unavailable<String>("Battery temperature not reported")
            }
        } ?: unavailable("Battery broadcast unavailable")

        val refreshRate = runCatching {
            val windowManager = context.getSystemService(WindowManager::class.java)
            val hz = windowManager?.defaultDisplay?.refreshRate
            if (hz != null && hz.isFinite() && hz > 0f) {
                Reading(
                    value = String.format(Locale.US, "%.1f Hz", hz),
                    state = ReadingState.OBSERVED,
                    source = "Display.getRefreshRate"
                )
            } else {
                unavailable<String>("Display refresh rate unavailable")
            }
        }.getOrElse { unavailable("Display refresh rate could not be read") }

        val thermalStatus = readThermalStatus()
        val cpuTelemetry = cpuTelemetryReader.read(procStatContent)
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val deviceName = listOf(manufacturer, model)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android device" }

        return DeviceSnapshot(
            deviceName = deviceName,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            batteryLevel = batteryLevel,
            temperature = batteryTemperature,
            thermalStatus = thermalStatus,
            refreshRate = refreshRate,
            fps = unavailable("No verified per-game frame-rate source connected"),
            cpu = cpuTelemetry.load,
            cpuFrequency = cpuTelemetry.frequency,
            gpuFrequency = gpuTelemetryReader.read(),
            sourceLabel = if (procStatContent != null) "ANDROID PUBLIC APIs + SHIZUKU USER SERVICE" else "ANDROID PUBLIC APIs"
        )
    }

    private fun readThermalStatus(): Reading<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Reading(
                state = ReadingState.NOT_SUPPORTED,
                reason = "Thermal status API requires Android 10 or newer"
            )
        }

        return runCatching {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return@runCatching unavailable<String>("PowerManager unavailable")

            val label = when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "NORMAL"
                PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
                PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
                PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
                PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
                else -> "UNKNOWN"
            }
            Reading(
                value = label,
                state = ReadingState.OBSERVED,
                source = "PowerManager.currentThermalStatus"
            )
        }.getOrElse { unavailable("Thermal status could not be read") }
    }

    private fun <T> unavailable(reason: String) = Reading<T>(
        state = ReadingState.UNAVAILABLE,
        reason = reason
    )
}
