package com.grimengine.app.graphics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build

data class GraphicsCapabilities(
    val manufacturer: String,
    val model: String,
    val soc: String,
    val androidApi: Int,
    val glesRequirement: String,
    val glVendor: String,
    val glRenderer: String,
    val glVersion: String,
    val glExtensionsCount: Int,
    val vulkanHardwareLevel: String,
    val vulkanHardwareVersion: String,
    val patchStatus: String
) {
    fun summary(): String = buildString {
        appendLine("DEVICE: $manufacturer $model · API $androidApi")
        appendLine("SOC: $soc")
        appendLine("OPENGL ES REQUIREMENT: $glesRequirement")
        appendLine("GL RUNTIME VENDOR: $glVendor")
        appendLine("GL RUNTIME RENDERER: $glRenderer")
        appendLine("GL RUNTIME VERSION: $glVersion")
        appendLine("GL EXTENSIONS ENUMERATED: $glExtensionsCount")
        appendLine("VULKAN FEATURE: $vulkanHardwareLevel")
        appendLine("VULKAN FEATURE VERSION: $vulkanHardwareVersion")
        append("COMPATIBILITY PATCHES: $patchStatus")
    }
}

object GraphicsCapabilityProbe {
    fun inspect(context: Context): GraphicsCapabilities {
        val manager = context.getSystemService(ActivityManager::class.java)
        val requestedGl = manager?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
        val glesRequirement = if (requestedGl == 0) "NOT DECLARED" else "${(requestedGl shr 16) and 0xffff}.${requestedGl and 0xffff}"
        val features = context.packageManager.systemAvailableFeatures
        val vulkanLevel = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version
        val vulkanVersion = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }?.version
        val runtime = inspectOpenGlRuntime()
        return GraphicsCapabilities(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            soc = if (Build.VERSION.SDK_INT >= 31) listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { "NOT REPORTED" } else "NOT EXPOSED BY THIS ANDROID API",
            androidApi = Build.VERSION.SDK_INT,
            glesRequirement = glesRequirement,
            glVendor = runtime[0],
            glRenderer = runtime[1],
            glVersion = runtime[2],
            glExtensionsCount = runtime[3].toIntOrNull() ?: 0,
            vulkanHardwareLevel = vulkanLevel?.toString() ?: "NOT DECLARED BY FIRMWARE",
            vulkanHardwareVersion = vulkanVersion?.toString() ?: "NOT DECLARED",
            patchStatus = "NO VERIFIED DEVICE-SPECIFIC PATCH MATCHED"
        )
    }

    private fun inspectOpenGlRuntime(): List<String> {
        var display = EGL14.EGL_NO_DISPLAY
        var surface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return unavailable()
            val versions = IntArray(2)
            if (!EGL14.eglInitialize(display, versions, 0, versions, 1)) return unavailable()
            val configAttrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 4,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0) || count[0] == 0) return unavailable()
            val config = configs[0] ?: return unavailable()
            val surfaceAttrs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, config, surfaceAttrs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return unavailable()
            val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
            if (context == EGL14.EGL_NO_CONTEXT || !EGL14.eglMakeCurrent(display, surface, surface, context)) return unavailable()
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty()
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
            val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
            return listOf(vendor, renderer, version, extensions.split(' ').count { it.isNotBlank() }.toString())
        } catch (_: Throwable) {
            return unavailable()
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun unavailable() = listOf("UNAVAILABLE", "UNAVAILABLE", "UNAVAILABLE", "0")
}
