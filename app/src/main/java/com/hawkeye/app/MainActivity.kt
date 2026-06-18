package sg.act.hawkeye

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sg.act.hawkeye.ai.ModelManager
import sg.act.hawkeye.diagnostics.CrashLogger
import sg.act.hawkeye.ui.theme.HawkeyeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            viewModel.startCompanion(result.resultCode, result.data!!)
            moveTaskToBack(true)          // companion active — hand off to overlay
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HawkeyeTheme {
                HawkeyeApp(
                    viewModel = viewModel,
                    onLaunchCompanion = {
                        val mpm = getSystemService(MediaProjectionManager::class.java)
                        projectionLauncher.launch(mpm.createScreenCaptureIntent())
                    },
                    onStopCompanion = viewModel::stopCompanion,
                    onExit = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }
}

// ── Navigation ────────────────────────────────────────────────────────────────

private enum class Screen { MENU, SETUP, OPTIONS, CREDITS, DIAGNOSTICS }

@Composable
private fun HawkeyeApp(
    viewModel: MainViewModel,
    onLaunchCompanion: () -> Unit,
    onStopCompanion: () -> Unit,
    onExit: () -> Unit,
) {
    val uiState  by viewModel.uiState.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf(Screen.MENU) }

    BackHandler(enabled = screen != Screen.MENU) { screen = Screen.MENU }

    when (screen) {
        Screen.MENU -> MainMenuScreen(
            companionActive  = uiState.companionActive,
            modelState       = modelState,
            allReady         = uiState.allPermissionsGranted && modelState is ModelManager.LoadState.Ready,
            onStart = {
                if (uiState.companionActive) {
                    onStopCompanion()
                } else if (uiState.allPermissionsGranted && modelState is ModelManager.LoadState.Ready) {
                    onLaunchCompanion()           // already configured — go straight in
                } else {
                    screen = Screen.SETUP         // not ready — walk through setup
                }
            },
            onOptions  = { screen = Screen.OPTIONS },
            onCredits  = { screen = Screen.CREDITS },
            onExit     = onExit
        )

        Screen.SETUP -> SetupScreen(
            viewModel      = viewModel,
            uiState        = uiState,
            modelState     = modelState,
            onLaunch       = onLaunchCompanion,
            onBack         = { screen = Screen.MENU }
        )

        Screen.OPTIONS -> OptionsScreen(
            viewModel = viewModel,
            uiState   = uiState,
            onBack    = { screen = Screen.MENU },
            onDiagnostics = { screen = Screen.DIAGNOSTICS }
        )

        Screen.CREDITS -> CreditsScreen(onBack = { screen = Screen.MENU })

        Screen.DIAGNOSTICS -> DiagnosticsScreen(onBack = { screen = Screen.OPTIONS })
    }
}

// ── Main Menu ─────────────────────────────────────────────────────────────────

@Composable
private fun MainMenuScreen(
    companionActive: Boolean,
    modelState: ModelManager.LoadState,
    allReady: Boolean,
    onStart: () -> Unit,
    onOptions: () -> Unit,
    onCredits: () -> Unit,
    onExit: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0A0A0F), Color(0xFF0D1A0D))))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))

            Text(
                "HAWKEYE",
                fontSize = 52.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 10.sp,
                color = AccentGreen,
            )
            Text(
                "AI GAMING COMPANION",
                fontSize = 11.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = 4.sp,
                color = Color(0xFF6FCF6F),
            )
            Spacer(Modifier.height(10.dp))
            StatusChip(companionActive, modelState)

            Spacer(Modifier.weight(1f))

            // START — label + appearance change based on state
            val startLabel = when {
                companionActive -> "STOP"
                allReady        -> "START"
                else            -> "SETUP"
            }
            val startIcon = when {
                companionActive -> Icons.Default.Stop
                allReady        -> Icons.Default.PlayArrow
                else            -> Icons.Default.Build
            }
            MenuButton(startLabel, startIcon, primary = true, onClick = onStart)
            Spacer(Modifier.height(16.dp))
            MenuButton("OPTIONS", Icons.Default.Settings, onClick = onOptions)
            Spacer(Modifier.height(16.dp))
            MenuButton("CREDITS", Icons.Default.Info, onClick = onCredits)
            Spacer(Modifier.height(16.dp))
            MenuButton("EXIT", Icons.Default.Close, onClick = onExit)

            Spacer(Modifier.weight(1f))

            Text(
                "v${BuildConfig.VERSION_NAME}",
                fontSize = 11.sp,
                color = Color(0xFF3A3A3A),
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }
}

// ── Setup Screen ──────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen(
    viewModel: MainViewModel,
    uiState: MainViewModel.UiState,
    modelState: ModelManager.LoadState,
    onLaunch: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current

    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    val modelsReady = modelState is ModelManager.LoadState.Ready
    val allReady = uiState.allPermissionsGranted && modelsReady

    // Auto-launch once everything becomes ready while this screen is open
    LaunchedEffect(allReady) {
        if (allReady) onLaunch()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SETUP", fontFamily = FontFamily.Monospace, letterSpacing = 3.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F))
            )
        },
        containerColor = Color(0xFF0A0A0F),
        bottomBar = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
            ) {
                LaunchButton(enabled = allReady, onClick = onLaunch)
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item {
                SetupHeader(allReady)
            }

            // ── AI Model ──────────────────────────────────────────────────────
            item {
                SetupSection("AI MODEL") {
                    when (modelState) {
                        is ModelManager.LoadState.Ready -> {
                            RequirementRow(Icons.Default.Check, "Gemma 4 E2B", "Ready", StatusColor.OK)
                            RequirementRow(Icons.Default.Check, "Intent Classifier", "Ready", StatusColor.OK)
                            RequirementRow(Icons.Default.Check, "Python Runtime", "Ready", StatusColor.OK)
                        }
                        is ModelManager.LoadState.Downloading -> {
                            RequirementRow(Icons.Default.Download, "Gemma 4 E2B",
                                "${modelState.downloadedMb} / ${modelState.totalMb.takeIf { it > 0 } ?: "?"} MB",
                                StatusColor.PENDING)
                            if (modelState.progress >= 0f)
                                LinearProgressIndicator({ modelState.progress }, Modifier.fillMaxWidth().padding(top = 4.dp))
                            else
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        is ModelManager.LoadState.Loading -> {
                            RequirementRow(Icons.Default.Sync, "Models", modelState.message, StatusColor.PENDING)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        is ModelManager.LoadState.Error -> {
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    Icons.Default.ErrorOutline, null,
                                    tint = Color(0xFFE53935),
                                    modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Model Error", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFCCCCCC))
                                    Text(
                                        modelState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFE53935),
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                OutlinedButton(
                                    onClick = { viewModel.retryModelLoad() },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE53935))
                                ) {
                                    Text("Retry", fontSize = 11.sp, color = Color(0xFFE53935))
                                }
                            }
                        }
                        else -> RequirementRow(Icons.Default.HourglassEmpty, "Models", "Idle", StatusColor.PENDING)
                    }
                }
            }

            // ── Permissions ──────────────────────────────────────────────────
            item {
                SetupSection("PERMISSIONS") {
                    SetupPermRow(
                        label = "Microphone",
                        desc  = "Voice command input",
                        icon  = Icons.Default.Mic,
                        granted = uiState.hasAudio,
                        onGrant = { audioLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    )
                    SetupPermRow(
                        label = "Overlay",
                        desc  = "HUD drawn over other apps",
                        icon  = Icons.Default.Layers,
                        granted = uiState.hasOverlay,
                        onGrant = {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"))
                            )
                        }
                    )
                    SetupPermRow(
                        label = "Accessibility",
                        desc  = "Gesture execution + UI inspection",
                        icon  = Icons.Default.Accessibility,
                        granted = uiState.hasAccessibility,
                        onGrant = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        SetupPermRow(
                            label = "Notifications",
                            desc  = "Foreground service badge",
                            icon  = Icons.Default.Notifications,
                            granted = uiState.hasNotification,
                            onGrant = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        )
                    }
                }
            }

            // ── Screen capture note ─────────────────────────────────────────
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0D1A1A))
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Default.Info, null, tint = Color(0xFF4A90E2), modifier = Modifier.size(16.dp).padding(top = 2.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Screen capture permission is requested when you tap Launch. " +
                                "The system dialog will appear.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF666666),
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupHeader(allReady: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (allReady) {
            Icon(Icons.Default.CheckCircle, null, tint = AccentGreen, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(8.dp))
            Text("All systems ready", fontWeight = FontWeight.SemiBold, color = AccentGreen)
            Text("Launching Hawkeye…", style = MaterialTheme.typography.bodySmall, color = Color(0xFF888888))
        } else {
            Icon(Icons.Default.Build, null, tint = Color(0xFF4A90E2), modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(8.dp))
            Text("Complete setup to continue", fontWeight = FontWeight.SemiBold, color = Color(0xFFCCCCCC))
            Text("Grant each requirement below", style = MaterialTheme.typography.bodySmall, color = Color(0xFF888888))
        }
    }
}

@Composable
private fun SetupSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 2.sp,
            fontSize = 10.sp,
            color = Color(0xFF555555),
            modifier = Modifier.padding(bottom = 6.dp, start = 4.dp)
        )
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF111118))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
        }
    }
}

private enum class StatusColor { OK, PENDING, ERROR }

@Composable
private fun RequirementRow(icon: ImageVector, label: String, status: String, color: StatusColor) {
    val tint = when (color) {
        StatusColor.OK      -> AccentGreen
        StatusColor.PENDING -> Color(0xFFF5A623)
        StatusColor.ERROR   -> Color(0xFFE53935)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), color = Color(0xFFCCCCCC))
        Text(status, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

@Composable
private fun SetupPermRow(
    label: String,
    desc: String,
    icon: ImageVector,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon, null,
            tint = if (granted) AccentGreen else Color(0xFF555555),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFCCCCCC))
            Text(desc, style = MaterialTheme.typography.bodySmall, color = Color(0xFF666666))
        }
        if (granted) {
            Icon(Icons.Default.Check, null, tint = AccentGreen, modifier = Modifier.size(18.dp))
        } else {
            OutlinedButton(
                onClick = onGrant,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF4A90E2))
            ) {
                Text("Grant", fontSize = 11.sp, color = Color(0xFF4A90E2))
            }
        }
    }
}

@Composable
private fun LaunchButton(enabled: Boolean, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.85f, targetValue = 1f, label = "alpha",
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .then(if (enabled) Modifier.alpha(pulse) else Modifier),
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AccentGreen,
            contentColor = Color.Black,
            disabledContainerColor = Color(0xFF1E1E1E),
            disabledContentColor = Color(0xFF444444)
        )
    ) {
        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (enabled) "LAUNCH HAWKEYE" else "COMPLETE SETUP FIRST",
            fontFamily = FontFamily.Monospace,
            letterSpacing = 2.sp,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
        )
    }
}

// ── Options Screen ────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsScreen(
    viewModel: MainViewModel,
    uiState: MainViewModel.UiState,
    onBack: () -> Unit,
    onDiagnostics: () -> Unit,
) {
    val context = LocalContext.current
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()

    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OPTIONS", fontFamily = FontFamily.Monospace, letterSpacing = 3.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F))
            )
        },
        containerColor = Color(0xFF0A0A0F)
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item { SectionCard("AI Models") { ModelStatusContent(modelState) } }

            item {
                SectionCard("Permissions") {
                    PermRow("Microphone", Icons.Default.Mic, uiState.hasAudio) {
                        audioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    PermRow("Overlay (HUD)", Icons.Default.Layers, uiState.hasOverlay) {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"))
                        )
                    }
                    PermRow("Accessibility", Icons.Default.Accessibility, uiState.hasAccessibility) {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        PermRow("Notifications", Icons.Default.Notifications, uiState.hasNotification) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
            }

            item {
                SectionCard("Mode") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MainViewModel.CompanionMode.entries.forEach { m ->
                            FilterChip(
                                selected = uiState.mode == m,
                                onClick = { viewModel.setMode(m) },
                                label = { Text(m.name, fontSize = 12.sp) },
                                leadingIcon = if (uiState.mode == m) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(14.dp)) }
                                } else null
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when (uiState.mode) {
                            MainViewModel.CompanionMode.AUTO    -> "Rule-based routing — Gemma only when needed"
                            MainViewModel.CompanionMode.SUGGEST -> "Always suggest, never execute gestures"
                            MainViewModel.CompanionMode.ACT     -> "Execute when confident, suggest otherwise"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF888888)
                    )
                }
            }

            item {
                SectionCard("Diagnostics") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BugReport, null, tint = Color(0xFF888888), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Crash & event log (on-device only)",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                            color = Color(0xFFCCCCCC)
                        )
                        TextButton(onClick = onDiagnostics, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("View", style = MaterialTheme.typography.labelSmall, color = Color(0xFF4A90E2))
                        }
                    }
                }
            }

            if (uiState.recentActivity.isNotEmpty()) {
                item {
                    Text(
                        "RECENT ACTIVITY",
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                        fontSize = 11.sp,
                        color = Color(0xFF888888)
                    )
                }
                items(uiState.recentActivity) { ActivityRow(it) }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111118))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                title.uppercase(),
                fontFamily = FontFamily.Monospace,
                letterSpacing = 2.sp,
                fontSize = 11.sp,
                color = Color(0xFF888888)
            )
            content()
        }
    }
}

@Composable
private fun ModelStatusContent(state: ModelManager.LoadState) {
    when (state) {
        is ModelManager.LoadState.Idle ->
            ModelRow("Models", Icons.Default.HourglassEmpty, "Idle", Color(0xFF555555))
        is ModelManager.LoadState.Loading -> {
            ModelRow("Loading…", Icons.Default.Sync, state.message, Color(0xFFF5A623))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is ModelManager.LoadState.Downloading -> {
            val label = if (state.totalMb > 0) "${state.downloadedMb} / ${state.totalMb} MB"
                        else "${state.downloadedMb} MB…"
            ModelRow("Gemma 4 E2B", Icons.Default.Download, label, Color(0xFFF5A623))
            if (state.progress >= 0f)
                LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
            else
                LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is ModelManager.LoadState.Ready -> {
            ModelRow("Intent Classifier", Icons.Default.Psychology, "Ready", AccentGreen)
            ModelRow("Gemma 4 E2B", Icons.Default.AutoAwesome, "Ready", AccentGreen)
            ModelRow("Python Runtime", Icons.Default.Code, "Ready", AccentGreen)
        }
        is ModelManager.LoadState.Error ->
            ModelRow("Error", Icons.Default.ErrorOutline, state.message, Color(0xFFE53935))
    }
}

@Composable
private fun ModelRow(label: String, icon: ImageVector, status: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), color = Color(0xFFCCCCCC))
        Text(status, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

@Composable
private fun PermRow(label: String, icon: ImageVector, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon, null,
            tint = if (granted) AccentGreen else Color(0xFFE53935),
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), color = Color(0xFFCCCCCC))
        if (!granted) {
            TextButton(onClick = onGrant, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("Grant", style = MaterialTheme.typography.labelSmall, color = Color(0xFF4A90E2))
            }
        } else {
            Icon(Icons.Default.Check, null, tint = AccentGreen, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ActivityRow(entry: MainViewModel.ActivityEntry) {
    val (bg, icon) = when (entry.type) {
        MainViewModel.EntryType.ACTION      -> Color(0xFF1A2A1A) to Icons.Default.TouchApp
        MainViewModel.EntryType.CODE_RESULT -> Color(0xFF1A1A2A) to Icons.Default.Code
        MainViewModel.EntryType.SUGGESTION  -> Color(0xFF1A1A1A) to Icons.Default.Lightbulb
        MainViewModel.EntryType.ERROR       -> Color(0xFF2A1A1A) to Icons.Default.ErrorOutline
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, Modifier.size(14.dp).padding(top = 2.dp), tint = Color(0xFF888888))
            Spacer(Modifier.width(8.dp))
            Column {
                Text("\"${entry.command}\"", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = Color(0xFFCCCCCC))
                Text(
                    entry.result,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF888888),
                    fontFamily = if (entry.type == MainViewModel.EntryType.CODE_RESULT) FontFamily.Monospace else FontFamily.Default
                )
            }
        }
    }
}

// ── Diagnostics Screen ────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var logText by remember { mutableStateOf("Loading…") }

    LaunchedEffect(Unit) {
        logText = withContext(Dispatchers.IO) {
            val file = CrashLogger.logFile(context)
            if (file.exists() && file.length() > 0L) file.readText() else "No diagnostics recorded yet."
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DIAGNOSTICS", fontFamily = FontFamily.Monospace, letterSpacing = 3.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val file = CrashLogger.logFile(context)
                        if (file.exists() && file.length() > 0L) {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share diagnostics log"))
                        }
                    }) {
                        Icon(Icons.Default.Share, "Share log")
                    }
                    IconButton(onClick = {
                        CrashLogger.clear(context)
                        logText = "No diagnostics recorded yet."
                    }) {
                        Icon(Icons.Default.Delete, "Clear log")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F))
            )
        },
        containerColor = Color(0xFF0A0A0F)
    ) { padding ->
        Text(
            logText,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Color(0xFFCCCCCC)
        )
    }
}

// ── Credits Screen ────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreditsScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CREDITS", fontFamily = FontFamily.Monospace, letterSpacing = 3.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F))
            )
        },
        containerColor = Color(0xFF0A0A0F)
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            // ── Hero ──────────────────────────────────────────────────────────
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "HAWKEYE",
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 8.sp,
                        color = AccentGreen
                    )
                    Text(
                        "AI GAMING COMPANION",
                        fontSize = 11.sp,
                        letterSpacing = 4.sp,
                        color = Color(0xFF6FCF6F)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "\"See everything. Do anything.\"",
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        color = Color(0xFF555555),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // ── Creator ───────────────────────────────────────────────────────
            item { CreditsCard("CREATOR") {
                CreatorRow(
                    name  = "Sanish Gyawali",
                    role  = "Developer & Designer",
                    detail = "Architecture · AI pipeline · Android"
                )
            }}

            // ── About ─────────────────────────────────────────────────────────
            item { CreditsCard("ABOUT") {
                InfoLine("Application",  "Hawkeye")
                InfoLine("Package",      "sg.act.hawkeye")
                InfoLine("Version",      "${BuildConfig.VERSION_NAME}  (build ${BuildConfig.VERSION_CODE})")
                InfoLine("Min Android",  "API 26  (Android 8.0 Oreo)")
                InfoLine("Target",       "API 36  (Android 16)")
                InfoLine("Architecture", "arm64-v8a · x86_64")
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Color(0xFF1E1E1E))
                InfoLine("App licence",  "Proprietary — all rights reserved")
                InfoLine("Model licence","Apache 2.0  (litert-community)")
            }}

            // ── Tech Stack ────────────────────────────────────────────────────
            item { CreditsCard("TECH STACK") {
                StackGroup("Platform") {
                    StackLine("Language",   "Kotlin 2.4")
                    StackLine("Runtime",    "Android API 36")
                    StackLine("Build",      "Gradle 8.11 · AGP 9.2")
                }
                Spacer(Modifier.height(8.dp))
                StackGroup("UI") {
                    StackLine("Framework",  "Jetpack Compose")
                    StackLine("Design",     "Material 3")
                    StackLine("State",      "ViewModel · StateFlow")
                }
                Spacer(Modifier.height(8.dp))
                StackGroup("AI / ML") {
                    StackLine("Inference",  "LiteRT 2.x  (custom NN)")
                    StackLine("LLM host",   "LiteRT-LM")
                    StackLine("Vision",     "MediaPipe Tasks Vision")
                    StackLine("OCR",        "ML Kit Text Recognition 16")
                    StackLine("Detection",  "ML Kit Object Detection 17")
                }
                Spacer(Modifier.height(8.dp))
                StackGroup("Voice") {
                    StackLine("Input",      "Android SpeechRecognizer")
                    StackLine("Output",     "Android TextToSpeech")
                    StackLine("Wake word",  "Two-phase state machine")
                }
                Spacer(Modifier.height(8.dp))
                StackGroup("Scripting") {
                    StackLine("Runtime",    "Chaquopy 17.0  (Python 3)")
                    StackLine("Package",    "NumPy  (stat calculations)")
                }
            }}

            // ── AI Models ─────────────────────────────────────────────────────
            item { CreditsCard("AI MODELS") {
                ModelInfoBlock(
                    name    = "Gemma 4 E2B",
                    badge   = "LLM",
                    badgeColor = Color(0xFF4A90E2),
                    rows = listOf(
                        "Source"    to "litert-community / HuggingFace",
                        "File"      to "model.litertlm  (~2.58 GB)",
                        "Format"    to "LiteRT-LM  (.litertlm)",
                        "Precision" to "On-device  ·  no cloud",
                        "Licence"   to "Apache 2.0",
                        "Use"       to "Code generation · Suggestions"
                    )
                )
                Spacer(Modifier.height(14.dp))
                ModelInfoBlock(
                    name    = "Intent Classifier",
                    badge   = "RULES",
                    badgeColor = AccentGreen,
                    rows = listOf(
                        "Type"   to "Rule-based  ·  no model file",
                        "Cost"   to "Zero AI cost — runs instantly",
                        "Use"    to "Routes voice commands to handlers"
                    )
                )
                Spacer(Modifier.height(14.dp))
                ModelInfoBlock(
                    name    = "Python Runtime",
                    badge   = "SCRIPT",
                    badgeColor = Color(0xFFF5A623),
                    rows = listOf(
                        "Host"    to "Chaquopy 17.0",
                        "Version" to "Python 3  (embedded in APK)",
                        "Use"     to "Execute Gemma-generated code"
                    )
                )
            }}

            // ── Open-source notices ───────────────────────────────────────────
            item { CreditsCard("OPEN-SOURCE") {
                OssLine("LiteRT",                    "Apache 2.0",  "Google")
                OssLine("LiteRT-LM",                 "Apache 2.0",  "Google")
                OssLine("Gemma 4 E2B weights",       "Apache 2.0",  "litert-community")
                OssLine("MediaPipe Tasks",            "Apache 2.0",  "Google")
                OssLine("ML Kit",                    "Apache 2.0",  "Google")
                OssLine("Chaquopy",                  "MIT",         "Chaquopy Ltd")
                OssLine("Jetpack Compose",           "Apache 2.0",  "Google")
                OssLine("Kotlin",                    "Apache 2.0",  "JetBrains")
            }}

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

// ── Credits composables ───────────────────────────────────────────────────────

@Composable
private fun CreditsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 2.sp,
            fontSize = 10.sp,
            color = Color(0xFF555555),
            modifier = Modifier.padding(bottom = 6.dp, start = 4.dp)
        )
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF111118))
        ) {
            Column(Modifier.padding(16.dp)) { content() }
        }
    }
}

@Composable
private fun CreatorRow(name: String, role: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = AccentGreen.copy(alpha = 0.15f),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    name.first().toString(),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentGreen
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(name, fontWeight = FontWeight.SemiBold, color = Color(0xFFEEEEEE))
            Text(role, style = MaterialTheme.typography.bodySmall, color = AccentGreen)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFF666666))
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = Color(0xFF666666))
        Text(value, fontSize = 12.sp, color = Color(0xFFAAAAAA), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StackGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title.uppercase(),
        fontSize = 10.sp,
        letterSpacing = 1.sp,
        color = Color(0xFF444444),
        modifier = Modifier.padding(bottom = 4.dp)
    )
    Column { content() }
}

@Composable
private fun StackLine(key: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(key, fontSize = 12.sp, color = Color(0xFF666666))
        Text(value, fontSize = 12.sp, color = Color(0xFFCCCCCC))
    }
}

@Composable
private fun ModelInfoBlock(
    name: String,
    badge: String,
    badgeColor: Color,
    rows: List<Pair<String, String>>,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontWeight = FontWeight.SemiBold, color = Color(0xFFEEEEEE), modifier = Modifier.weight(1f))
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = badgeColor.copy(alpha = 0.18f)
        ) {
            Text(
                badge,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp,
                color = badgeColor,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    rows.forEach { (k, v) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(k, fontSize = 11.sp, color = Color(0xFF555555), modifier = Modifier.width(72.dp))
            Text(v, fontSize = 11.sp, color = Color(0xFF999999))
        }
    }
}

@Composable
private fun OssLine(library: String, licence: String, author: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(library, fontSize = 12.sp, color = Color(0xFFBBBBBB))
            Text(author, fontSize = 10.sp, color = Color(0xFF555555))
        }
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = Color(0xFF1A2A1A)
        ) {
            Text(
                licence,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = AccentGreen,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
    }
    HorizontalDivider(color = Color(0xFF181818))
}

@Composable
private fun CreditLine(role: String, name: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(role, fontSize = 13.sp, color = Color(0xFF555555))
        Text(name, fontSize = 13.sp, color = Color(0xFFAAAAAA), fontWeight = FontWeight.Medium)
    }
    HorizontalDivider(color = Color(0xFF1E1E1E))
}

// ── Status chip ───────────────────────────────────────────────────────────────

@Composable
private fun StatusChip(active: Boolean, modelState: ModelManager.LoadState) {
    val (label, color) = when {
        active -> "● ACTIVE" to AccentGreen
        modelState is ModelManager.LoadState.Ready        -> "● READY" to Color(0xFF4A90E2)
        modelState is ModelManager.LoadState.Downloading  -> "↓ DOWNLOADING" to Color(0xFFF5A623)
        modelState is ModelManager.LoadState.Loading      -> "◌ LOADING" to Color(0xFFF5A623)
        modelState is ModelManager.LoadState.Error        -> "✕ ERROR" to Color(0xFFE53935)
        else -> "○ IDLE" to Color(0xFF555555)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = color.copy(alpha = 0.15f)
    ) {
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 2.sp,
            color = color,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
    }
}

// ── Menu button ───────────────────────────────────────────────────────────────

@Composable
private fun MenuButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) AccentGreen.copy(alpha = 0.12f) else Color.Transparent,
            contentColor   = if (primary) AccentGreen else Color(0xFFCCCCCC),
            disabledContainerColor = Color.Transparent,
            disabledContentColor   = Color(0xFF444444)
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (!enabled) Color(0xFF333333)
            else if (primary) AccentGreen.copy(alpha = 0.7f)
            else Color(0xFF555555)
        )
    ) {
        Icon(icon, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, fontSize = 13.sp)
    }
}

// ── Shared ────────────────────────────────────────────────────────────────────

private val AccentGreen = Color(0xFF4CAF50)
