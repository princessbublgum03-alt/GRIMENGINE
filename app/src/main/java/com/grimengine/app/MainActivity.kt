package com.grimengine.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.app.Activity
import android.app.ActivityManager
import android.graphics.Bitmap
import android.os.Bundle
import android.os.PowerManager
import android.os.Environment
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.grimengine.app.graphics.FrameCaptureService
import com.grimengine.app.graphics.GraphicsCapabilityProbe
import com.grimengine.app.access.CapabilityStatus
import com.grimengine.app.access.DeviceCapabilityRegistry
import com.grimengine.app.access.ShizukuAccessController
import com.grimengine.app.access.ShizukuAccessState
import com.grimengine.app.access.ShizukuCpuStatsClient
import com.grimengine.app.access.CpuClusterMonitor
import com.grimengine.app.access.AdaptiveCpuPolicy
import com.grimengine.app.diagnostics.DiagnosticsLogger
import com.grimengine.app.diagnostics.DiagnosticLevel
import com.grimengine.core.model.DeviceSnapshot
import com.grimengine.core.telemetry.AndroidTelemetryProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private data class InstalledGame(val label: String, val packageName: String, val icon: Bitmap, val isGame: Boolean, val isSystem: Boolean)

private fun loadInstalledGames(context: Context): List<InstalledGame> {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcherIntent, 0)
        .mapNotNull { resolve ->
            val app = resolve.activityInfo?.applicationInfo ?: return@mapNotNull null
            val isGame = (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
                app.category == ApplicationInfo.CATEGORY_GAME
            if (app.packageName == context.packageName) return@mapNotNull null
            runCatching {
                InstalledGame(
                    label = resolve.loadLabel(pm).toString().ifBlank { app.packageName },
                    packageName = app.packageName,
                    isGame = isGame,
                    isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    icon = resolve.loadIcon(pm).let { drawable ->
                        val size = 96
                        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(bitmap)
                        drawable.setBounds(0, 0, size, size)
                        drawable.draw(canvas)
                        bitmap
                    }
                )
            }.getOrNull()
        }
        .distinctBy { it.packageName }
        .sortedWith(compareByDescending<InstalledGame> { it.isGame }.thenBy { it.label.lowercase() })
}

private val Bg = Color(0xFF111211)
private val Panel = Color(0xFF1A1C1A)
private val Line = Color(0xFF343834)
private val Primary = Color(0xFFE7E8E3)
private val Muted = Color(0xFF9A9F98)
private val Red = Color(0xFF9B4548)
private val Brass = Color(0xFFB39A6A)

class MainActivity : ComponentActivity() {
    private val shizukuState = mutableStateOf(ShizukuAccessState())
    private val uiVisible = mutableStateOf(false)
    private lateinit var shizukuAccessController: ShizukuAccessController
    private lateinit var shizukuCpuStatsClient: ShizukuCpuStatsClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticsLogger.log(DiagnosticLevel.INFO, "APP", "MainActivity created")
        val telemetry = AndroidTelemetryProvider(applicationContext)
        val capabilityRegistry = DeviceCapabilityRegistry(applicationContext)
        shizukuCpuStatsClient = ShizukuCpuStatsClient(applicationContext)
        shizukuAccessController = ShizukuAccessController {
            shizukuState.value = it
            if (it.permissionGranted) shizukuCpuStatsClient.bind() else shizukuCpuStatsClient.unbind()
            DiagnosticsLogger.log(DiagnosticLevel.INFO, "SHIZUKU", "binderConnected=${it.binderConnected}, permissionGranted=${it.permissionGranted}, serverUid=${it.serverUid}, message=${it.message}")
        }
        setContent {
            var snapshot by remember { mutableStateOf(telemetry.snapshot()) }
            val cpuClusterMonitor = remember { CpuClusterMonitor() }
            val adaptiveCpuPolicy = remember { AdaptiveCpuPolicy() }
            var adaptivePolicyTitle by remember { mutableStateOf("ADAPTIVE POLICY · WAITING") }
            var adaptivePolicyDetail by remember { mutableStateOf("Waiting for observed per-core telemetry.") }
            var cpuClusterSummary by remember { mutableStateOf("PER-CORE CPU TELEMETRY · WAITING FOR SHIZUKU") }
            var cpuCoreSampleCount by remember { mutableIntStateOf(0) }
            var adaptiveInputStatus by remember { mutableStateOf("WAITING_FOR_FIRST_SAMPLE") }
            var adaptiveEnabled by remember { mutableStateOf(true) }
            val gameScope = rememberCoroutineScope()
            var batterySaverEnabled by remember { mutableStateOf(getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) }
            var memorySummary by remember { mutableStateOf("CHECKING MEMORY · READ ONLY") }
            var memoryPressureSummary by remember { mutableStateOf("MEMORY PRESSURE · UNKNOWN") }
            var storageSummary by remember { mutableStateOf("CHECKING STORAGE · READ ONLY") }
            LaunchedEffect(uiVisible.value) {
                if (!uiVisible.value) return@LaunchedEffect
                var lastStorageCheckMs = 0L
                storageSummary = withContext(Dispatchers.IO) { readStorageSummary(applicationContext) }
                memorySummary = withContext(Dispatchers.IO) { readMemorySummary(applicationContext) }
                memoryPressureSummary = withContext(Dispatchers.IO) { MemoryPressureMonitor.inspect(applicationContext).summary() }
                lastStorageCheckMs = System.currentTimeMillis()
                while (true) {
                    delay(5_000)
                    val privilegedCpuSample = shizukuCpuStatsClient.readProcStat()
                    val topologyPayload = shizukuCpuStatsClient.readCpuTopology()
                    val coreReadings = cpuClusterMonitor.update(topologyPayload)
                    cpuCoreSampleCount = cpuClusterMonitor.observedSampleCount
                    if (topologyPayload == null) {
                        DiagnosticsLogger.log(DiagnosticLevel.WARN, "CPU_TOPOLOGY", "Topology read failed; reason=" + shizukuCpuStatsClient.lastTopologyReadStatus + ", binderConnected=" + shizukuCpuStatsClient.isConnected())
                    } else {
                        DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "CPU_TOPOLOGY", "Topology payload accepted; cores=" + cpuClusterMonitor.validCoreCount + ", sampleState=" + cpuClusterMonitor.lastUpdateStatus)
                    }
                    cpuClusterSummary = if (coreReadings.isEmpty()) "PER-CORE CPU TELEMETRY UNAVAILABLE" else coreReadings.take(12).joinToString("   ") { core ->
                        "CPU${core.id} ${core.utilizationPercent?.let { "$it%" } ?: "BASELINE"} · ${core.frequencyMhz?.let { "${it}MHz" } ?: "FREQ N/A"}"
                    }
                    snapshot = telemetry.snapshot(privilegedCpuSample)
                    if (privilegedCpuSample != null) {
                        DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "SHIZUKU_CPU", "Read aggregate CPU counters via UserService; serviceConnected=${shizukuCpuStatsClient.isConnected()}")
                    } else {
                        DiagnosticsLogger.log(DiagnosticLevel.WARN, "SHIZUKU_CPU", "CPU sample unavailable; reason=${shizukuCpuStatsClient.lastReadStatus}, serviceConnected=${shizukuCpuStatsClient.isConnected()}")
                    }
                    DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "TELEMETRY", "battery=${snapshot.batteryLevel.display}[${snapshot.batteryLevel.state}], thermal=${snapshot.thermalStatus.display}[${snapshot.thermalStatus.state}], refresh=${snapshot.refreshRate.display}[${snapshot.refreshRate.state}], cpu=${snapshot.cpu.display}[${snapshot.cpu.state}], cpuFreq=${snapshot.cpuFrequency.display}[${snapshot.cpuFrequency.state}]")
                    batterySaverEnabled = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                    memorySummary = withContext(Dispatchers.IO) { readMemorySummary(applicationContext) }
                    val memoryPressure = withContext(Dispatchers.IO) { MemoryPressureMonitor.inspect(applicationContext) }
                    memoryPressureSummary = memoryPressure.summary()
                    adaptiveInputStatus = when {
                        snapshot.thermalStatus.state.name != "OBSERVED" -> "THERMAL_INPUT_UNVERIFIED"
                        cpuClusterMonitor.lastUpdateStatus == "NO_PAYLOAD" -> "CPU_TOPOLOGY_UNAVAILABLE:" + shizukuCpuStatsClient.lastTopologyReadStatus
                        cpuClusterMonitor.lastUpdateStatus == "BASELINE" -> "WAITING_FOR_SECOND_CPU_SAMPLE"
                        cpuClusterMonitor.lastUpdateStatus == "OBSERVED" -> "CPU_AND_THERMAL_INPUTS_OBSERVED"
                        else -> "CPU_TOPOLOGY_INVALID:" + cpuClusterMonitor.lastUpdateStatus
                    }
                    if (adaptiveEnabled) {
                        val policyDecision = adaptiveCpuPolicy.evaluate(
                            cores = coreReadings,
                            thermalStatus = snapshot.thermalStatus.value,
                            thermalObserved = snapshot.thermalStatus.state.name == "OBSERVED",
                            batterySaver = batterySaverEnabled,
                            memoryPressure = memoryPressure.level.name
                        )
                        adaptivePolicyTitle = policyDecision.title
                        adaptivePolicyDetail = policyDecision.detail
                    } else {
                        adaptivePolicyTitle = "ADAPTIVE CONTROL OFF"
                        adaptivePolicyDetail = "Telemetry remains visible; adaptive policy evaluation is paused."
                    }
                    if (System.currentTimeMillis() - lastStorageCheckMs >= 60_000L) {
                        storageSummary = withContext(Dispatchers.IO) { readStorageSummary(applicationContext) }
                        lastStorageCheckMs = System.currentTimeMillis()
                    }
                }
            }
            MaterialTheme(colorScheme = darkColorScheme(
                background = Bg, surface = Panel, primary = Red,
                onBackground = Primary, onSurface = Primary
            )) {
                Dashboard(
                    data = snapshot,
                    capabilityRegistry = capabilityRegistry,
                    adaptiveEnabled = adaptiveEnabled,
                    adaptivePolicyTitle = adaptivePolicyTitle,
                    adaptivePolicyDetail = adaptivePolicyDetail,
                    onAdaptiveToggle = { adaptiveEnabled = !adaptiveEnabled },
                    shizuku = shizukuState.value,
                    batterySaverEnabled = batterySaverEnabled,
                    memorySummary = memorySummary,
                    memoryPressureSummary = memoryPressureSummary,
                    storageSummary = storageSummary,
                    cpuClusterSummary = cpuClusterSummary,
                    cpuTopologyStatus = shizukuCpuStatsClient.lastTopologyReadStatus,
                    cpuCoreSampleStatus = cpuClusterMonitor.lastUpdateStatus,
                    cpuCoreCount = cpuClusterMonitor.validCoreCount,
                    cpuCoreSampleCount = cpuCoreSampleCount,
                    adaptiveInputStatus = adaptiveInputStatus,
                    onStopBackgroundApp = { packageName ->
                        runCatching { getSystemService(ActivityManager::class.java)?.killBackgroundProcesses(packageName) }
                            .onSuccess { DiagnosticsLogger.log(DiagnosticLevel.INFO, "GAME_SESSION", "Requested background-process stop for $packageName") }
                            .onFailure { DiagnosticsLogger.log(DiagnosticLevel.WARN, "GAME_SESSION", "Background-process stop failed for $packageName: ${it.javaClass.simpleName}") }
                    },
                    onRequestShizukuAccess = { shizukuAccessController.requestPermission() },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        uiVisible.value = true
        shizukuAccessController.start()
    }

    override fun onStop() {
        uiVisible.value = false
        shizukuCpuStatsClient.unbind()
        shizukuAccessController.stop()
        super.onStop()
    }
}

@Composable
private fun Dashboard(
    data: DeviceSnapshot,
    capabilityRegistry: DeviceCapabilityRegistry,
    shizuku: ShizukuAccessState,
    adaptiveEnabled: Boolean,
    adaptivePolicyTitle: String,
    adaptivePolicyDetail: String,
    onAdaptiveToggle: () -> Unit,
    batterySaverEnabled: Boolean,
    memorySummary: String,
    memoryPressureSummary: String,
    storageSummary: String,
    cpuClusterSummary: String,
    cpuTopologyStatus: String,
    cpuCoreSampleStatus: String,
    cpuCoreCount: Int,
    cpuCoreSampleCount: Int,
    adaptiveInputStatus: String,
    onStopBackgroundApp: (String) -> Unit,
    onRequestShizukuAccess: () -> Unit,
) {
    val context = LocalContext.current
    val gameScope = rememberCoroutineScope()
    var captureStatus by remember { mutableStateOf("IDLE · CONSENT REQUIRED") }
    var graphicsSummary by remember { mutableStateOf("PROBING GRAPHICS RUNTIME · READ ONLY") }
    LaunchedEffect(context) {
        graphicsSummary = withContext(Dispatchers.IO) { runCatching { GraphicsCapabilityProbe.inspect(context).summary() }.getOrElse { "GRAPHICS PROBE UNAVAILABLE · ${it.javaClass.simpleName}" } }
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, FrameCaptureService::class.java).apply {
                putExtra(FrameCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(FrameCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            runCatching { context.startForegroundService(serviceIntent) }
                .onSuccess { captureStatus = "SCREEN CAPTURE ACTIVE · FRAMEGEN PENDING" }
                .onFailure { captureStatus = "CAPTURE START FAILED · ${it.javaClass.simpleName}" }
        } else {
            captureStatus = "CAPTURE CANCELLED · NO SCREEN ACCESS"
        }
    }
    var diagnosticsCopied by remember { mutableStateOf(false) }
    var gamePackage by remember { mutableStateOf("") }
    var installedGames by remember { mutableStateOf<List<InstalledGame>>(emptyList()) }
    var gamePickerExpanded by remember { mutableStateOf(false) }
    var gameSearch by remember { mutableStateOf("") }
    var gameLaunchStatus by remember { mutableStateOf("") }
    var gamesLoading by remember { mutableStateOf(true) }
    LaunchedEffect(context) {
        gamesLoading = true
        installedGames = withContext(Dispatchers.IO) { loadInstalledGames(context) }
        gamesLoading = false
    }
    val thermalStatus = data.thermalStatus.value?.uppercase() ?: "UNKNOWN"
    val adaptiveDecision = if (adaptiveEnabled) adaptivePolicyTitle to adaptivePolicyDetail else "ADAPTIVE CONTROL OFF" to "Telemetry continues while the dashboard is visible; adaptive policy evaluation is paused."
    val accessModeLabel = "SHIZUKU"
    val capabilities = remember(data, shizuku) {
        capabilityRegistry.discover(data, shizuku)
    }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GRIMENGINE", color = Primary, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                    Text("ANDROID PERFORMANCE CONSOLE", color = Muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("BUILD 0.1.0", color = Brass, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Text("LIVE / READ-ONLY", color = Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                }
            }

            Section("01", "DEVICE")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(data.deviceName, color = Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(data.androidVersion, color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }

            Section("02", "LIVE TELEMETRY")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("BATTERY", data.batteryLevel.display + if (data.batteryLevel.state.name == "OBSERVED") "%" else "", Modifier.weight(1f))
                Metric("BATTERY TEMP", data.temperature.display, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("THERMAL STATUS", data.thermalStatus.display, Modifier.weight(1f))
                Metric("DISPLAY RATE", data.refreshRate.display, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("GAME FPS", data.fps.display, Modifier.weight(1f))
                Metric("CPU LOAD", data.cpu.display, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("CPU FREQUENCY", data.cpuFrequency.display, Modifier.weight(1f))
                Metric("GPU FREQUENCY", data.gpuFrequency.display, Modifier.weight(1f))
            }
            Text("GPU frequency is shown only when a GPU/Mali device advertises a valid current-frequency value through Linux devfreq. No vendor path or estimated clock is used.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            Text("CPU load is calculated from consecutive /proc/stat samples. Shizuku provides fixed-path telemetry and bounded per-game controls. CPU frequency is read from CPUFreq nodes; game FPS still requires a verified compositor source.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(4.dp)).border(1.dp, Line, RoundedCornerShape(4.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("CPU CORE / CLUSTER TELEMETRY", color = Brass, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                Text(cpuClusterSummary, color = Primary, fontSize = 9.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace)
                Text("Per-core utilization comes from /proc/stat deltas. Frequencies are shown only for readable scaling_cur_freq nodes; cluster grouping is not guessed.", color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
            }

            Section("03", "ACCESS")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SHIZUKU BACKEND", color = Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (shizuku.binderConnected) "SERVER ONLINE" else "SERVER OFFLINE",
                    color = if (shizuku.binderConnected) Brass else Muted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(shizuku.message, color = Muted, fontSize = 11.sp, lineHeight = 17.sp)
                if (shizuku.permissionGranted) {
                    Text("SERVER IDENTITY: ${shizuku.serverMode}", color = Brass, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                Tag("SHIZUKU ONLY", shizuku.permissionGranted)
                Button(
                    onClick = onRequestShizukuAccess,
                    enabled = shizuku.binderConnected && !shizuku.permissionGranted,
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                ) {
                    Text(
                        when {
                            shizuku.permissionGranted -> "ACCESS GRANTED"
                            shizuku.binderConnected -> "REQUEST SHIZUKU ACCESS"
                            else -> "START SHIZUKU FIRST"
                        },
                        fontSize = 10.sp,
                        letterSpacing = .5.sp
                    )
                }
                Text(
                    "Shizuku UserService exposes fixed-path read-only CPU telemetry only. No arbitrary shell command is accepted.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )

            }

            Section("04", "ADAPTIVE CONTROL")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("AUTOMATIC TELEMETRY-BASED CONTROL", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (adaptiveEnabled) "MONITORING ENABLED" else "DISABLED", color = if (adaptiveEnabled) Brass else Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    }
                    Button(onClick = onAdaptiveToggle, colors = ButtonDefaults.buttonColors(containerColor = if (adaptiveEnabled) Red else Panel, contentColor = Primary)) { Text(if (adaptiveEnabled) "ON" else "OFF", fontSize = 10.sp) }
                }
                Text(adaptiveDecision.first, color = Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(adaptiveDecision.second, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                Text("Inputs: per-core CPU utilization, Android thermal status, battery-saver state and memory pressure. Missing telemetry is treated as unknown, never as a safe value.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                Text("Supervision and safety decisions only. No CPU/GPU clocks, governors, affinity or Android Game Mode are changed.", color = Brass, fontSize = 9.sp, lineHeight = 14.sp)
            }

            Section("05", "STELLAR DEVICE CAPABILITIES")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "${capabilities.manufacturer} ${capabilities.model} · ${capabilities.socModel ?: "SoC UNKNOWN"} · API ${capabilities.apiLevel}",
                    color = Primary, fontSize = 10.sp, fontFamily = FontFamily.Monospace
                )
                Text(
                    "${capabilities.availableCount} / ${capabilities.entries.size} CAPABILITIES AVAILABLE · ${capabilities.adapters.size} ADAPTERS REGISTERED",
                    color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace
                )
                capabilities.entries.forEach { entry ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(entry.title, color = Primary, fontSize = 10.sp)
                            Text(entry.detail, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
                        }
                        Text(
                            entry.status.name.replace('_', ' '),
                            color = when (entry.status) {
                                CapabilityStatus.AVAILABLE -> Brass
                                CapabilityStatus.REQUIRES_PRIVILEGE -> Red
                                else -> Muted
                            },
                            fontSize = 8.sp, fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Text(
                    "Discovery is read-only. A readable node does not imply a safe or supported tuning operation.",
                    color = Muted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }

            Section("06", "GAME SELECTION")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("SELECT INSTALLED GAME", color = Muted, fontSize = 9.sp)
                OutlinedTextField(value = gameSearch, onValueChange = { gameSearch = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search installed games", color = Muted) }, textStyle = androidx.compose.ui.text.TextStyle(color = Primary, fontSize = 11.sp))
                val filteredGames = installedGames.filter { gameSearch.isBlank() || it.label.contains(gameSearch, ignoreCase = true) || it.packageName.contains(gameSearch, ignoreCase = true) }
                Box {
                    Button(onClick = { gamePickerExpanded = true }, enabled = !gamesLoading && filteredGames.isNotEmpty(), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)) {
                        val selected = installedGames.firstOrNull { it.packageName == gamePackage }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (selected != null) { Image(selected.icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp)); Spacer(Modifier.width(10.dp)) }
                            Column(Modifier.weight(1f)) { Text(selected?.label ?: if (gamePackage.isBlank()) "CHOOSE A GAME" else gamePackage, fontSize = 11.sp); if (selected != null) Text(selected.packageName, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace) }
                            Text("▼", color = Brass, fontSize = 11.sp)
                        }
                    }
                    DropdownMenu(expanded = gamePickerExpanded, onDismissRequest = { gamePickerExpanded = false }, modifier = Modifier.fillMaxWidth(.88f).heightIn(max = 360.dp).background(Panel)) {
                        filteredGames.forEach { game -> DropdownMenuItem(text = { Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(game.icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(34.dp)); Spacer(Modifier.width(10.dp))
                            Column { Text(game.label, color = Primary, fontSize = 11.sp); Text(game.packageName, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace); Text(if (game.isGame) "ANDROID GAME" else "LAUNCHABLE APP", color = Brass, fontSize = 7.sp, fontFamily = FontFamily.Monospace) }
                        } }, onClick = { gamePackage = game.packageName; gamePickerExpanded = false }) }
                    }
                }
                if (gamesLoading) Text("SCANNING INSTALLED GAMES...", color = Muted, fontSize = 9.sp) else Text("${installedGames.size} LAUNCHABLE APPS FOUND", color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                Button(onClick = {
                    val launchIntent = runCatching { context.packageManager.getLaunchIntentForPackage(gamePackage) }.getOrNull()
                    if (launchIntent == null) gameLaunchStatus = "NO LAUNCHER ACTIVITY FOR THIS PACKAGE" else runCatching { context.startActivity(launchIntent) }.onSuccess { gameLaunchStatus = "LAUNCH REQUEST SENT: $gamePackage" }.onFailure { gameLaunchStatus = "LAUNCH FAILED: ${it.javaClass.simpleName}" }
                }, enabled = gamePackage.isNotBlank() && installedGames.any { it.packageName == gamePackage }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)) { Text("LAUNCH SELECTED GAME", fontSize = 10.sp, letterSpacing = .5.sp) }
                if (gameLaunchStatus.isNotBlank()) Text(gameLaunchStatus, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(gamePackage.ifBlank { "PACKAGE NOT SELECTED" }, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    TextButton(onClick = { gameScope.launch { gamesLoading = true; installedGames = withContext(Dispatchers.IO) { loadInstalledGames(context) }; gamesLoading = false } }, enabled = !gamesLoading) { Text("REFRESH LIST", fontSize = 8.sp, color = Brass) }
                }
            }

            Section("07", "GAME SESSION / MEMORY")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("MEMORY STATUS", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(memorySummary, color = Brass, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("ANDROID MEMORY PRESSURE", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(memoryPressureSummary, color = Brass, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Uses ActivityManager.MemoryInfo and Android's own low-memory threshold. This is observation only: no RAM clearing, swap writes or process killing is performed automatically.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                Text("FLASH STORAGE CARE", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(storageSummary, color = Brass, fontSize = 10.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
                Text("LOW-WRITE POLICY: diagnostics stay in a bounded in-memory ring buffer; no periodic log files, cache churn, defragmentation or forced TRIM. Android manages flash translation, garbage collection and discard operations.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                Text("BACKGROUND APP CONTROL", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text("Choose a non-system app below to request Android to kill its background process. This is not force-stop; foreground apps, system apps and the selected game are excluded. Android may restart background apps.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                installedGames.filter { !it.isSystem && it.packageName != gamePackage }.take(8).forEach { app ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(app.label, color = Primary, fontSize = 10.sp)
                            Text(app.packageName, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                        }
                        TextButton(onClick = { onStopBackgroundApp(app.packageName) }) { Text("STOP BACKGROUND", color = Brass, fontSize = 8.sp) }
                    }
                }
                Text("RAM is reported, not artificially cleared. Android reclaims cached memory automatically; repeated killing can increase battery use and reload times.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
            }

            Section("08", "GRAPHICS API SUPPORT")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("VULKAN / OPENGL CAPABILITIES", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(graphicsSummary, color = Brass, fontSize = 10.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace)
                Text(
                    "Read-only hardware/API capability report. GRIMENGINE does not force a renderer, inject graphics patches, or change global system properties. The active renderer is selected by each game and firmware.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
                Text(
                    "Adaptive render resolution cannot be imposed on arbitrary third-party games from a normal Android app. It requires a game-side SDK/plugin or official per-game intervention support.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
            }

            Section("09", "FRAME GENERATION")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("LOSSLESS-SCALING-STYLE CAPTURE PIPELINE", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(captureStatus, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text("Battery-conscious validation only: half-resolution capture, a 10 fps sampling cap and a 30-second hard session limit. Capture is refused or stopped at SEVERE thermal status or battery at/below 20%. Vulkan interpolation, upscaling and overlay presentation are not implemented; no FPS multiplier is advertised.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                Button(onClick = {
                    val manager = context.getSystemService(android.media.projection.MediaProjectionManager::class.java)
                    if (manager != null) projectionLauncher.launch(manager.createScreenCaptureIntent())
                    else captureStatus = "MEDIA PROJECTION UNAVAILABLE"
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)) {
                    Text("RUN 30S LOW-POWER CAPTURE TEST", fontSize = 10.sp)
                }
                Button(onClick = {
                    context.startService(Intent(context, FrameCaptureService::class.java).setAction(FrameCaptureService.ACTION_STOP))
                    captureStatus = "STOP REQUESTED"
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)) {
                    Text("STOP CAPTURE", fontSize = 10.sp)
                }
            }

            Section("10", "CONTROL MODULES")
            Module("Adaptive session rules", "Telemetry-driven safety decisions", "IN PROGRESS")
            Module("Performance HUD", "Verified session metrics", "PLANNED")
            Module("System diagnostics", "Device and capability report", "PLANNED")
            Module("Tuning engine", "Preview, apply and verify", "LOCKED")

            Section("11", "DIAGNOSTICS")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "Скопируй полный отчёт и отправь его сюда. Внутри — данные устройства, состояния датчиков, Shizuku, возможности адаптеров, адаптивное решение и журнал последних событий.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Button(
                    onClick = {
                        val report = DiagnosticsLogger.createReport(
                            appVersion = "0.1.0",
                            telemetry = linkedMapOf(
                                "device_name" to data.deviceName,
                                "android_version" to data.androidVersion,
                                "battery" to "${data.batteryLevel.value} | ${data.batteryLevel.state} | source=${data.batteryLevel.source} | reason=${data.batteryLevel.reason}",
                                "battery_temperature" to "${data.temperature.value} | ${data.temperature.state} | source=${data.temperature.source} | reason=${data.temperature.reason}",
                                "thermal_status" to "${data.thermalStatus.value} | ${data.thermalStatus.state} | source=${data.thermalStatus.source} | reason=${data.thermalStatus.reason}",
                                "display_refresh_rate" to "${data.refreshRate.value} | ${data.refreshRate.state} | source=${data.refreshRate.source} | reason=${data.refreshRate.reason}",
                                "fps" to "${data.fps.value} | ${data.fps.state} | source=${data.fps.source} | reason=${data.fps.reason}",
                                "cpu_load" to "${data.cpu.value} | ${data.cpu.state} | source=${data.cpu.source} | reason=${data.cpu.reason}",
                                "cpu_frequency" to "${data.cpuFrequency.value} | ${data.cpuFrequency.state} | source=${data.cpuFrequency.source} | reason=${data.cpuFrequency.reason}",
                                "gpu_frequency" to "${data.gpuFrequency.value} | ${data.gpuFrequency.state} | source=${data.gpuFrequency.source} | reason=${data.gpuFrequency.reason}",
                                "telemetry_source" to data.sourceLabel,
                                "battery_saver" to batterySaverEnabled.toString(),
                                "memory_summary" to memorySummary,
                                "memory_pressure" to memoryPressureSummary,
                                "cpu_topology_status" to cpuTopologyStatus,
                                "cpu_core_count" to cpuCoreCount.toString(),
                                "cpu_core_sample_status" to cpuCoreSampleStatus,
                                "cpu_core_read_error" to if (cpuTopologyStatus == "OK") "NONE" else cpuTopologyStatus,
                                "adaptive_policy_input_status" to adaptiveInputStatus,
                                "adaptive_policy_sample_count" to cpuCoreSampleCount.toString()
                            ),
                            access = linkedMapOf(
                                "root_status" to "DISABLED_BY_PRODUCT_CONFIGURATION",
                                "root_detail" to "Root backend is not exposed; Shizuku is the only privileged access mode",
                                "shizuku_binder_connected" to shizuku.binderConnected.toString(),
                                "shizuku_permission_granted" to shizuku.permissionGranted.toString(),
                                "shizuku_server_uid" to (shizuku.serverUid?.toString() ?: "unknown"),
                                "shizuku_message" to shizuku.message
                            ),
                            capabilities = capabilities.entries.map {
                                "${it.id}: ${it.status} | source=${it.source} | detail=${it.detail}"
                            },
                            adapters = capabilities.adapters.map {
                                "${it.operation}: access=${it.access}, status=${it.status}, source=${it.source}, readOnly=${it.readOnly}"
                            },
                            policy = linkedMapOf(
                                "adaptive_enabled" to adaptiveEnabled.toString(),
                                "adaptive_decision" to adaptiveDecision.first,
                                "adaptive_detail" to adaptiveDecision.second,
                                "access_mode" to accessModeLabel,
                                "backend_authorized" to (shizuku.permissionGranted && shizuku.binderConnected).toString(),
                                "thermal_status" to thermalStatus
                            )
                        )
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("GRIMENGINE diagnostics", report))
                        DiagnosticsLogger.log(DiagnosticLevel.INFO, "DIAGNOSTICS", "Full diagnostics report copied to clipboard")
                        diagnosticsCopied = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                ) {
                    Text("COPY FULL DIAGNOSTICS", fontSize = 10.sp, letterSpacing = .5.sp)
                }
                Text(
                    if (diagnosticsCopied) "Отчёт скопирован. Вставь его следующим сообщением." else "Отчёт формируется локально; автоматической отправки данных нет.",
                    color = if (diagnosticsCopied) Brass else Muted, fontSize = 9.sp
                )
            }

            Section("12", "EXECUTION POLICY")
            Text("Every system change must be permission-gated, explicitly confirmed and verified after execution. Unsupported actions stay disabled.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("GRIMENGINE", color = Muted, fontSize = 9.sp)
                Text(data.sourceLabel, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private fun readMemorySummary(context: Context): String {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return "MEMORY API UNAVAILABLE"
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    val availableMb = info.availMem / (1024 * 1024)
    val totalMb = info.totalMem / (1024 * 1024)
    val usedMb = (info.totalMem - info.availMem).coerceAtLeast(0) / (1024 * 1024)
    return "AVAILABLE ${availableMb} MB · USED ${usedMb} MB · TOTAL ${totalMb} MB · LOW=${info.lowMemory}"
}


private fun readStorageSummary(context: Context): String {
    return runCatching {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        val total = stat.totalBytes
        val available = stat.availableBytes
        val usedPercent = if (total > 0L) (((total - available).coerceAtLeast(0L) * 100L) / total) else 0L
        val cacheBytes = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        fun format(bytes: Long): String = String.format(java.util.Locale.US, "%.2f GiB", bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
        "DATA FREE ${format(available)} · USED ${usedPercent}% · APP CACHE ${format(cacheBytes)}"
    }.getOrElse { "STORAGE METRICS UNAVAILABLE · ${it.javaClass.simpleName}" }
}

@Composable private fun Section(n: String, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(n, color = Red, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(9.dp))
        Text(title, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Line))
    }
}
@Composable private fun Tag(label: String, active: Boolean) {
    val tint = if (active) Brass else Muted
    Box(Modifier.border(1.dp, if (active) Brass.copy(alpha = .65f) else Line, RoundedCornerShape(3.dp)).padding(horizontal = 9.dp, vertical = 6.dp)) {
        Text(label, color = tint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
    }
}
@Composable private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(Panel, RoundedCornerShape(4.dp)).border(1.dp, Line, RoundedCornerShape(4.dp)).padding(11.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = Muted, fontSize = 8.sp, letterSpacing = .5.sp)
        Text(value, color = Primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    }
}
@Composable private fun Module(name: String, detail: String, status: String) {
    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(4.dp)).border(1.dp, Line, RoundedCornerShape(4.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Primary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(detail, color = Muted, fontSize = 10.sp)
        }
        Text(status, color = if (status == "LOCKED") Red else Brass, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
    }
}
