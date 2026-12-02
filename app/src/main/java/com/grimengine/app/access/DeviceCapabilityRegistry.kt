package com.grimengine.app.access

import android.content.Context
import android.os.Build
import com.grimengine.core.model.DeviceSnapshot
import com.grimengine.core.model.ReadingState
import java.io.File

enum class CapabilityStatus {
    AVAILABLE,
    REQUIRES_PRIVILEGE,
    UNAVAILABLE,
    NOT_SUPPORTED,
    NOT_CHECKED
}

enum class AdapterAccess {
    PUBLIC_ANDROID_API,
    APP_UID_READ_ONLY,
    SHIZUKU_READ_ONLY,
    ROOT_READ_ONLY
}

enum class AdapterOperation {
    BATTERY_TELEMETRY,
    THERMAL_STATUS,
    DISPLAY_TELEMETRY,
    CPU_LOAD,
    CPU_FREQUENCY,
    GPU_TELEMETRY,
    FPS_TELEMETRY
}

data class CapabilityEntry(
    val id: String,
    val title: String,
    val status: CapabilityStatus,
    val source: String,
    val detail: String
)

data class AdapterDescriptor(
    val operation: AdapterOperation,
    val access: AdapterAccess,
    val status: CapabilityStatus,
    val source: String,
    val readOnly: Boolean = true
)

data class DeviceCapabilitySnapshot(
    val manufacturer: String,
    val model: String,
    val socModel: String?,
    val apiLevel: Int,
    val entries: List<CapabilityEntry>,
    val adapters: List<AdapterDescriptor>
) {
    val availableCount: Int get() = entries.count { it.status == CapabilityStatus.AVAILABLE }
}

/**
 * Read-only device capability discovery for Stellar's device-aware policy layer.
 *
 * Discovery never runs a shell command and never opens a file for writing.
 * A readable sysfs node is only evidence that a read path exists, not that a
 * particular tuning operation is safe or supported.
 */
class DeviceCapabilityRegistry(
    private val context: Context,
    private val cpuFreqRoot: File = File("/sys/devices/system/cpu/cpufreq"),
    private val procStat: File = File("/proc/stat"),
    private val thermalRoot: File = File("/sys/class/thermal"),
    private val gpuCandidates: List<File> = listOf(
        File("/sys/class/kgsl/kgsl-3d0/gpuclk"),
        File("/sys/devices/platform/gpu/devfreq/gpu/cur_freq")
    )
) {
    fun discover(
        telemetry: DeviceSnapshot,
        root: RootAccessState,
        shizuku: ShizukuAccessState
    ): DeviceCapabilitySnapshot {
        val cpuReadable = procStat.isFile && procStat.canRead()
        val cpuViaShizuku = telemetry.cpu.state == ReadingState.OBSERVED &&
            telemetry.cpu.source?.contains("Shizuku UserService") == true
        val cpuFreqReadable = findReadableCpuFreq()
        val thermalSensorsReadable = findReadableThermalSensor()
        val gpuReadable = gpuCandidates.any { it.isFile && it.canRead() }

        val rootStatus = when (root.status) {
            RootAccessStatus.AVAILABLE -> CapabilityStatus.AVAILABLE
            RootAccessStatus.NOT_CHECKED -> CapabilityStatus.NOT_CHECKED
            RootAccessStatus.UNAVAILABLE -> CapabilityStatus.UNAVAILABLE
            RootAccessStatus.DENIED, RootAccessStatus.TIMEOUT, RootAccessStatus.ERROR ->
                CapabilityStatus.REQUIRES_PRIVILEGE
        }
        val shizukuStatus = when {
            !shizuku.binderConnected -> CapabilityStatus.UNAVAILABLE
            !shizuku.permissionGranted -> CapabilityStatus.REQUIRES_PRIVILEGE
            else -> CapabilityStatus.AVAILABLE
        }

        val entries = listOf(
            CapabilityEntry(
                "battery", "Battery telemetry",
                observedOrUnavailable(telemetry.batteryLevel.state == ReadingState.OBSERVED),
                "Android ACTION_BATTERY_CHANGED",
                telemetry.batteryLevel.source ?: telemetry.batteryLevel.reason.orEmpty()
            ),
            CapabilityEntry(
                "thermal-api", "Android thermal status",
                observedOrUnavailable(telemetry.thermalStatus.state == ReadingState.OBSERVED),
                "PowerManager.currentThermalStatus",
                telemetry.thermalStatus.source ?: telemetry.thermalStatus.reason.orEmpty()
            ),
            CapabilityEntry(
                "thermal-sensors", "Per-zone thermal sensors",
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !thermalRoot.isDirectory) CapabilityStatus.NOT_SUPPORTED
                else if (thermalSensorsReadable) CapabilityStatus.AVAILABLE
                else if (hasThermalZones()) CapabilityStatus.REQUIRES_PRIVILEGE
                else CapabilityStatus.NOT_SUPPORTED,
                "/sys/class/thermal/thermal_zone*/temp",
                if (thermalSensorsReadable) "At least one sensor node is readable; sensor labels and units still require validation"
                else "No readable thermal-zone temperature node for app UID"
            ),
            CapabilityEntry(
                "display", "Display refresh telemetry",
                observedOrUnavailable(telemetry.refreshRate.state == ReadingState.OBSERVED),
                "Android Display.getRefreshRate",
                telemetry.refreshRate.source ?: telemetry.refreshRate.reason.orEmpty()
            ),
            CapabilityEntry(
                "cpu-load", "CPU load counters",
                if (cpuReadable || cpuViaShizuku) CapabilityStatus.AVAILABLE else CapabilityStatus.REQUIRES_PRIVILEGE,
                if (cpuViaShizuku) "Shizuku UserService UID 2000/0 → /proc/stat" else "/proc/stat",
                when {
                    cpuViaShizuku -> "Aggregate CPU counters observed through the fixed-path read-only Shizuku service"
                    cpuReadable -> "Aggregate CPU counters readable by app UID"
                    else -> "App UID cannot read aggregate CPU counters; Shizuku read adapter has not returned a sample"
                }
            ),
            CapabilityEntry(
                "cpu-frequency", "CPUFreq policies",
                if (cpuFreqReadable) CapabilityStatus.AVAILABLE
                else if (hasCpuFreqPolicies()) CapabilityStatus.REQUIRES_PRIVILEGE
                else CapabilityStatus.NOT_SUPPORTED,
                "/sys/devices/system/cpu/cpufreq/policy*",
                if (cpuFreqReadable) "At least one current-frequency node is readable" else "No readable CPUFreq current-frequency node"
            ),
            CapabilityEntry(
                "gpu", "GPU clock telemetry",
                if (gpuReadable) CapabilityStatus.AVAILABLE else CapabilityStatus.NOT_SUPPORTED,
                "Known vendor GPU sysfs candidates",
                if (gpuReadable) "A known GPU clock node is readable; vendor mapping is not yet validated"
                else "Known GPU clock candidates are absent or unreadable; no vendor-specific path is assumed"
            ),
            CapabilityEntry(
                "fps", "Compositor FPS telemetry",
                CapabilityStatus.NOT_CHECKED,
                "SurfaceFlinger frame statistics",
                "Adapter is not implemented; no FPS value is inferred"
            ),
            CapabilityEntry(
                "root", "Root backend identity",
                rootStatus,
                "Explicit user-triggered su -c id",
                root.detail
            ),
            CapabilityEntry(
                "shizuku", "Shizuku backend",
                shizukuStatus,
                "Shizuku Binder + permission + server UID",
                shizuku.message
            )
        )

        val adapters = listOf(
            AdapterDescriptor(AdapterOperation.BATTERY_TELEMETRY, AdapterAccess.PUBLIC_ANDROID_API,
                entries.first { it.id == "battery" }.status, "ACTION_BATTERY_CHANGED"),
            AdapterDescriptor(AdapterOperation.THERMAL_STATUS, AdapterAccess.PUBLIC_ANDROID_API,
                entries.first { it.id == "thermal-api" }.status, "PowerManager thermal status"),
            AdapterDescriptor(AdapterOperation.DISPLAY_TELEMETRY, AdapterAccess.PUBLIC_ANDROID_API,
                entries.first { it.id == "display" }.status, "Display refresh-rate API"),
            AdapterDescriptor(
                AdapterOperation.CPU_LOAD,
                if (cpuViaShizuku) AdapterAccess.SHIZUKU_READ_ONLY else AdapterAccess.APP_UID_READ_ONLY,
                entries.first { it.id == "cpu-load" }.status,
                if (cpuViaShizuku) "Shizuku UserService /proc/stat" else "/proc/stat"
            ),
            AdapterDescriptor(AdapterOperation.CPU_FREQUENCY, AdapterAccess.APP_UID_READ_ONLY,
                entries.first { it.id == "cpu-frequency" }.status, "CPUFreq read-only nodes"),
            AdapterDescriptor(AdapterOperation.GPU_TELEMETRY, AdapterAccess.APP_UID_READ_ONLY,
                entries.first { it.id == "gpu" }.status, "Vendor GPU clock read-only candidates"),
            AdapterDescriptor(AdapterOperation.FPS_TELEMETRY, AdapterAccess.SHIZUKU_READ_ONLY,
                CapabilityStatus.NOT_CHECKED, "SurfaceFlinger UserService adapter not implemented")
        )

        return DeviceCapabilitySnapshot(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.takeIf { it.isNotBlank() } else null,
            apiLevel = Build.VERSION.SDK_INT,
            entries = entries,
            adapters = adapters
        )
    }

    private fun hasCpuFreqPolicies(): Boolean = runCatching {
        cpuFreqRoot.listFiles { file -> file.isDirectory && file.name.startsWith("policy") }
            ?.isNotEmpty() == true
    }.getOrDefault(false)

    private fun hasThermalZones(): Boolean = runCatching {
        thermalRoot.listFiles { file -> file.isDirectory && file.name.startsWith("thermal_zone") }
            ?.isNotEmpty() == true
    }.getOrDefault(false)

    private fun findReadableCpuFreq(): Boolean {
        val dirs = runCatching {
            cpuFreqRoot.listFiles { file -> file.isDirectory && file.name.startsWith("policy") }.orEmpty()
        }.getOrDefault(emptyArray())
        return dirs.any { dir ->
            listOf("scaling_cur_freq", "cpuinfo_cur_freq").any { name ->
                val file = File(dir, name)
                file.isFile && file.canRead()
            }
        }
    }

    private fun findReadableThermalSensor(): Boolean {
        val zones = runCatching {
            thermalRoot.listFiles { file -> file.isDirectory && file.name.startsWith("thermal_zone") }.orEmpty()
        }.getOrDefault(emptyArray())
        return zones.any { zone ->
            val temp = File(zone, "temp")
            temp.isFile && temp.canRead()
        }
    }

    private fun observedOrUnavailable(observed: Boolean) =
        if (observed) CapabilityStatus.AVAILABLE else CapabilityStatus.UNAVAILABLE
}
