package com.grimengine.app.graphics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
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

        stopping = false
        stopLogged = false
        frameCount = 0L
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
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val density = metrics.densityDpi

            val reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                val image = runCatching { source.acquireLatestImage() }.getOrNull()
                if (image != null) {
                    try {
                        frameCount++
                        if (frameCount % 120L == 0L) {
                            DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "FRAME_CAPTURE", "Captured $frameCount frames at ${image.width}x${image.height}; processing backend not attached")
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

            DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "Capture started at ${width}x${height}; frame interpolation is not active")
            updateNotification("Screen capture active · interpolation backend pending")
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
    }
}
