package com.grimengine.app.access

import android.os.Process
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shizuku UserService with fixed-path read-only telemetry and a narrowly
 * scoped Android Game Mode adapter. No caller-supplied executable or shell
 * fragment is accepted; package names and mode IDs are strictly validated.
 */
class GrimCpuUserService : IGrimCpuService.Stub() {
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

    private fun validatePackageName(packageName: String) {
        require(packageName.length in 3..255 &&
            PACKAGE_NAME.matches(packageName)) { "INVALID_PACKAGE_NAME" }
    }

    /** Fixed Android Game Mode subcommands; 4-second timeout and 4-KiB output limit. */
    private fun runGameCommand(arguments: List<String>): String {
        val process = try {
            ProcessBuilder(listOf("/system/bin/cmd", "game") + arguments)
                .redirectErrorStream(true)
                .start()
        } catch (error: Exception) {
            return "ERROR|CMD_GAME_UNAVAILABLE|${error.javaClass.simpleName}"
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
        }.getOrDefault("OUTPUT_READ_FAILED")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .take(4096)
        return "${process.exitValue()}|$output"
    }

    override fun destroy() {
        System.exit(0)
    }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
