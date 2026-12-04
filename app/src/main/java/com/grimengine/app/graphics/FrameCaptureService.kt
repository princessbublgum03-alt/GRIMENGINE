package com.grimengine.app.graphics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import com.grimengine.app.diagnostics.DiagnosticsLogger
import com.grimengine.app.diagnostics.DiagnosticLevel

/**
 * Consent-gated capture foundation for the frame-processing pipeline.
 * Frames are currently acquired and released only; no interpolation/upscaling is claimed.
 */
class FrameCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var frameCount = 0L
    private var stopping = false
    private var stopLogged = false
    private var startedAtMs = 0L
    private var lastAcceptedFrameMs = 0L
    private val guardHandler = Handler(Looper.getMainLooper())
    private val guardRunnable = object : Runnable {
        override fun run() {
            if (projection == null || stopping) return
            val thermal = getSystemService(PowerManager::class.java)?.currentThermalStatus
                ?: PowerManager.THERMAL_STATUS_CRITICAL
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra("level", -1) ?: -1
            val elapsed = SystemClock.elapsedRealtime() - startedAtMs
            val blocked = thermal >= PowerManager.THERMAL_STATUS_SEVERE || battery in 0..20 || elapsed >= MAX_SESSION_MS
            if (blocked) {
                DiagnosticsLogger.log(DiagnosticLevel.WARN, "FRAME_CAPTURE", "Auto-stopping capture; thermal=$thermal battery=$battery elapsedMs=$elapsed")
                stopCapture()
                stopSelf()
                return
            }
            guardHandler.postDelayed(this, GUARD_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        // MediaProjection grants are single-session on modern Android. Never replace
        // a live projection when the activity accidentally submits a duplicate start.
        if (projection != null || virtualDisplay != null) {
            DiagnosticsLogger.log(DiagnosticLevel.WARN, "FRAME_CAPTURE", "Duplicate capture start ignored; an active projection already exists")
            return START_NOT_STICKY
        }

        val thermal = getSystemService(PowerManager::class.java)?.currentThermalStatus
            ?: PowerManager.THERMAL_STATUS_CRITICAL
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra("level", -1) ?: -1
        if (thermal >= PowerManager.THERMAL_STATUS_SEVERE || battery in 0..20) {
            DiagnosticsLogger.log(DiagnosticLevel.WARN, "FRAME_CAPTURE", "Capture start blocked; thermal=$thermal battery=$battery")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        stopping = false
        stopLogged = false
        frameCount = 0L
        startedAtMs = SystemClock.elapsedRealtime()
        startForeground(NOTIFICATION_ID, notification("Waiting for capture permission"))

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == 0 || resultData == null) {
            DiagnosticsLogger.log(DiagnosticLevel.WARN, "FRAME_CAPTURE", "Projection consent data missing")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        return try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val activeProjection = manager.getMediaProjection(resultCode, resultData)
                ?: error("MediaProjection unavailable")
            projection = activeProjection

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = (metrics.widthPixels / 2).coerceAtLeast(1)
            val height = (metrics.heightPixels / 2).coerceAtLeast(1)
            val density = metrics.densityDpi
            val reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastAcceptedFrameMs < FRAME_INTERVAL_MS) {
                    runCatching { source.acquireLatestImage()?.close() }
                    return@setOnImageAvailableListener
                }
                val image = runCatching { source.acquireLatestImage() }.getOrNull()
                if (image != null) {
                    try {
                        lastAcceptedFrameMs = now
                        frameCount++
                        if (frameCount % 50L == 0L) {
                            DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "FRAME_CAPTURE", "Sampled $frameCount frames at ${image.width}x${image.height}; interpolation backend not attached")
                        }
                    } finally {
                        image.close()
                    }
                }
            }, null)

            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!stopping) {
                        DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "MediaProjection ended; releasing capture resources")
                        stopCapture()
                        stopSelf()
                    }
                }
            }
            projectionCallback = callback
            activeProjection.registerCallback(callback, null)

            virtualDisplay = activeProjection.createVirtualDisplay(
                "GRIMENGINE_FRAME_CAPTURE",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            ) ?: error("VirtualDisplay creation failed")

            guardHandler.postDelayed(guardRunnable, GUARD_INTERVAL_MS)
            DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "Low-power capture started at ${width}x${height}; 10fps cap; max 30s; interpolation inactive")
            updateNotification("Low-power capture active · auto-stop in 30s max")
            START_NOT_STICKY
        } catch (error: Exception) {
            DiagnosticsLogger.log(DiagnosticLevel.ERROR, "FRAME_CAPTURE", "Capture start failed: ${error.javaClass.simpleName}")
            stopCapture()
            stopSelfResult(startId)
            START_NOT_STICKY
        }
    }

    private fun stopCapture() {
        if (stopping) return
        stopping = true
        guardHandler.removeCallbacks(guardRunnable)

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        }
        imageReader = null

        val activeProjection = projection
        projection = null
        projectionCallback?.let { callback ->
            runCatching { activeProjection?.unregisterCallback(callback) }
        }
        projectionCallback = null
        runCatching { activeProjection?.stop() }

        if (!stopLogged) {
            stopLogged = true
            DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "Capture stopped; frames acquired=$frameCount")
        }
        frameCount = 0L
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val channelId = "grimengine_frame_capture"
        val channel = NotificationChannel(channelId, "GRIMENGINE frame capture", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return Notification.Builder(this, channelId).setContentTitle("GRIMENGINE").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    companion object {
        const val ACTION_STOP = "com.grimengine.app.graphics.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val NOTIFICATION_ID = 7401
        private const val MAX_SESSION_MS = 30_000L
        private const val GUARD_INTERVAL_MS = 2_000L
        private const val FRAME_INTERVAL_MS = 100L
    }
}
