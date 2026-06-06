package com.hawkeye.app.execution

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Decoupled bus between ActionExecutor and the canvas overlay.
 * ActionExecutor emits here; CanvasOverlayService collects and renders.
 */
object ActionEventBus {

    private val _events = MutableSharedFlow<ActionEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ActionEvent> = _events

    fun emit(event: ActionEvent) {
        _events.tryEmit(event)
    }

    sealed class ActionEvent {
        /** Normalized screen coordinates [0.0 – 1.0] */
        data class Tap(val normX: Float, val normY: Float) : ActionEvent()
        data class Swipe(
            val normX1: Float, val normY1: Float,
            val normX2: Float, val normY2: Float,
            val durationMs: Long = 300L
        ) : ActionEvent()
        data class LongPress(val normX: Float, val normY: Float) : ActionEvent()
    }
}
