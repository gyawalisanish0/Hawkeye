package com.hawkeye.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.hawkeye.app.vision.ColorAnalyzer
import com.hawkeye.app.vision.ColorRegion
import com.hawkeye.app.vision.GameTextRecognizer
import com.hawkeye.app.vision.TextBlock
import com.hawkeye.app.vision.UIElement
import com.hawkeye.app.vision.UIElementFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * Orchestrates all three vision modules:
 *  - ML Kit OCR      → text blocks (HP values, labels, dialogue)
 *  - ColorAnalyzer   → dominant color regions (bars, spheres, indicators)
 *  - UIElementFinder → UI element detections (buttons, bars, skills)
 *
 * Also runs the custom NN scene classifier once it's trained.
 * Until then, scene is inferred from detected text + UI heuristics.
 */
class ScreenAnalyzer(private val context: Context) {

    suspend fun initialize() {
        // No model to load — ML Kit + color analysis initialize lazily
        Log.i(TAG, "ScreenAnalyzer ready (ML Kit OCR + ColorAnalyzer + UIElementFinder)")
    }

    suspend fun analyze(bitmap: Bitmap): GameState = withContext(Dispatchers.Default) {
        // Run all three analyses concurrently
        val textDeferred = async(Dispatchers.Main) {
            // ML Kit requires Main thread for task dispatch
            runCatching { GameTextRecognizer.recognize(bitmap) }.getOrElse {
                Log.w(TAG, "OCR failed: ${it.message}")
                emptyList()
            }
        }
        val colorDeferred = async {
            runCatching { ColorAnalyzer.analyze(bitmap) }.getOrElse { emptyList() }
        }

        val textBlocks = textDeferred.await()
        val colorRegions = colorDeferred.await()

        val uiElements = runCatching {
            UIElementFinder.detect(bitmap, colorRegions)
        }.getOrElse {
            Log.w(TAG, "UI detection failed: ${it.message}")
            emptyList()
        }

        val scene = inferScene(textBlocks, uiElements)

        GameState(
            scene = scene,
            confidence = 1f,
            textBlocks = textBlocks,
            colorRegions = colorRegions,
            uiElements = uiElements
        )
    }

    fun release() {
        // ML Kit client is managed by the SDK — no manual cleanup needed
        Log.i(TAG, "ScreenAnalyzer released")
    }

    /**
     * Infer game scene from text + UI signals while the custom NN is not yet trained.
     * Replace this with the LiteRT model call once you have a trained model.
     */
    private fun inferScene(texts: List<TextBlock>, ui: List<UIElement>): String {
        val allText = texts.joinToString(" ") { it.text }.uppercase()
        val hasHPBar = ui.any { it.type == com.hawkeye.app.vision.UIElementType.HP_BAR }

        return when {
            "GAME OVER" in allText || "DEFEAT" in allText -> "game_over"
            "VICTORY" in allText || "CLEAR" in allText    -> "stage_clear"
            "LOADING" in allText                           -> "loading"
            hasHPBar && ui.any { it.type == com.hawkeye.app.vision.UIElementType.SKILL_ICON }
                                                           -> "combat"
            "INVENTORY" in allText || "ITEMS" in allText  -> "inventory"
            "SHOP" in allText || "BUY" in allText         -> "shop"
            "MAP" in allText || "STAGE" in allText        -> "map"
            ui.any { it.type == com.hawkeye.app.vision.UIElementType.DIALOG }
                                                           -> "cutscene"
            else                                           -> "in_game"
        }
    }

    data class GameState(
        val scene: String,
        val confidence: Float,
        // Rich vision data available to Gemma + the pipeline
        val textBlocks: List<TextBlock> = emptyList(),
        val colorRegions: List<ColorRegion> = emptyList(),
        val uiElements: List<UIElement> = emptyList()
    ) {
        companion object {
            val Unknown = GameState("unknown", 0f)
        }

        /** Convenience: all visible text joined into a single string. */
        val allText: String get() = textBlocks.joinToString(" ") { it.text }

        /** Numbers visible on screen (HP, damage, scores, etc.). */
        val numbers: List<Int> get() = GameTextRecognizer.extractNumbers(textBlocks).map { it.first }
    }

    companion object {
        private const val TAG = "ScreenAnalyzer"
    }
}
