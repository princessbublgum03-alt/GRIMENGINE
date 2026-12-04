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
import android.os.Build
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
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var frameCount = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification("Waiting for capture permission"))
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == 0 || resultData == null) {
            DiagnosticsLogger.log(DiagnosticLevel.WARN, "FRAME_CAPTURE", "Projection consent data missing")
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val density = metrics.densityDpi
            imageReader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 3)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "MediaProjection stopped by system or user")
                    stopCapture()
                    stopSelf()
                }
            }, null)
            imageReader?.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage()
                if (image != null) {
                    frameCount++
                    if (frameCount % 120L == 0L) {
                        DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "FRAME_CAPTURE", "Captured $frameCount frames at undefinedxundefined; processing backend not attached")
                    }
                    image.close()
                }
            }, null)
            virtualDisplay = projection?.createVirtualDisplay(
                "GRIMENGINE_FRAME_CAPTURE",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                null
            )
            DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "Capture started at ${width}x${height}; frame interpolation is not active")
            updateNotification("Screen capture active · interpolation backend pending")
            START_NOT_STICKY
        } catch (error: Exception) {
            DiagnosticsLogger.log(DiagnosticLevel.ERROR, "FRAME_CAPTURE", "Capture start failed: ${error.javaClass.simpleName}")
            stopCapture()
            stopSelf()
            START_NOT_STICKY
        }
    }

    private fun stopCapture() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        DiagnosticsLogger.log(DiagnosticLevel.INFO, "FRAME_CAPTURE", "Capture stopped; frames acquired=$frameCount")
        frameCount = 0L
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }

    private fun notification(text: String): Notification {
        val channelId = "grimengine_frame_capture"
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "GRIMENGINE frame capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId).setContentTitle("GRIMENGINE").setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("GRIMENGINE").setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        }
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
