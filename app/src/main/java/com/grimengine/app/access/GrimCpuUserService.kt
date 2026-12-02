package com.grimengine.app.access

import android.os.Process
import com.grimengine.app.access.IGrimCpuService
import java.io.File

/**
 * Shizuku UserService exposing one bounded, fixed-path, read-only CPU counter call.
 * No caller-supplied path, command, shell, or write operation is accepted.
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

    override fun destroy() {
        System.exit(0)
    }
}
