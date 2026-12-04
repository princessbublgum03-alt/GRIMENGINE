package com.grimengine.app.access

import android.os.Process
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shizuku UserService with fixed telemetry, bounded Game Mode commands,
 * and package-scoped CPU affinity. No arbitrary command, PID, path or mask
 * is accepted from the application process.
 */
class GrimCpuUserService : IGrimCpuService.Stub() {
    private val affinityBaselines = mutableMapOf<String, MutableMap<Int, String>>()

    override fun readProcStat(): String {
        val file = File("/proc/stat")
        require(file.isFile && file.canRead()) { "PROC_STAT_NOT_READABLE" }
        return file.bufferedReader().use { reader ->
            val firstLine = reader.readLine() ?: throw IllegalStateException("PROC_STAT_EMPTY")
            require(firstLine.startsWith("cpu ")) { "PROC_STAT_FORMAT_INVALID" }
            firstLine.take(512)
        }
    }

    override fun getProcessUid(): Int = Process.myUid()
    override fun listGameModes(packageName: String): String {
        validatePackageName(packageName)
        return runGameCommand(listOf("list-modes", packageName))
    }
    override fun setGameMode(packageName: String, mode: Int): String {
        validatePackageName(packageName)
        require(mode in setOf(1, 2, 3)) { "GAME_MODE_NOT_ALLOWED" }
        return runGameCommand(listOf("mode", mode.toString(), packageName))
    }

    @Synchronized
    override fun applyAllCoreAffinity(packageName: String): String {
        validatePackageName(packageName)
        val taskset = File("/system/bin/taskset")
        if (!taskset.canExecute()) return "ERROR|TASKSET_UNAVAILABLE"
        val mask = readOnlineCpuMask() ?: return "ERROR|CPU_TOPOLOGY_UNAVAILABLE"
        val tids = findPackageThreads(packageName)
        if (tids.isEmpty()) return "ERROR|GAME_PROCESS_NOT_VISIBLE_OR_NOT_RUNNING"

        val baseline = linkedMapOf<Int, String>()
        for (tid in tids) {
            val result = runTaskset(taskset, listOf("-p", tid.toString()))
            val original = parseAffinityMask(result)
                ?: return "ERROR|CANNOT_READ_BASELINE|tid=" + tid + "|" + result.take(160)
            baseline[tid] = original
        }

        val changed = mutableListOf<Int>()
        for (tid in tids) {
            val result = runTaskset(taskset, listOf("-p", mask, tid.toString()))
            if (!result.startsWith("0|") || parseAffinityMask(result) != mask) {
                for (done in changed.asReversed()) {
                    runTaskset(taskset, listOf("-p", baseline.getValue(done), done.toString()))
                }
                return "ERROR|AFFINITY_DENIED_OR_VERIFY_FAILED|tid=" + tid + "|" + result.take(160)
            }
            changed += tid
        }
        affinityBaselines[packageName] = baseline
        return "OK|package=" + packageName + "|threads=" + changed.size + "|online_mask=" + mask + "|verified=true"
    }

    @Synchronized
    override fun restoreCpuAffinity(packageName: String): String {
        validatePackageName(packageName)
        val taskset = File("/system/bin/taskset")
        if (!taskset.canExecute()) return "ERROR|TASKSET_UNAVAILABLE"
        val baseline = affinityBaselines[packageName] ?: return "ERROR|NO_CAPTURED_BASELINE"
        var restored = 0
        val failures = mutableListOf<Int>()
        for ((tid, mask) in baseline) {
            if (!File("/proc/" + tid).exists()) continue
            val result = runTaskset(taskset, listOf("-p", mask, tid.toString()))
            if (result.startsWith("0|") && parseAffinityMask(result) == mask) restored++ else failures += tid
        }
        if (failures.isEmpty()) {
            affinityBaselines.remove(packageName)
            return "OK|restored=" + restored + "|verified=true"
        }
        return "ERROR|RESTORE_INCOMPLETE|restored=" + restored + "|failed_tids=" + failures.take(12).joinToString(",")
    }

    private fun findPackageThreads(packageName: String): List<Int> =
        File("/proc").listFiles()?.asSequence()
            ?.filter { it.isDirectory && it.name.all { ch -> ch.isDigit() } }
            ?.filter { process ->
                val cmdline = runCatching {
                    File(process, "cmdline").inputStream().use { input ->
                        val bytes = ByteArray(512)
                        val count = input.read(bytes)
                        if (count <= 0) "" else String(bytes, 0, count, Charsets.UTF_8).substringBefore('\u0000')
                    }
                }.getOrDefault("")
                cmdline == packageName || cmdline.startsWith(packageName + ":")
            }
            ?.flatMap { process ->
                File(process, "task").listFiles()?.asSequence()?.mapNotNull { it.name.toIntOrNull() }
                    ?: emptySequence()
            }
            ?.distinct()?.take(512)?.toList().orEmpty()

    private fun readOnlineCpuMask(): String? {
        val text = runCatching { File("/sys/devices/system/cpu/online").readText().trim() }.getOrNull() ?: return null
        val cpus = mutableSetOf<Int>()
        for (part in text.split(',')) {
            val bounds = part.split('-')
            val first = bounds.firstOrNull()?.toIntOrNull() ?: return null
            val last = bounds.getOrNull(1)?.toIntOrNull() ?: first
            if (last < first || last >= 64) return null
            for (cpu in first..last) cpus += cpu
        }
        if (cpus.isEmpty()) return null
        var mask = 0L
        cpus.forEach { mask = mask or (1L shl it) }
        return java.lang.Long.toHexString(mask)
    }

    private fun runTaskset(taskset: File, arguments: List<String>): String {
        val process = try {
            ProcessBuilder(listOf(taskset.absolutePath) + arguments).redirectErrorStream(true).start()
        } catch (error: Exception) {
            return "ERROR|TASKSET_START|" + error.javaClass.simpleName
        }
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "ERROR|TASKSET_TIMEOUT"
        }
        val output = runCatching {
            process.inputStream.bufferedReader().use { it.readText().take(1024) }
        }.getOrDefault("OUTPUT_READ_FAILED").replace('\n', ' ').replace('\r', ' ')
        return process.exitValue().toString() + "|" + output
    }

    private fun parseAffinityMask(result: String): String? {
        if (!result.startsWith("0|")) return null
        val match = Regex("affinity mask:\\s*([0-9a-fA-F]+)").find(result) ?: return null
        return match.groupValues[1].lowercase().trimStart('0').ifEmpty { "0" }
    }

    private fun validatePackageName(packageName: String) {
        require(packageName.length in 3..255 && PACKAGE_NAME.matches(packageName)) { "INVALID_PACKAGE_NAME" }
    }

    private fun runGameCommand(arguments: List<String>): String {
        val process = try {
            ProcessBuilder(listOf("/system/bin/cmd", "game") + arguments).redirectErrorStream(true).start()
        } catch (error: Exception) {
            return "ERROR|CMD_GAME_UNAVAILABLE|" + error.javaClass.simpleName
        }
        if (!process.waitFor(4, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "ERROR|TIMEOUT"
        }
        val output = runCatching {
            process.inputStream.use { stream ->
                val bytes = ByteArray(4097)
                val count = stream.read(bytes, 0, bytes.size)
                if (count > 4096) "OUTPUT_LIMIT" else String(bytes, 0, count.coerceAtLeast(0), Charsets.UTF_8)
            }
        }.getOrDefault("OUTPUT_READ_FAILED").replace('\n', ' ').replace('\r', ' ').take(4096)
        return process.exitValue().toString() + "|" + output
    }

    override fun destroy() { System.exit(0) }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
