package com.grimengine.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.grimengine.app.access.CapabilityStatus
import com.grimengine.app.access.DeviceCapabilityRegistry
import com.grimengine.app.access.ShizukuAccessController
import com.grimengine.app.access.ShizukuAccessState
import com.grimengine.app.access.ShizukuCpuStatsClient
import com.grimengine.app.engine.RustPolicyBridge
import com.grimengine.app.diagnostics.DiagnosticsLogger
import com.grimengine.app.diagnostics.DiagnosticLevel
import com.grimengine.core.model.DeviceSnapshot
import com.grimengine.core.telemetry.AndroidTelemetryProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private data class InstalledGame(val label: String, val packageName: String, val icon: Bitmap, val isGame: Boolean)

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
            var requestedProfile by remember { mutableStateOf(RustPolicyBridge.Profile.BALANCED) }
            val coroutineScope = rememberCoroutineScope()
            var batterySaverEnabled by remember { mutableStateOf(getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(5_000)
                    val privilegedCpuSample = shizukuCpuStatsClient.readProcStat()
                    snapshot = telemetry.snapshot(privilegedCpuSample)
                    if (privilegedCpuSample != null) {
                        DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "SHIZUKU_CPU", "Read aggregate CPU counters via UserService; serviceConnected=${shizukuCpuStatsClient.isConnected()}")
                    } else {
                        DiagnosticsLogger.log(DiagnosticLevel.WARN, "SHIZUKU_CPU", "CPU sample unavailable; reason=${shizukuCpuStatsClient.lastReadStatus}, serviceConnected=${shizukuCpuStatsClient.isConnected()}")
                    }
                    DiagnosticsLogger.log(DiagnosticLevel.DEBUG, "TELEMETRY", "battery=${snapshot.batteryLevel.display}[${snapshot.batteryLevel.state}], thermal=${snapshot.thermalStatus.display}[${snapshot.thermalStatus.state}], refresh=${snapshot.refreshRate.display}[${snapshot.refreshRate.state}], cpu=${snapshot.cpu.display}[${snapshot.cpu.state}], cpuFreq=${snapshot.cpuFrequency.display}[${snapshot.cpuFrequency.state}]")
                    batterySaverEnabled = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                }
            }
            MaterialTheme(colorScheme = darkColorScheme(
                background = Bg, surface = Panel, primary = Red,
                onBackground = Primary, onSurface = Primary
            )) {
                Dashboard(
                    data = snapshot,
                    capabilityRegistry = capabilityRegistry,
                    requestedProfile = requestedProfile,
                    onProfileSelected = { requestedProfile = it },
                    shizuku = shizukuState.value,
                    batterySaverEnabled = batterySaverEnabled,
                    onRequestShizukuAccess = { shizukuAccessController.requestPermission() },
                    onInspectGameModes = { packageName -> shizukuCpuStatsClient.listGameModes(packageName) },
                    onSetGameMode = { packageName, mode -> shizukuCpuStatsClient.setGameMode(packageName, mode) },
                    onApplyAllCoreAffinity = { packageName -> shizukuCpuStatsClient.applyAllCoreAffinity(packageName) },
                    onInspectAngle = { packageName -> shizukuCpuStatsClient.inspectAngle(packageName) },
                    onSetAngleDriver = { packageName, driver -> shizukuCpuStatsClient.setAngleDriver(packageName, driver) }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        shizukuAccessController.start()
    }

    override fun onStop() {
        shizukuCpuStatsClient.unbind()
        shizukuAccessController.stop()
        super.onStop()
    }
}

@Composable
private fun Dashboard(
    data: DeviceSnapshot,
    capabilityRegistry: DeviceCapabilityRegistry,
    requestedProfile: RustPolicyBridge.Profile,
    onProfileSelected: (RustPolicyBridge.Profile) -> Unit,
    shizuku: ShizukuAccessState,
    batterySaverEnabled: Boolean,
    onRequestShizukuAccess: () -> Unit,
    onInspectGameModes: suspend (String) -> String?,
    onSetGameMode: suspend (String, Int) -> String?,
    onInspectAngle: suspend (String) -> String?,
    onSetAngleDriver: suspend (String, String) -> String?
) {
    val context = LocalContext.current
    var diagnosticsCopied by remember { mutableStateOf(false) }
    var gamePackage by remember { mutableStateOf("") }
    var installedGames by remember { mutableStateOf<List<InstalledGame>>(emptyList()) }
    var gamePickerExpanded by remember { mutableStateOf(false) }
    var gameSearch by remember { mutableStateOf("") }
    var gameLaunchStatus by remember { mutableStateOf("") }
    var gamesLoading by remember { mutableStateOf(true) }
    var gameModeReport by remember { mutableStateOf<String?>(null) }
    var gameModeStatus by remember { mutableStateOf("INSPECT A GAME PACKAGE FIRST") }
    var gameModeBusy by remember { mutableStateOf(false) }
    var originalGameMode by remember { mutableStateOf<Int?>(null) }
    var availableGameModes by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var angleBusy by remember { mutableStateOf(false) }
    var angleStatus by remember { mutableStateOf("INSPECT SELECTED GAME") }
    var angleReport by remember { mutableStateOf<String?>(null) }
    var pendingAngleDriver by remember { mutableStateOf<String?>(null) }
    var pendingGameMode by remember { mutableStateOf<Int?>(null) }
    val gameModeScope = rememberCoroutineScope()
    LaunchedEffect(context) {
        gamesLoading = true
        installedGames = withContext(Dispatchers.IO) { loadInstalledGames(context) }
        gamesLoading = false
    }
    val thermalLevel = when (data.thermalStatus.value?.uppercase()) {
        "NORMAL" -> RustPolicyBridge.ThermalLevel.NOMINAL
        "LIGHT" -> RustPolicyBridge.ThermalLevel.LIGHT
        "MODERATE" -> RustPolicyBridge.ThermalLevel.MODERATE
        "SEVERE" -> RustPolicyBridge.ThermalLevel.SEVERE
        "CRITICAL" -> RustPolicyBridge.ThermalLevel.CRITICAL
        "EMERGENCY" -> RustPolicyBridge.ThermalLevel.EMERGENCY
        "SHUTDOWN" -> RustPolicyBridge.ThermalLevel.SHUTDOWN
        else -> RustPolicyBridge.ThermalLevel.UNKNOWN
    }
    // Shizuku is the only privileged access backend exposed by GRIMENGINE.
    val accessMode = RustPolicyBridge.AccessMode.SHIZUKU
    val capabilities = remember(data, shizuku) {
        capabilityRegistry.discover(data, shizuku)
    }
    val policyDecision = remember(
        data.batteryLevel.value,
        data.thermalStatus.value,
        requestedProfile,
        shizuku.permissionGranted,
        shizuku.serverUid,
        batterySaverEnabled
    ) {
        RustPolicyBridge.evaluate(
            requestedProfile = requestedProfile,
            accessMode = accessMode,
            backendAuthorized = shizuku.permissionGranted && shizuku.binderConnected,
            batteryPercent = data.batteryLevel.value,
            batterySaverEnabled = batterySaverEnabled,
            thermalLevel = thermalLevel
        )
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
            Text("CPU load is calculated from consecutive /proc/stat samples. When app access is blocked, a fixed-path read-only Shizuku UserService can provide the counters. CPU frequency is read from CPUFreq nodes; game FPS still requires a verified compositor source.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)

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
                    "A read-only Shizuku UserService may read only the fixed /proc/stat CPU counters. No arbitrary shell command or system setting is exposed.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )

            }

            Section("04", "STELLAR POLICY ENGINE")
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp)).border(1.dp, Line, RoundedCornerShape(5.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("REQUESTED PROFILE", color = Muted, fontSize = 9.sp, letterSpacing = .8.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProfileButton("BALANCED", requestedProfile == RustPolicyBridge.Profile.BALANCED, Modifier.weight(1f)) {
                        DiagnosticsLogger.log(DiagnosticLevel.INFO, "PROFILE", "Requested profile changed to BALANCED")
                        onProfileSelected(RustPolicyBridge.Profile.BALANCED)
                    }
                    ProfileButton("GAMING", requestedProfile == RustPolicyBridge.Profile.GAMING, Modifier.weight(1f)) {
                        DiagnosticsLogger.log(DiagnosticLevel.INFO, "PROFILE", "Requested profile changed to GAMING")
                        onProfileSelected(RustPolicyBridge.Profile.GAMING)
                    }
                    ProfileButton("POWER SAVE", requestedProfile == RustPolicyBridge.Profile.POWER_SAVER, Modifier.weight(1f)) {
                        DiagnosticsLogger.log(DiagnosticLevel.INFO, "PROFILE", "Requested profile changed to POWER_SAVER")
                        onProfileSelected(RustPolicyBridge.Profile.POWER_SAVER)
                    }
                }
                Text(
                    if (RustPolicyBridge.nativeAvailable && policyDecision != null) "NATIVE POLICY CORE ONLINE" else "NATIVE POLICY CORE UNAVAILABLE",
                    color = if (RustPolicyBridge.nativeAvailable && policyDecision != null) Brass else Red,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    policyDecision?.let { "RECOMMENDED PROFILE: ${it.recommendedProfile.name}" } ?: "Rust library is not packaged for this device ABI.",
                    color = Primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    policyDecision?.let {
                        if (it.performanceIncreasesAllowed) "Thermal and battery safety checks permit considering performance increases"
                        else "Performance increases blocked by current safety inputs"
                    } ?: "Policy evaluation is unavailable; no recommendation is fabricated.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                Text(
                    policyDecision?.let { "POLICY REASON: ${policyReason(it.reasonCode)}" } ?: "POLICY REASON: UNAVAILABLE",
                    color = Brass,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Recommendation only. No kernel, governor, display or system setting is changed.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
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

            Section("06", "ANDROID GAME MODE")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("SELECT INSTALLED GAME", color = Muted, fontSize = 9.sp)
                OutlinedTextField(
                    value = gameSearch,
                    onValueChange = { gameSearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search installed games", color = Muted) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = Primary, fontSize = 11.sp)
                )
                val filteredGames = installedGames.filter {
                    gameSearch.isBlank() || it.label.contains(gameSearch, ignoreCase = true) ||
                        it.packageName.contains(gameSearch, ignoreCase = true)
                }
                Box {
                    Button(
                        onClick = { gamePickerExpanded = true },
                        enabled = !gamesLoading && filteredGames.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)
                    ) {
                        val selected = installedGames.firstOrNull { it.packageName == gamePackage }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (selected != null) {
                                Image(selected.icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp))
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(selected?.label ?: if (gamePackage.isBlank()) "CHOOSE A GAME" else gamePackage, fontSize = 11.sp)
                                if (selected != null) Text(selected.packageName, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                            }
                            Text("▼", color = Brass, fontSize = 11.sp)
                        }
                    }
                    DropdownMenu(
                        expanded = gamePickerExpanded,
                        onDismissRequest = { gamePickerExpanded = false },
                        modifier = Modifier.fillMaxWidth(.88f).heightIn(max = 360.dp).background(Panel)
                    ) {
                        filteredGames.forEach { game ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Image(game.icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(34.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Column {
                                            Text(game.label, color = Primary, fontSize = 11.sp)
                                            Text(game.packageName, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                                            Text(if (game.isGame) "ANDROID GAME" else "LAUNCHABLE APP", color = Brass, fontSize = 7.sp, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                },
                                onClick = {
                                    gamePackage = game.packageName
                                    gamePickerExpanded = false
                                    gameModeReport = null
                                    originalGameMode = null
                                    availableGameModes = emptySet()
                                    gameModeStatus = "GAME SELECTED — INSPECT SUPPORTED MODES"
                                }
                            )
                        }
                    }
                }
                if (gamesLoading) Text("SCANNING INSTALLED GAMES...", color = Muted, fontSize = 9.sp)
                else if (installedGames.isEmpty()) Text("NO LAUNCHABLE GAMES DETECTED. Android may not mark installed games as GAME category.", color = Brass, fontSize = 9.sp, lineHeight = 14.sp)
                else Text("${installedGames.size} INSTALLED GAMES FOUND", color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                Button(
                    onClick = {
                        val launchIntent = runCatching { context.packageManager.getLaunchIntentForPackage(gamePackage) }.getOrNull()
                        if (launchIntent == null) {
                            gameLaunchStatus = "NO LAUNCHER ACTIVITY FOR THIS PACKAGE"
                        } else {
                            runCatching { context.startActivity(launchIntent) }
                                .onSuccess { gameLaunchStatus = "LAUNCH REQUEST SENT: $gamePackage" }
                                .onFailure { gameLaunchStatus = "LAUNCH FAILED: ${it.javaClass.simpleName}" }
                        }
                    },
                    enabled = gamePackage.isNotBlank() && installedGames.any { it.packageName == gamePackage },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                ) { Text("LAUNCH SELECTED GAME", fontSize = 10.sp, letterSpacing = .5.sp) }
                if (gameLaunchStatus.isNotBlank()) {
                    Text(gameLaunchStatus, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(gamePackage.ifBlank { "PACKAGE NOT SELECTED" }, color = Muted, fontSize = 8.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        gameModeScope.launch {
                            gamesLoading = true
                            installedGames = withContext(Dispatchers.IO) { loadInstalledGames(context) }
                            gamesLoading = false
                        }
                    }, enabled = !gamesLoading) { Text("REFRESH LIST", fontSize = 8.sp, color = Brass) }
                }
                Button(
                    onClick = {
                        gameModeScope.launch {
                            gameModeBusy = true
                            gameModeReport = null
                            originalGameMode = null
                            availableGameModes = emptySet()
                            val result = onInspectGameModes(gamePackage)
                            val parsed = result?.let(::parseGameModeReport)
                            if (parsed == null) {
                                gameModeStatus = result ?: "SHIZUKU SERVICE NOT CONNECTED"
                            } else {
                                gameModeReport = result
                                originalGameMode = parsed.first
                                availableGameModes = parsed.second
                                gameModeStatus = "BASELINE CAPTURED: ${gameModeName(parsed.first)}"
                                DiagnosticsLogger.log(DiagnosticLevel.INFO, "GAME_MODE", "Inspected Android Game Mode for selected package")
                            }
                            gameModeBusy = false
                        }
                    },
                    enabled = !gameModeBusy && gamePackage.isNotBlank() && shizuku.permissionGranted,
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                ) { Text(if (gameModeBusy) "CHECKING..." else "INSPECT SUPPORTED MODES", fontSize = 9.sp) }
                gameModeReport?.let { Text(it, color = Muted, fontSize = 9.sp, lineHeight = 14.sp) }
                Text(gameModeStatus, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { pendingGameMode = 2 },
                        enabled = !gameModeBusy && 2 in availableGameModes && originalGameMode != null,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                    ) { Text("PERFORMANCE", fontSize = 8.sp) }
                    Button(
                        onClick = { pendingGameMode = 3 },
                        enabled = !gameModeBusy && 3 in availableGameModes && originalGameMode != null,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)
                    ) { Text("BATTERY", fontSize = 8.sp) }
                }
                Button(
                    onClick = { originalGameMode?.let { pendingGameMode = it } },
                    enabled = !gameModeBusy && originalGameMode != null && originalGameMode in setOf(1, 2, 3) &&
                        originalGameMode != parseCurrentGameMode(gameModeReport),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)
                ) { Text("RESTORE CAPTURED MODE", fontSize = 9.sp) }
                Text(
                    "Changes only the selected game's Android Game Mode when the OS reports that mode as supported. Original mode is captured before changes; each operation requires confirmation and read-back verification. This does not change CPU/GPU clocks.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
            }
            if (pendingGameMode != null) {
                val target = pendingGameMode!!
                AlertDialog(
                    onDismissRequest = { pendingGameMode = null },
                    title = { Text("CONFIRM GAME MODE CHANGE") },
                    text = {
                        Text(
                            "Package: $gamePackage\nCurrent mode: ${originalGameMode?.let(::gameModeName) ?: "unknown"}\nRequested mode: ${gameModeName(target)}\n\nGRIMENGINE will apply this mode and read it back. If verification fails, the captured original mode will be restored.",
                            color = Primary
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingGameMode = null
                            gameModeScope.launch {
                                gameModeBusy = true
                                val applied = onSetGameMode(gamePackage, target)
                                val verified = onInspectGameModes(gamePackage)?.let(::parseGameModeReport)
                                val verifiedMode = verified?.first
                                if (applied?.startsWith("0|") == true && verifiedMode == target) {
                                    gameModeReport = onInspectGameModes(gamePackage)
                                    gameModeStatus = "VERIFIED: ${gameModeName(target)}"
                                    DiagnosticsLogger.log(DiagnosticLevel.INFO, "GAME_MODE", "Android Game Mode applied and verified")
                                } else {
                                    val rollback = originalGameMode?.takeIf { it in setOf(1, 2, 3) }
                                    val rollbackResult = rollback?.let { onSetGameMode(gamePackage, it) }
                                    val afterRollback = onInspectGameModes(gamePackage)?.let(::parseGameModeReport)
                                    gameModeReport = onInspectGameModes(gamePackage)
                                    gameModeStatus = if (rollback != null && rollbackResult?.startsWith("0|") == true &&
                                        afterRollback?.first == rollback) {
                                        "APPLY FAILED — ORIGINAL MODE RESTORED"
                                    } else {
                                        "APPLY/VERIFY FAILED — CHECK DEVICE GAME MODE SUPPORT"
                                    }
                                    DiagnosticsLogger.log(DiagnosticLevel.ERROR, "GAME_MODE", gameModeStatus)
                                }
                                gameModeBusy = false
                            }
                        }) { Text("APPLY") }
                    },
                    dismissButton = { TextButton(onClick = { pendingGameMode = null }) { Text("CANCEL") } }
                )
            }

            Section("07", "ANGLE GRAPHICS DRIVER")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("PER-GAME OPENGL ES DRIVER SELECTION", color = Primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = {
                        gameModeScope.launch {
                            angleBusy = true
                            angleReport = onInspectAngle(gamePackage)
                            angleStatus = angleReport ?: "SHIZUKU USER SERVICE NOT CONNECTED"
                            DiagnosticsLogger.log(DiagnosticLevel.INFO, "ANGLE", "Inspected per-game ANGLE settings")
                            angleBusy = false
                        }
                    },
                    enabled = !angleBusy && gamePackage.isNotBlank() && shizuku.permissionGranted,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)
                ) { Text(if (angleBusy) "CHECKING..." else "INSPECT ANGLE SUPPORT", fontSize = 9.sp) }
                angleReport?.let { Text(it, color = Muted, fontSize = 9.sp, lineHeight = 14.sp) }
                Text(angleStatus, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(
                        onClick = { pendingAngleDriver = "angle" },
                        enabled = !angleBusy && gamePackage.isNotBlank() && shizuku.permissionGranted,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Primary)
                    ) { Text("USE ANGLE", fontSize = 9.sp) }
                    Button(
                        onClick = { pendingAngleDriver = "default" },
                        enabled = !angleBusy && gamePackage.isNotBlank() && shizuku.permissionGranted,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Primary)
                    ) { Text("RESTORE DEFAULT", fontSize = 9.sp) }
                }
                Text(
                    "ANGLE selection applies only to the selected package and only affects OpenGL ES apps. The game must be fully restarted. Vulkan games are not switched. Global ANGLE mode is never enabled.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
            }
            if (pendingAngleDriver != null) {
                val targetDriver = pendingAngleDriver!!
                AlertDialog(
                    onDismissRequest = { pendingAngleDriver = null },
                    title = { Text(if (targetDriver == "angle") "ENABLE ANGLE FOR THIS GAME?" else "RESTORE DEFAULT GRAPHICS DRIVER?") },
                    text = {
                        Text(
                            "Package: " + gamePackage + "\nDriver: " + targetDriver.uppercase() +
                                "\n\nOnly this game's OpenGL ES driver preference will change. Existing preferences for other apps are preserved. Restart the game to test it.",
                            color = Primary
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingAngleDriver = null
                            gameModeScope.launch {
                                angleBusy = true
                                val result = onSetAngleDriver(gamePackage, targetDriver)
                                val verified = onInspectAngle(gamePackage)
                                angleReport = verified
                                angleStatus = when {
                                    result?.startsWith("OK|") == true && verified?.contains("driver=" + targetDriver) == true ->
                                        "VERIFIED: " + targetDriver.uppercase() + " — RESTART GAME"
                                    result?.startsWith("ERROR|ANGLE_PACKAGE_NOT_FOUND") == true ->
                                        "ANGLE NOT INSTALLED ON THIS FIRMWARE"
                                    result?.startsWith("ERROR|") == true -> result
                                    else -> "CHANGE NOT VERIFIED: " + (result ?: "SERVICE UNAVAILABLE")
                                }
                                DiagnosticsLogger.log(
                                    if (angleStatus.startsWith("VERIFIED")) DiagnosticLevel.INFO else DiagnosticLevel.WARN,
                                    "ANGLE",
                                    "package=" + gamePackage + " driver=" + targetDriver + " result=" + angleStatus
                                )
                                angleBusy = false
                            }
                        }) { Text("APPLY") }
                    },
                    dismissButton = { TextButton(onClick = { pendingAngleDriver = null }) { Text("CANCEL") } }
                )
            }

            Section("08", "CONTROL MODULES")
            Module("Per-game profiles", "Saved profile assignments", "PLANNED")
            Module("Performance HUD", "Verified session metrics", "PLANNED")
            Module("System diagnostics", "Device and capability report", "PLANNED")
            Module("Tuning engine", "Preview, apply and verify", "LOCKED")

            Section("09", "DIAGNOSTICS")
            Column(
                Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "Скопируй полный отчёт и отправь его сюда. Внутри — данные устройства, состояния датчиков, Shizuku, возможности адаптеров, решение Stellar и журнал последних событий.",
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
                                "battery_saver" to batterySaverEnabled.toString()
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
                                "native_available" to RustPolicyBridge.nativeAvailable.toString(),
                                "requested_profile" to requestedProfile.name,
                                "access_mode" to accessMode.name,
                                "backend_authorized" to (shizuku.permissionGranted && shizuku.binderConnected).toString(),
                                "thermal_level" to thermalLevel.name,
                                "decision" to (policyDecision?.toString() ?: "unavailable")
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

            Section("10", "EXECUTION POLICY")
            Text("Every system change must be permission-gated, explicitly confirmed and verified after execution. Unsupported actions stay disabled.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("GRIMENGINE", color = Muted, fontSize = 9.sp)
                Text(data.sourceLabel, color = Brass, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private fun parseGameModeReport(report: String): Pair<Int, Set<Int>>? {
    if (!report.startsWith("0|")) return null
    val current = Regex("current mode: ([a-zA-Z]+)").find(report)?.groupValues?.getOrNull(1)
        ?.let(::gameModeCode) ?: return null
    val availableText = Regex("available game modes: \\[([^]]*)]").find(report)
        ?.groupValues?.getOrNull(1) ?: return null
    val available = availableText.split(',').mapNotNull { gameModeCode(it.trim()) }.toSet()
    return current to available
}

private fun parseCurrentGameMode(report: String?): Int? = report?.let(::parseGameModeReport)?.first

private fun gameModeCode(name: String): Int? = when (name.lowercase()) {
    "standard" -> 1
    "performance" -> 2
    "battery" -> 3
    else -> null
}

private fun gameModeName(mode: Int): String = when (mode) {
    1 -> "STANDARD"
    2 -> "PERFORMANCE"
    3 -> "BATTERY"
    else -> "UNKNOWN"
}

private fun policyReason(code: Int): String = when (code) {
    0 -> "USER SELECTION ACCEPTED"
    1 -> "BATTERY SAVER ACTIVE"
    2 -> "BATTERY LOW"
    3 -> "THERMAL PRESSURE"
    4 -> "CRITICAL THERMAL PRESSURE"
    5 -> "PRIVILEGED BACKEND UNAVAILABLE"
    else -> "UNKNOWN"
}

@Composable
private fun ProfileButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Red else Panel,
            contentColor = Primary
        )
    ) {
        Text(label, fontSize = 8.sp, maxLines = 1)
    }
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
