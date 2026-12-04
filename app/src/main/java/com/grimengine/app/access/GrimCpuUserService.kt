package com.grimengine.app.access

import android.os.Process
import java.util.concurrent.TimeUnit

/** Fixed-path Shizuku service: read-only CPU telemetry, bounded Game Mode,
 * and per-package ANGLE selection. No arbitrary commands are accepted. */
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

    override fun getProcessUid(): Int = Process.myUid()

    override fun listGameModes(packageName: String): String {
        validatePackageName(packageName)
        return runCommand(listOf("/system/bin/cmd", "game", "list-modes", packageName))
    }

    override fun setGameMode(packageName: String, mode: Int): String {
        validatePackageName(packageName)
        require(mode in setOf(1, 2, 3)) { "GAME_MODE_NOT_ALLOWED" }
        return runCommand(listOf("/system/bin/cmd", "game", "mode", mode.toString(), packageName))
    }

    @Synchronized
    override fun inspectAngle(packageName: String): String {
        validatePackageName(packageName)
        val packageSetting = readSetting("angle_gl_driver_selection_pkgs")
        val valueSetting = readSetting("angle_gl_driver_selection_values")
        if (packageSetting == null || valueSetting == null) {
            return "ERROR|ANGLE_SETTINGS_READ_FAILED|packages=" +
                settingDiagnostic(packageSetting) + "|values=" + settingDiagnostic(valueSetting)
        }
        val packages = csv(packageSetting)
        val values = csv(valueSetting)
        if (packages.size != values.size) {
            return "ERROR|ANGLE_SETTINGS_MISMATCH|packages_count=" + packages.size +
                "|values_count=" + values.size + "|packages_raw=" + safeField(packageSetting) +
                "|values_raw=" + safeField(valueSetting)
        }
        if (packages.distinct().size != packages.size ||
            packages.any { !PACKAGE_NAME.matches(it) } ||
            values.any { it !in setOf("angle", "native") }) {
            return "ERROR|ANGLE_SETTINGS_INVALID|packages_count=" + packages.size +
                "|values_count=" + values.size + "|packages_raw=" + safeField(packageSetting) +
                "|values_raw=" + safeField(valueSetting)
        }
        val index = packages.indexOf(packageName)
        val driver = if (index >= 0) values[index] else "default"
        val anglePackage = listOf("org.chromium.angle", "com.android.angle").firstOrNull {
            runCommand(listOf("/system/bin/pm", "path", it)).startsWith("0|package:")
        } ?: "NOT_FOUND"
        val global = readSetting("angle_gl_driver_all_angle")
        return "OK|package=" + packageName + "|driver=" + driver +
            "|angle_package=" + anglePackage +
            "|global_all_angle=" + (global ?: "UNREADABLE") +
            "|packages_count=" + packages.size + "|values_count=" + values.size
    }

    @Synchronized
    override fun setAngleDriver(packageName: String, driver: String): String {
        validatePackageName(packageName)
        require(driver == "angle" || driver == "default") { "ANGLE_DRIVER_NOT_ALLOWED" }
        if (driver == "angle") {
            val installed = listOf("org.chromium.angle", "com.android.angle").any {
                runCommand(listOf("/system/bin/pm", "path", it)).startsWith("0|package:")
            }
            if (!installed) return "ERROR|ANGLE_PACKAGE_NOT_FOUND"
        }

        val oldPackages = readSetting("angle_gl_driver_selection_pkgs")
        val oldValues = readSetting("angle_gl_driver_selection_values")
        if (oldPackages == null || oldValues == null) return "ERROR|ANGLE_SETTINGS_READ_FAILED"
        val packages = csv(oldPackages)
        val values = csv(oldValues)
        if (packages.size != values.size) {
            return "ERROR|ANGLE_SETTINGS_MISMATCH|packages_count=" + packages.size +
                "|values_count=" + values.size + "|packages_raw=" + safeField(oldPackages) +
                "|values_raw=" + safeField(oldValues)
        }
        if (packages.distinct().size != packages.size ||
            packages.any { !PACKAGE_NAME.matches(it) } ||
            values.any { it !in setOf("angle", "native") }) {
            return "ERROR|ANGLE_SETTINGS_INVALID|packages_count=" + packages.size +
                "|values_count=" + values.size + "|packages_raw=" + safeField(oldPackages) +
                "|values_raw=" + safeField(oldValues)
        }

        val newPackages = packages.toMutableList()
        val newValues = values.toMutableList()
        val index = newPackages.indexOf(packageName)
        if (index >= 0) {
            if (driver == "default") {
                newPackages.removeAt(index)
                newValues.removeAt(index)
            } else newValues[index] = driver
        } else if (driver == "angle") {
            newPackages.add(packageName)
            newValues.add(driver)
        }

        if (!writeSetting("angle_gl_driver_selection_pkgs", newPackages.joinToString(","))) {
            return "ERROR|ANGLE_PACKAGE_LIST_WRITE_DENIED"
        }
        if (!writeSetting("angle_gl_driver_selection_values", newValues.joinToString(","))) {
            writeSetting("angle_gl_driver_selection_pkgs", oldPackages)
            return "ERROR|ANGLE_DRIVER_LIST_WRITE_DENIED"
        }

        val verifiedPackagesRaw = readSetting("angle_gl_driver_selection_pkgs")
        val verifiedValuesRaw = readSetting("angle_gl_driver_selection_values")
        if (verifiedPackagesRaw == null || verifiedValuesRaw == null) {
            writeSetting("angle_gl_driver_selection_pkgs", oldPackages)
            writeSetting("angle_gl_driver_selection_values", oldValues)
            return "ERROR|ANGLE_VERIFY_READ_FAILED"
        }
        val checkPackages = csv(verifiedPackagesRaw)
        val checkValues = csv(verifiedValuesRaw)
        if (checkPackages.size != checkValues.size) {
            writeSetting("angle_gl_driver_selection_pkgs", oldPackages)
            writeSetting("angle_gl_driver_selection_values", oldValues)
            return "ERROR|ANGLE_VERIFY_MISMATCH"
        }
        val checkIndex = checkPackages.indexOf(packageName)
        val actual = if (checkIndex >= 0) checkValues[checkIndex] else "default"
        if (actual != driver) {
            writeSetting("angle_gl_driver_selection_pkgs", oldPackages)
            writeSetting("angle_gl_driver_selection_values", oldValues)
            return "ERROR|ANGLE_VERIFY_FAILED|actual=" + actual
        }
        return "OK|package=" + packageName + "|driver=" + actual +
            "|verified=true|restart_game_required=true"
    }

    /** null means the command failed; an empty string means the key is absent. */
    private fun readSetting(key: String): String? {
        val result = runCommand(listOf("/system/bin/settings", "get", "global", key))
        if (!result.startsWith("0|")) return null
        val value = result.substringAfter('|').trim()
        return if (value == "null") "" else value
    }

    private fun settingDiagnostic(value: String?): String =
        if (value == null) "READ_FAILED" else safeField(value)

    private fun safeField(value: String): String =
        value.replace('|', '_').replace(',', ';').take(512)

    private fun writeSetting(key: String, value: String): Boolean {
        val args = if (value.isBlank()) listOf("/system/bin/settings", "delete", "global", key)
            else listOf("/system/bin/settings", "put", "global", key, value)
        return runCommand(args).startsWith("0|")
    }

    private fun csv(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun validatePackageName(packageName: String) {
        require(packageName.length in 3..255 && PACKAGE_NAME.matches(packageName)) { "INVALID_PACKAGE_NAME" }
    }

    private fun runCommand(arguments: List<String>): String {
        val process = try {
            ProcessBuilder(arguments).redirectErrorStream(true).start()
        } catch (failure: Exception) {
            return "ERROR|COMMAND_START|" + failure.javaClass.simpleName
        }
        if (!process.waitFor(4, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "ERROR|TIMEOUT"
        }
        val output = runCatching {
            process.inputStream.use { stream ->
                val bytes = ByteArray(4097)
                val count = stream.read(bytes, 0, bytes.size)
                if (count > 4096) "OUTPUT_LIMIT"
                else String(bytes, 0, count.coerceAtLeast(0), Charsets.UTF_8)
            }
        }.getOrDefault("OUTPUT_READ_FAILED").replace('\n', ' ').replace('\r', ' ').take(4096)
        return process.exitValue().toString() + "|" + output
    }

    override fun destroy() { System.exit(0) }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
