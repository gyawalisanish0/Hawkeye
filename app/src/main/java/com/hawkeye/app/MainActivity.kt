package com.hawkeye.app

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hawkeye.app.ai.ModelManager
import com.hawkeye.app.ui.theme.HawkeyeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    // MediaProjection result — held until companion starts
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
                HawkeyeScreen(
                    viewModel = viewModel,
                    onRequestProjection = {
                        val mpm = getSystemService(MediaProjectionManager::class.java)
                        projectionLauncher.launch(mpm.createScreenCaptureIntent())
                    },
                    onStopCompanion = viewModel::stopCompanion
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }
}

// ── Root screen ───────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HawkeyeScreen(
    viewModel: MainViewModel,
    onRequestProjection: () -> Unit,
    onStopCompanion: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Permission launchers
    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("HAWKEYE", fontWeight = FontWeight.Black, letterSpacing = 4.sp)
                        StatusDot(uiState.companionActive)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item {
                ModelStatusCard(
                    state = modelState,
                    savedToken = viewModel.getHfToken(),
                    onTokenSave = viewModel::setHfToken,
                )
            }

            item {
                PermissionsCard(
                    state = uiState,
                    onGrantAudio = { audioLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    onGrantOverlay = {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"))
                        )
                    },
                    onGrantAccessibility = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onGrantNotification = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                )
            }

            item {
                EnableCard(
                    active = uiState.companionActive,
                    ready = modelState is ModelManager.LoadState.Ready && uiState.allPermissionsGranted,
                    onToggle = { enable ->
                        if (enable) onRequestProjection() else onStopCompanion()
                    }
                )
            }

            item { ModeCard(uiState.mode, viewModel::setMode) }

            if (uiState.recentActivity.isNotEmpty()) {
                item {
                    Text(
                        "Recent Activity",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(uiState.recentActivity) { ActivityCard(it) }
            }
        }
    }
}

// ── Cards ─────────────────────────────────────────────────────────────────────

@Composable
private fun ModelStatusCard(
    state: ModelManager.LoadState,
    savedToken: String,
    onTokenSave: (String) -> Unit,
) {
    var showTokenSheet by remember { mutableStateOf(false) }
    // Pre-populate token field when sheet opens
    var tokenField by remember(showTokenSheet) { mutableStateOf(savedToken) }

    if (showTokenSheet) {
        HfTokenSheet(
            initial = tokenField,
            onDismiss = { showTokenSheet = false },
            onSave = { t -> onTokenSave(t); showTokenSheet = false }
        )
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI Models", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { showTokenSheet = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.VpnKey, "HuggingFace token", modifier = Modifier.size(18.dp))
                }
            }
            when (state) {
                is ModelManager.LoadState.Idle ->
                    ModelRow("Models", Icons.Default.HourglassEmpty, "Idle", Color.Gray)

                is ModelManager.LoadState.Loading -> {
                    ModelRow("Loading", Icons.Default.Sync, state.message, MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                is ModelManager.LoadState.Downloading -> {
                    val label = if (state.totalMb > 0)
                        "${state.downloadedMb} / ${state.totalMb} MB"
                    else
                        "${state.downloadedMb} MB downloaded"
                    ModelRow("Gemma 3n E2B", Icons.Default.Download, label, MaterialTheme.colorScheme.primary)
                    if (state.progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }

                is ModelManager.LoadState.NeedsToken -> {
                    ModelRow(
                        "Model Required",
                        Icons.Default.VpnKey,
                        "Enter HuggingFace token to download",
                        MaterialTheme.colorScheme.tertiary
                    )
                    Button(
                        onClick = { showTokenSheet = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Enter HuggingFace Token") }
                }

                is ModelManager.LoadState.Ready -> {
                    ModelRow("Intent Classifier", Icons.Default.Psychology, "Ready", okColor)
                    ModelRow("Gemma 3n E2B", Icons.Default.AutoAwesome, "Ready", okColor)
                    ModelRow("Python Runtime", Icons.Default.Code, "Ready", okColor)
                }

                is ModelManager.LoadState.Error ->
                    ModelRow("Error", Icons.Default.ErrorOutline, state.message, MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HfTokenSheet(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var token by remember { mutableStateOf(initial) }
    var hidden by remember { mutableStateOf(true) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("HuggingFace Token", style = MaterialTheme.typography.titleMedium)
            Text(
                "Required to download the gated Gemma 3n E2B model. " +
                "Generate a token at huggingface.co/settings/tokens (read scope is enough).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("hf_...") },
                singleLine = true,
                visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
                trailingIcon = {
                    IconButton(onClick = { hidden = !hidden }) {
                        Icon(
                            if (hidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = null
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onSave(token) },
                enabled = token.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save & Download") }
        }
    }
}

@Composable
private fun PermissionsCard(
    state: MainViewModel.UiState,
    onGrantAudio: () -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantAccessibility: () -> Unit,
    onGrantNotification: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Permissions", style = MaterialTheme.typography.titleMedium)
            PermRow("Microphone", Icons.Default.Mic, state.hasAudio, onGrantAudio)
            PermRow("Overlay (HUD)", Icons.Default.Layers, state.hasOverlay, onGrantOverlay)
            PermRow("Accessibility", Icons.Default.Accessibility, state.hasAccessibility, onGrantAccessibility)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                PermRow("Notifications", Icons.Default.Notifications, state.hasNotification, onGrantNotification)
        }
    }
}

@Composable
private fun ModelRow(label: String, icon: ImageVector, status: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(status, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

@Composable
private fun PermRow(label: String, icon: ImageVector, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (granted) okColor else MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (!granted) {
            TextButton(onClick = onGrant, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("Grant", style = MaterialTheme.typography.labelSmall)
            }
        } else {
            Icon(Icons.Default.Check, null, tint = okColor, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EnableCard(active: Boolean, ready: Boolean, onToggle: (Boolean) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (active) "Companion Active" else "Companion Inactive",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
                )
                Text(
                    when {
                        active -> "Listening — say a command"
                        !ready -> "Grant permissions & wait for model to load"
                        else -> "Tap to start"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = active, onCheckedChange = onToggle, enabled = ready || active)
        }
    }
}

@Composable
private fun ModeCard(mode: MainViewModel.CompanionMode, onMode: (MainViewModel.CompanionMode) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Mode", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MainViewModel.CompanionMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { onMode(m) },
                        label = { Text(m.name) },
                        leadingIcon = if (mode == m) { { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) } } else null
                    )
                }
            }
            Text(
                when (mode) {
                    MainViewModel.CompanionMode.AUTO -> "Mini NN routes — Gemma only when needed"
                    MainViewModel.CompanionMode.SUGGEST -> "Always suggest, never execute gestures"
                    MainViewModel.CompanionMode.ACT -> "Execute when confident, suggest otherwise"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActivityCard(entry: MainViewModel.ActivityEntry) {
    val (bg, icon) = when (entry.type) {
        MainViewModel.EntryType.ACTION -> MaterialTheme.colorScheme.secondaryContainer to Icons.Default.TouchApp
        MainViewModel.EntryType.CODE_RESULT -> MaterialTheme.colorScheme.tertiaryContainer to Icons.Default.Code
        MainViewModel.EntryType.SUGGESTION -> MaterialTheme.colorScheme.surfaceVariant to Icons.Default.Lightbulb
        MainViewModel.EntryType.ERROR -> MaterialTheme.colorScheme.errorContainer to Icons.Default.ErrorOutline
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, Modifier.size(16.dp).padding(top = 2.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text("\"${entry.command}\"", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(
                    entry.result,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (entry.type == MainViewModel.EntryType.CODE_RESULT) FontFamily.Monospace else FontFamily.Default
                )
            }
        }
    }
}

@Composable
private fun StatusDot(active: Boolean) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(if (active) okColor else Color(0xFFBDBDBD)))
}

private val okColor = Color(0xFF4CAF50)
