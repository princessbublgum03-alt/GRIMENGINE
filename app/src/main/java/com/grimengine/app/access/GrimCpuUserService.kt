package com.grimengine.app.access

import android.os.Process
import java.util.concurrent.TimeUnit

/** Fixed-path Shizuku service: bounded, read-only CPU telemetry only. */
class GrimCpuUserService : IGrimCpuService.Stub() {
    override fun readProcStat(): String {
        val file = java.io.File("/proc/stat")
        require(file.isFile && file.canRead()) { "PROC_STAT_NOT_READABLE" }
        return file.bufferedReader().use { reader ->
            val line = reader.readLine() ?: throw IllegalStateException("PROC_STAT_EMPTY")
            require(line.startsWith("cpu ")) { "PROC_STAT_FORMAT_INVALID" }
            line.take(512)
        }
    }

    override fun readCpuTopology(): String {
        val cpuCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 32)
        val statLines = java.io.File("/proc/stat").useLines { lines ->
            lines.filter { it.matches(Regex("cpu[0-9]+\\s+.*")) }
                .take(cpuCount)
                .toList()
        }
        val result = StringBuilder()
        statLines.forEach { line ->
            if (result.length > 7000) return@forEach
            val cpuName = line.substringBefore(' ')
            val stat = line.substringAfter(' ').trim().split(Regex("\\s+")).take(10).joinToString(",")
            val freqFile = java.io.File("/sys/devices/system/cpu/$cpuName/cpufreq/scaling_cur_freq")
            val frequency = runCatching { if (freqFile.canRead()) freqFile.readText().trim().take(16) else "NA" }.getOrDefault("NA")
            result.append(cpuName).append('|').append(stat).append('|').append(frequency).append('\n')
        }
        return result.toString().take(8192)
    }

    override fun getProcessUid(): Int = Process.myUid()

    override fun destroy() { System.exit(0) }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
