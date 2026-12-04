package com.grimengine.app.access

import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import rikka.shizuku.Shizuku
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Binds a non-daemon Shizuku UserService only after the user has granted Shizuku
 * permission. The service exposes only fixed /proc/stat read access.
 */
class ShizukuCpuStatsClient(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var remote: IGrimCpuService? = null
    @Volatile private var bindRequested = false
    @Volatile var lastReadStatus: String = "NOT_READ_YET"
        private set

    private val args = Shizuku.UserServiceArgs(
        ComponentName(appContext, GrimCpuUserService::class.java)
    )
        .daemon(false)
        .processNameSuffix("grim-cpu")
        .tag("grimengine-cpu-readonly")
        .version(4)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service?.let { IGrimCpuService.Stub.asInterface(it) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // A temporary disconnect may be followed by Android reconnecting
            // this same binding; readProcStat() performs a bounded rebind if it
            // is still disconnected at the next poll.
            remote = null
        }

        override fun onBindingDied(name: ComponentName?) {
            remote = null
            synchronized(this@ShizukuCpuStatsClient) {
                runCatching { Shizuku.unbindUserService(args, this, true) }
                bindRequested = false
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            remote = null
            synchronized(this@ShizukuCpuStatsClient) {
                runCatching { Shizuku.unbindUserService(args, this, true) }
                bindRequested = false
            }
        }
    }

    @Synchronized
    fun bind() {
        if (bindRequested || !runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return
        if (runCatching { Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED }.getOrDefault(true)) return
        try {
            Shizuku.bindUserService(args, connection)
            bindRequested = true
        } catch (_: Throwable) {
            remote = null
            bindRequested = false
        }
    }

    @Synchronized
    fun unbind() {
        if (!bindRequested) return
        try {
            Shizuku.unbindUserService(args, connection, true)
        } catch (_: Throwable) {
            // Binder may already be dead; local state is still cleared.
        } finally {
            remote = null
            bindRequested = false
        }
    }

    suspend fun readProcStat(): String? = withContext(Dispatchers.IO) {
        val service = remote
        if (service == null) {
            lastReadStatus = "SERVICE_NOT_CONNECTED"
            reconnect()
            return@withContext null
        }
        try {
            val uid = service.getProcessUid()
            if (uid != 2000 && uid != 0) {
                lastReadStatus = "UNTRUSTED_SERVICE_UID:$uid"
                return@withContext null
            }
            val sample = service.readProcStat()
            if (sample.startsWith("cpu ") && sample.length <= 512) {
                lastReadStatus = "OK"
                sample
            } else {
                lastReadStatus = "INVALID_PROC_STAT_RESPONSE"
                null
            }
        } catch (error: RemoteException) {
            lastReadStatus = "REMOTE_EXCEPTION:" + error.javaClass.simpleName
            reconnect()
            null
        } catch (error: RuntimeException) {
            lastReadStatus = "SERVICE_EXCEPTION:" + error.javaClass.simpleName
            reconnect()
            null
        }
    }

    suspend fun listGameModes(packageName: String): String? = withContext(Dispatchers.IO) {
        val service = remote ?: return@withContext null
        try {
            val uid = service.getProcessUid()
            if (uid != 2000 && uid != 0) return@withContext "ERROR|UNTRUSTED_SERVICE_UID"
            service.listGameModes(packageName).take(4096)
        } catch (_: RemoteException) {
            remote = null
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    suspend fun setGameMode(packageName: String, mode: Int): String? = withContext(Dispatchers.IO) {
        if (mode !in setOf(1, 2, 3)) return@withContext "ERROR|MODE_NOT_ALLOWED"
        val service = remote ?: return@withContext null
        try {
            val uid = service.getProcessUid()
            if (uid != 2000 && uid != 0) return@withContext "ERROR|UNTRUSTED_SERVICE_UID"
            service.setGameMode(packageName, mode).take(4096)
        } catch (_: RemoteException) {
            remote = null
            null
        } catch (_: RuntimeException) {
            null
        }
    }


    suspend fun inspectAngle(packageName: String): String? = withContext(Dispatchers.IO) {
        val service = remote ?: return@withContext null
        try {
            val uid = service.getProcessUid()
            if (uid != 2000 && uid != 0) return@withContext "ERROR|UNTRUSTED_SERVICE_UID"
            service.inspectAngle(packageName).take(4096)
        } catch (_: RemoteException) {
            remote = null
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    suspend fun setAngleDriver(packageName: String, driver: String): String? = withContext(Dispatchers.IO) {
        if (driver != "angle" && driver != "default") return@withContext "ERROR|DRIVER_NOT_ALLOWED"
        val service = remote ?: return@withContext null
        try {
            val uid = service.getProcessUid()
            if (uid != 2000 && uid != 0) return@withContext "ERROR|UNTRUSTED_SERVICE_UID"
            service.setAngleDriver(packageName, driver).take(4096)
        } catch (_: RemoteException) {
            remote = null
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    @Synchronized
    private fun reconnect() {
        if (bindRequested) {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
        remote = null
        bindRequested = false
        bind()
    }

    fun isConnected(): Boolean =
        runCatching { remote?.asBinder()?.pingBinder() == true }.getOrDefault(false)
}
