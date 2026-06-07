package sg.act.hawkeye.overlay

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import sg.act.hawkeye.execution.ActionEventBus
import sg.act.hawkeye.execution.ActionEventBus.ActionEvent
import kotlinx.coroutines.flow.collectLatest

// ── Indicator data classes ────────────────────────────────────────────────────

private data class TapIndicator(
    val x: Float, val y: Float,
    val id: Long = System.nanoTime()
)

private data class SwipeIndicator(
    val x1: Float, val y1: Float,
    val x2: Float, val y2: Float,
    val id: Long = System.nanoTime()
)

private data class LongPressIndicator(
    val x: Float, val y: Float,
    val id: Long = System.nanoTime()
)

// ── Main composable ───────────────────────────────────────────────────────────

/**
 * Full-screen transparent canvas overlay drawn over the game.
 * Renders animated tap ripples, swipe paths, and long-press pulses
 * as ActionExecutor fires gestures.
 *
 * Touch events pass through (FLAG_NOT_TOUCHABLE on the WindowManager params).
 */
@Composable
fun CanvasOverlay(modifier: Modifier = Modifier) {
    var taps by remember { mutableStateOf(listOf<TapIndicator>()) }
    var swipes by remember { mutableStateOf(listOf<SwipeIndicator>()) }
    var longPresses by remember { mutableStateOf(listOf<LongPressIndicator>()) }

    LaunchedEffect(Unit) {
        ActionEventBus.events.collectLatest { event ->
            when (event) {
                is ActionEvent.Tap -> {
                    taps = taps + TapIndicator(event.normX, event.normY)
                }
                is ActionEvent.Swipe -> {
                    swipes = swipes + SwipeIndicator(event.normX1, event.normY1,
                        event.normX2, event.normY2)
                }
                is ActionEvent.LongPress -> {
                    longPresses = longPresses + LongPressIndicator(event.normX, event.normY)
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        taps.forEach { tap ->
            TapRippleLayer(tap) { id -> taps = taps.filter { it.id != id } }
        }
        swipes.forEach { swipe ->
            SwipePathLayer(swipe) { id -> swipes = swipes.filter { it.id != id } }
        }
        longPresses.forEach { lp ->
            LongPressLayer(lp) { id -> longPresses = longPresses.filter { it.id != id } }
        }
    }
}

// ── Tap ripple ────────────────────────────────────────────────────────────────

@Composable
private fun TapRippleLayer(tap: TapIndicator, onDone: (Long) -> Unit) {
    val anim = remember(tap.id) { Animatable(0f) }
    LaunchedEffect(tap.id) {
        anim.animateTo(1f, animationSpec = tween(400, easing = FastOutSlowInEasing))
        onDone(tap.id)
    }
    val progress = anim.value
    Canvas(Modifier.fillMaxSize()) {
        val cx = tap.x * size.width
        val cy = tap.y * size.height
        val maxRadius = 48.dp.toPx()
        drawCircle(
            color = Color.Cyan.copy(alpha = (1f - progress) * 0.7f),
            radius = maxRadius * progress,
            center = Offset(cx, cy),
            style = Stroke(width = 3.dp.toPx())
        )
        drawCircle(
            color = Color.Cyan.copy(alpha = (1f - progress) * 0.9f),
            radius = 10.dp.toPx() * (1f - progress * 0.5f),
            center = Offset(cx, cy)
        )
    }
}

// ── Swipe path ────────────────────────────────────────────────────────────────

@Composable
private fun SwipePathLayer(swipe: SwipeIndicator, onDone: (Long) -> Unit) {
    val progress = remember(swipe.id) { Animatable(0f) }
    val alpha = remember(swipe.id) { Animatable(1f) }

    LaunchedEffect(swipe.id) {
        progress.animateTo(1f, animationSpec = tween(350, easing = LinearEasing))
        alpha.animateTo(0f, animationSpec = tween(250))
        onDone(swipe.id)
    }

    val curProgress = progress.value
    val a = alpha.value
    Canvas(Modifier.fillMaxSize()) {
        val x1 = swipe.x1 * size.width
        val y1 = swipe.y1 * size.height
        val x2 = swipe.x2 * size.width
        val y2 = swipe.y2 * size.height
        val curX = x1 + (x2 - x1) * curProgress
        val curY = y1 + (y2 - y1) * curProgress

        drawLine(
            color = Color.Yellow.copy(alpha = a * 0.85f),
            start = Offset(x1, y1),
            end = Offset(curX, curY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawArrowhead(Offset(x1, y1), Offset(curX, curY), Color.Yellow.copy(alpha = a))
        drawCircle(
            color = Color.Yellow.copy(alpha = a * 0.6f),
            radius = 6.dp.toPx(),
            center = Offset(x1, y1)
        )
    }
}

private fun DrawScope.drawArrowhead(from: Offset, to: Offset, color: Color) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
    if (len < 1f) return

    val ux = dx / len
    val uy = dy / len
    val arrowSize = 16.dp.toPx()
    val angle = 0.4f

    val left = Offset(
        to.x - arrowSize * (ux * kotlin.math.cos(angle) - uy * kotlin.math.sin(angle)).toFloat(),
        to.y - arrowSize * (uy * kotlin.math.cos(angle) + ux * kotlin.math.sin(angle)).toFloat()
    )
    val right = Offset(
        to.x - arrowSize * (ux * kotlin.math.cos(-angle) - uy * kotlin.math.sin(-angle)).toFloat(),
        to.y - arrowSize * (uy * kotlin.math.cos(-angle) + ux * kotlin.math.sin(-angle)).toFloat()
    )

    val path = Path().apply {
        moveTo(to.x, to.y)
        lineTo(left.x, left.y)
        moveTo(to.x, to.y)
        lineTo(right.x, right.y)
    }
    drawPath(path, color, style = Stroke(width = 3.dp.toPx(),
        cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// ── Long press pulse ──────────────────────────────────────────────────────────

@Composable
private fun LongPressLayer(lp: LongPressIndicator, onDone: (Long) -> Unit) {
    val pulse = remember(lp.id) { Animatable(0f) }
    LaunchedEffect(lp.id) {
        pulse.animateTo(1f, animationSpec = tween(700, easing = FastOutSlowInEasing))
        onDone(lp.id)
    }
    val p = pulse.value
    Canvas(Modifier.fillMaxSize()) {
        val cx = lp.x * size.width
        val cy = lp.y * size.height
        repeat(3) { i ->
            val ringProgress = ((p + i * 0.33f) % 1f)
            drawCircle(
                color = Color.Magenta.copy(alpha = (1f - ringProgress) * 0.5f),
                radius = 56.dp.toPx() * ringProgress,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
        }
        drawCircle(
            color = Color.Magenta.copy(alpha = 0.8f * (1f - p)),
            radius = 8.dp.toPx(),
            center = Offset(cx, cy)
        )
    }
}
