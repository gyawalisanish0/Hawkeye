package sg.act.hawkeye

import android.Manifest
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sg.act.hawkeye.ai.ModelManager
import sg.act.hawkeye.ui.theme.HawkeyeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var pendingProjectionCode = 0
    private var pendingProjectionData: Intent? = null

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            pendingProjectionCode = result.resultCode
            pendingProjectionData = result.data
            viewModel.startCompanion(pendingProjectionCode, pendingProjectionData!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HawkeyeTheme {
                HawkeyeApp(
                    viewModel = viewModel,
                    onRequestProjection = {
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

private enum class Screen { MENU, OPTIONS, CREDITS }

@Composable
private fun HawkeyeApp(
    viewModel: MainViewModel,
    onRequestProjection: () -> Unit,
    onStopCompanion: () -> Unit,
    onExit: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf(Screen.MENU) }

    BackHandler(enabled = screen != Screen.MENU) { screen = Screen.MENU }

    when (screen) {
        Screen.MENU -> MainMenuScreen(
            companionActive = uiState.companionActive,
            modelState = modelState,
            allPermissionsGranted = uiState.allPermissionsGranted,
            onStart = {
                if (uiState.companionActive) onStopCompanion()
                else onRequestProjection()
            },
            onOptions = { screen = Screen.OPTIONS },
            onCredits = { screen = Screen.CREDITS },
            onExit = onExit
        )

        Screen.OPTIONS -> OptionsScreen(
            viewModel = viewModel,
            uiState = uiState,
            onBack = { screen = Screen.MENU }
        )

        Screen.CREDITS -> CreditsScreen(onBack = { screen = Screen.MENU })
    }
}

// ── Main menu ─────────────────────────────────────────────────────────────────

@Composable
private fun MainMenuScreen(
    companionActive: Boolean,
    modelState: ModelManager.LoadState,
    allPermissionsGranted: Boolean,
    onStart: () -> Unit,
    onOptions: () -> Unit,
    onCredits: () -> Unit,
    onExit: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A0A0F), Color(0xFF0D1A0D))
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))

            // Title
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

            Spacer(Modifier.height(8.dp))
            StatusChip(companionActive, modelState)

            Spacer(Modifier.weight(1f))

            // Menu buttons
            val startLabel = if (companionActive) "STOP" else "START"
            val startEnabled = allPermissionsGranted &&
                    modelState is ModelManager.LoadState.Ready || companionActive
            MenuButton(startLabel, Icons.Default.PlayArrow, enabled = startEnabled, primary = true, onClick = onStart)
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

@Composable
private fun StatusChip(active: Boolean, modelState: ModelManager.LoadState) {
    val (label, color) = when {
        active -> "● ACTIVE" to AccentGreen
        modelState is ModelManager.LoadState.Ready -> "● READY" to Color(0xFF4A90E2)
        modelState is ModelManager.LoadState.Downloading -> "↓ DOWNLOADING" to Color(0xFFF5A623)
        modelState is ModelManager.LoadState.Loading -> "◌ LOADING" to Color(0xFFF5A623)
        modelState is ModelManager.LoadState.Error -> "✕ ERROR" to Color(0xFFE53935)
        else -> "○ IDLE" to Color(0xFF555555)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = color.copy(alpha = 0.15f),
        modifier = Modifier.padding(top = 12.dp)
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
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        shape = RoundedCornerShape(4.dp),
        colors = OutlinedButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) AccentGreen.copy(alpha = 0.12f) else Color.Transparent,
            contentColor = if (primary) AccentGreen else Color(0xFFCCCCCC),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0xFF444444)
        ),
        border = ButtonDefaults.outlinedButtonBorder(enabled).let {
            androidx.compose.foundation.BorderStroke(
                1.dp,
                if (!enabled) Color(0xFF333333)
                else if (primary) AccentGreen.copy(alpha = 0.7f)
                else Color(0xFF555555)
            )
        }
    ) {
        Icon(icon, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, fontSize = 13.sp)
    }
}

// ── Options screen ────────────────────────────────────────────────────────────

@Composable
private fun OptionsScreen(
    viewModel: MainViewModel,
    uiState: MainViewModel.UiState,
    onBack: () -> Unit,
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
                            MainViewModel.CompanionMode.AUTO -> "Rule-based routing — Gemma only when needed"
                            MainViewModel.CompanionMode.SUGGEST -> "Always suggest, never execute gestures"
                            MainViewModel.CompanionMode.ACT -> "Execute when confident, suggest otherwise"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF888888)
                    )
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
        MainViewModel.EntryType.ACTION -> Color(0xFF1A2A1A) to Icons.Default.TouchApp
        MainViewModel.EntryType.CODE_RESULT -> Color(0xFF1A1A2A) to Icons.Default.Code
        MainViewModel.EntryType.SUGGESTION -> Color(0xFF1A1A1A) to Icons.Default.Lightbulb
        MainViewModel.EntryType.ERROR -> Color(0xFF2A1A1A) to Icons.Default.ErrorOutline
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

// ── Credits screen ────────────────────────────────────────────────────────────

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("HAWKEYE", fontSize = 32.sp, fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, color = AccentGreen)
            Spacer(Modifier.height(4.dp))
            Text("AI Gaming Companion", fontSize = 13.sp, color = Color(0xFF888888))
            Spacer(Modifier.height(40.dp))

            CreditLine("Built with", "LiteRT + Gemma 4 E2B")
            CreditLine("OCR", "ML Kit Text Recognition")
            CreditLine("Vision", "MediaPipe Tasks")
            CreditLine("Scripting", "Chaquopy · Python 3")
            CreditLine("UI", "Jetpack Compose")

            Spacer(Modifier.height(48.dp))
            Text(
                "\"See everything.\nDo anything.\"\n",
                fontSize = 14.sp,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                color = Color(0xFF555555),
                textAlign = TextAlign.Center,
                lineHeight = 22.sp
            )
            Text("v${BuildConfig.VERSION_NAME}", fontSize = 11.sp, color = Color(0xFF3A3A3A))
        }
    }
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

// ── Shared ────────────────────────────────────────────────────────────────────

private val AccentGreen = Color(0xFF4CAF50)
