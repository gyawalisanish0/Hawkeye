package com.hawkeye.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hawkeye.app.ai.ModelManager
import com.hawkeye.app.ui.theme.HawkeyeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HawkeyeTheme {
                HawkeyeScreen(viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HawkeyeScreen(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "HAWKEYE",
                            fontWeight = FontWeight.Black,
                            letterSpacing = 4.sp
                        )
                        Spacer(Modifier.width(10.dp))
                        StatusDot(active = uiState.companionActive)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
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
            item { ModelStatusCard(modelState) }
            item { EnableCard(uiState.companionActive, modelState, viewModel) }
            item { ModeCard(uiState.mode, viewModel) }
            if (uiState.recentActivity.isNotEmpty()) {
                item {
                    Text(
                        "Recent Activity",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(uiState.recentActivity) { entry ->
                    ActivityCard(entry)
                }
            }
        }
    }
}

// ── Cards ─────────────────────────────────────────────────────────────────────

@Composable
private fun ModelStatusCard(state: ModelManager.LoadState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("AI Models", style = MaterialTheme.typography.titleMedium)
            when (state) {
                is ModelManager.LoadState.Idle ->
                    ModelRow("Models", Icons.Default.HourglassEmpty, "Idle", Color.Gray)
                is ModelManager.LoadState.Loading -> {
                    ModelRow("Loading", Icons.Default.Sync, state.message, MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is ModelManager.LoadState.Ready -> {
                    ModelRow("Mini NN", Icons.Default.Psychology, "Ready", Color(0xFF4CAF50))
                    ModelRow("Gemma 4", Icons.Default.AutoAwesome, "Ready", Color(0xFF4CAF50))
                    ModelRow("Python", Icons.Default.Code, "Ready", Color(0xFF4CAF50))
                }
                is ModelManager.LoadState.Error ->
                    ModelRow("Error", Icons.Default.ErrorOutline, state.message, MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ModelRow(label: String, icon: ImageVector, status: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(status, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

@Composable
private fun EnableCard(
    active: Boolean,
    modelState: ModelManager.LoadState,
    viewModel: MainViewModel
) {
    val ready = modelState is ModelManager.LoadState.Ready
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (active)
                MaterialTheme.colorScheme.primaryContainer
            else
                MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (active) "Companion Active" else "Companion Inactive",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (active) "Watching the game…" else if (ready) "Tap to start" else "Waiting for models…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = active,
                onCheckedChange = { viewModel.setCompanionActive(it) },
                enabled = ready
            )
        }
    }
}

@Composable
private fun ModeCard(mode: MainViewModel.CompanionMode, viewModel: MainViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Mode", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MainViewModel.CompanionMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { viewModel.setMode(m) },
                        label = { Text(m.name) },
                        leadingIcon = if (mode == m) {
                            { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }
                        } else null
                    )
                }
            }
            Text(
                when (mode) {
                    MainViewModel.CompanionMode.AUTO ->
                        "Mini NN decides — Gemma only called when needed"
                    MainViewModel.CompanionMode.SUGGEST ->
                        "Always show a suggestion, never execute actions"
                    MainViewModel.CompanionMode.ACT ->
                        "Execute actions when confident, suggest otherwise"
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
        MainViewModel.EntryType.ACTION ->
            MaterialTheme.colorScheme.secondaryContainer to Icons.Default.TouchApp
        MainViewModel.EntryType.CODE_RESULT ->
            MaterialTheme.colorScheme.tertiaryContainer to Icons.Default.Code
        MainViewModel.EntryType.SUGGESTION ->
            MaterialTheme.colorScheme.surfaceVariant to Icons.Default.Lightbulb
        MainViewModel.EntryType.ERROR ->
            MaterialTheme.colorScheme.errorContainer to Icons.Default.ErrorOutline
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bg)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, modifier = Modifier.size(16.dp).padding(top = 2.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    "\"${entry.command}\"",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    entry.result,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (entry.type == MainViewModel.EntryType.CODE_RESULT)
                        FontFamily.Monospace else FontFamily.Default
                )
            }
        }
    }
}

// ── Helpers ───────────────────────────────────────────────────────────────────

@Composable
private fun StatusDot(active: Boolean) {
    Box(
        Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF4CAF50) else Color(0xFFBDBDBD))
    )
}
