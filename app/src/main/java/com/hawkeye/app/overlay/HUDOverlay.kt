package com.hawkeye.app.overlay

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Minimal translucent HUD chip rendered over the game via WindowManager.
 * Auto-hides after [AUTO_HIDE_MS] ms of no new content.
 */
@Composable
fun HUDOverlay(textFlow: StateFlow<String>) {
    val text by textFlow.collectAsState()
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(text) {
        if (text.isNotBlank()) {
            visible = true
            delay(AUTO_HIDE_MS)
            visible = false
        }
    }

    AnimatedVisibility(
        visible = visible && text.isNotBlank(),
        enter = fadeIn() + slideInVertically(),
        exit = fadeOut() + slideOutVertically()
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .background(
                    color = Color(0xCC000000),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = text,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp
            )
        }
    }
}

private const val AUTO_HIDE_MS = 5_000L
