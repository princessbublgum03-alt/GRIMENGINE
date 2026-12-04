package com.grimengine.app.access

import android.os.Process
import java.util.concurrent.TimeUnit

/** Fixed-path Shizuku service: read-only aggregate CPU telemetry only. */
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

    override fun destroy() { System.exit(0) }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
