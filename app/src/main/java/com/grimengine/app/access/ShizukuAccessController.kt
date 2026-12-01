package com.grimengine.app.access

import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import rikka.shizuku.Shizuku

data class ShizukuAccessState(
    val binderConnected: Boolean = false,
    val permissionGranted: Boolean = false,
    val serverUid: Int? = null,
    val message: String = "Shizuku не запущен"
) {
    val serverMode: String
        get() = when (serverUid) {
            0 -> "ROOT"
            2000 -> "ADB / WIRELESS DEBUGGING"
            null -> "UNKNOWN"
            else -> "UID $serverUid"
        }
}

/**
 * Lifecycle-bound Shizuku status and permission controller.
 *
 * It does not execute shell commands or perform system mutations.
 * Permission is requested only after an explicit user action.
 */
class ShizukuAccessController(
    private val onStateChanged: (ShizukuAccessState) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var started = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        publish(ShizukuAccessState(message = "Shizuku сервер остановлен"))
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE) {
                refreshState(
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        "Доступ Shizuku разрешён"
                    } else {
                        "Доступ Shizuku отклонён"
                    }
                )
            }
        }

    fun start() {
        if (started) return
        started = true
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener, mainHandler)
        Shizuku.addBinderDeadListener(binderDeadListener, mainHandler)
        Shizuku.addRequestPermissionResultListener(permissionResultListener, mainHandler)
        refreshState()
    }

    fun stop() {
        if (!started) return
        started = false
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    fun requestPermission() {
        val connected = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!connected) {
            publish(ShizukuAccessState(message = "Сначала запустите Shizuku"))
            return
        }

        val alreadyGranted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (alreadyGranted) {
            refreshState("Доступ Shizuku уже разрешён")
            return
        }

        runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
        }.onFailure {
            refreshState("Не удалось запросить разрешение Shizuku")
        }
    }

    fun refreshState(messageOverride: String? = null) {
        val connected = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!connected) {
            publish(ShizukuAccessState(message = messageOverride ?: "Shizuku не запущен"))
            return
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val uid = if (granted) {
            runCatching { Shizuku.getUid() }.getOrNull()
        } else {
            null
        }

        val message = messageOverride ?: when {
            !granted -> "Сервер найден; требуется разрешение"
            uid == 0 -> "Разрешено; сервер работает с UID 0 (Root)"
            uid == 2000 -> "Разрешено; сервер работает с UID 2000 (ADB)"
            else -> "Разрешение получено"
        }

        publish(
            ShizukuAccessState(
                binderConnected = true,
                permissionGranted = granted,
                serverUid = uid,
                message = message
            )
        )
    }

    private fun publish(state: ShizukuAccessState) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onStateChanged(state)
        } else {
            mainHandler.post { onStateChanged(state) }
        }
    }

    private companion object {
        const val REQUEST_CODE = 4107
    }
}
