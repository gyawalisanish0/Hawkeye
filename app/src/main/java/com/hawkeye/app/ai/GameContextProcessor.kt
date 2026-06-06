package com.hawkeye.app.ai

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.flow.Flow

/**
 * Orchestrates the full pipeline:
 *   Screen bitmap + voice command → GameState → GemmaEngine → CompanionResponse
 */
class GameContextProcessor(
    private val screenAnalyzer: ScreenAnalyzer,
    private val gemmaEngine: GemmaEngine
) {

    suspend fun analyze(bitmap: Bitmap): ScreenAnalyzer.GameState {
        return screenAnalyzer.analyze(bitmap).also {
            Log.d(TAG, "Scene detected: ${it.scene} (${(it.confidence * 100).toInt()}%)")
        }
    }

    fun processCommand(
        command: String,
        gameState: ScreenAnalyzer.GameState
    ): Flow<String> = gemmaEngine.processCommand(command, gameState)

    suspend fun processCommandBlocking(
        command: String,
        gameState: ScreenAnalyzer.GameState
    ): GemmaEngine.CompanionResponse = gemmaEngine.processCommandBlocking(command, gameState)

    companion object {
        private const val TAG = "GameContextProcessor"
    }
}
