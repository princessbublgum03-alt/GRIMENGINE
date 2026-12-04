package com.grimengine.app

import android.app.ActivityManager
import android.content.Context

enum class MemoryPressureLevel { NORMAL, ELEVATED, HIGH, CRITICAL, UNKNOWN }

data class MemoryPressureSnapshot(
    val level: MemoryPressureLevel,
    val availableBytes: Long,
    val thresholdBytes: Long,
    val lowMemory: Boolean
) {
    fun summary(): String {
        if (level == MemoryPressureLevel.UNKNOWN) return "MEMORY PRESSURE UNKNOWN"
        val availableMb = availableBytes / (1024L * 1024L)
        val thresholdMb = thresholdBytes / (1024L * 1024L)
        return "PRESSURE ${level.name} · AVAILABLE ${availableMb} MB · ANDROID LOW-MEMORY THRESHOLD ${thresholdMb} MB"
    }
}

/**
 * Read-only memory pressure classification based on Android's own
 * ActivityManager.MemoryInfo threshold, not device-specific fixed RAM tiers.
 */
object MemoryPressureMonitor {
    fun inspect(context: Context): MemoryPressureSnapshot {
        val manager = context.getSystemService(ActivityManager::class.java)
            ?: return MemoryPressureSnapshot(MemoryPressureLevel.UNKNOWN, 0L, 0L, false)
        val info = ActivityManager.MemoryInfo()
        return runCatching {
            manager.getMemoryInfo(info)
            val level = when {
                info.lowMemory -> MemoryPressureLevel.CRITICAL
                info.threshold <= 0L -> MemoryPressureLevel.UNKNOWN
                info.availMem <= info.threshold -> MemoryPressureLevel.HIGH
                info.availMem <= info.threshold * 2L -> MemoryPressureLevel.ELEVATED
                else -> MemoryPressureLevel.NORMAL
            }
            MemoryPressureSnapshot(level, info.availMem, info.threshold, info.lowMemory)
        }.getOrElse {
            MemoryPressureSnapshot(MemoryPressureLevel.UNKNOWN, 0L, 0L, false)
        }
    }
}
