package com.grimengine.app.diagnostics

import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticLevel { DEBUG, INFO, WARN, ERROR }

data class DiagnosticEvent(
    val timestamp: Long,
    val level: DiagnosticLevel,
    val component: String,
    val message: String
)

/**
 * Small in-memory diagnostic ring buffer. It deliberately excludes account,
 * location, phone-number, serial-number and other personal identifiers.
 */
object DiagnosticsLogger {
    private const val MAX_EVENTS = 300
    private val events = ArrayDeque<DiagnosticEvent>()

    @Synchronized
    fun log(level: DiagnosticLevel, component: String, message: String) {
        if (events.size >= MAX_EVENTS) events.removeFirst()
        events.addLast(DiagnosticEvent(System.currentTimeMillis(), level, component, message))
    }

    @Synchronized
    fun snapshot(): List<DiagnosticEvent> = events.toList()

    fun createReport(
        appVersion: String,
        telemetry: Map<String, String>,
        access: Map<String, String>,
        capabilities: List<String>,
        adapters: List<String>,
        policy: Map<String, String>
    ): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
        val lines = mutableListOf<String>()
        lines += "GRIMENGINE DIAGNOSTICS"
        lines += "generated_at=${formatter.format(Date())}"
        lines += "app_version=$appVersion"
        lines += "device_manufacturer=${Build.MANUFACTURER}"
        lines += "device_model=${Build.MODEL}"
        lines += "device_product=${Build.PRODUCT}"
        lines += "android_release=${Build.VERSION.RELEASE}"
        lines += "android_sdk=${Build.VERSION.SDK_INT}"
        lines += "build_id=${Build.ID}"
        lines += ""
        lines += "[TELEMETRY]"
        telemetry.forEach { (key, value) -> lines += "$key=$value" }
        lines += ""
        lines += "[ACCESS]"
        access.forEach { (key, value) -> lines += "$key=$value" }
        lines += ""
        lines += "[CAPABILITIES]"
        lines += capabilities
        lines += ""
        lines += "[ADAPTERS]"
        lines += adapters
        lines += ""
        lines += "[POLICY]"
        policy.forEach { (key, value) -> lines += "$key=$value" }
        lines += ""
        lines += "[EVENT_LOG]"
        val formatterLog = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val logEvents = snapshot()
        if (logEvents.isEmpty()) lines += "No events recorded in this app session."
        else logEvents.forEach { event ->
            lines += "${formatterLog.format(Date(event.timestamp))} ${event.level} ${event.component}: ${event.message}"
        }
        lines += ""
        lines += "END OF REPORT"
        lines += "Note: report contains device/build diagnostics, not personal account identifiers."
        return lines.joinToString("\n")
    }
}
