package com.hawkeye.app.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class UIElementType {
    BUTTON, HP_BAR, MANA_BAR, SKILL_ICON,
    MENU, DIALOG, INVENTORY_SLOT, UNKNOWN
}

data class UIElement(
    val type: UIElementType,
    val bounds: Rect,
    val confidence: Float,
    val label: String = ""
)

/**
 * UI element detection combining:
 * 1. ML Kit Object Detection — generic region proposals
 * 2. Color heuristics — identify HP/MP bars by color + aspect ratio
 * 3. Screen-zone heuristics — skill icons bottom, menu top, etc.
 *
 * No model training required.
 */
object UIElementFinder {

    private val detector by lazy {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(options)
    }

    suspend fun detect(bitmap: Bitmap, colorRegions: List<ColorRegion> = emptyList()): List<UIElement> {
        val mlkitElements = runMlKit(bitmap)
        val heuristicElements = applyHeuristics(bitmap, colorRegions)

        // Merge — heuristics override overlapping ML Kit results
        return mergeResults(mlkitElements, heuristicElements)
    }

    private suspend fun runMlKit(bitmap: Bitmap): List<UIElement> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            detector.process(image)
                .addOnSuccessListener { objects ->
                    val elements = objects.mapNotNull { obj ->
                        val bounds = obj.boundingBox
                        val label = obj.labels.maxByOrNull { it.confidence }
                        UIElement(
                            type = classifyByLabel(label?.text),
                            bounds = bounds,
                            confidence = label?.confidence ?: 0.5f,
                            label = label?.text ?: ""
                        )
                    }
                    cont.resume(elements)
                }
                .addOnFailureListener { cont.resumeWithException(it) }
        }

    /**
     * Color + geometry heuristics that don't need any ML model.
     * These are reliable because game UI has consistent design patterns.
     */
    private fun applyHeuristics(bitmap: Bitmap, colorRegions: List<ColorRegion>): List<UIElement> {
        val elements = mutableListOf<UIElement>()
        val w = bitmap.width
        val h = bitmap.height

        // HP bars: wide horizontal red/green region in top 30% of screen
        colorRegions
            .filter { it.color == GameColor.RED || it.color == GameColor.GREEN }
            .filter { it.bounds.top < h * 0.3f }
            .filter { aspectRatio(it.bounds) > 3f }
            .forEach { region ->
                elements += UIElement(
                    type = if (region.color == GameColor.RED) UIElementType.HP_BAR
                           else UIElementType.MANA_BAR,
                    bounds = region.bounds,
                    confidence = region.dominance
                )
            }

        // Mana/MP bars: wide horizontal blue region
        colorRegions
            .filter { it.color == GameColor.BLUE || it.color == GameColor.CYAN }
            .filter { it.bounds.top < h * 0.3f }
            .filter { aspectRatio(it.bounds) > 3f }
            .forEach { region ->
                elements += UIElement(UIElementType.MANA_BAR, region.bounds, region.dominance)
            }

        // Skill icons: roughly square regions in bottom 25% of screen
        colorRegions
            .filter { it.bounds.top > h * 0.75f }
            .filter { aspectRatio(it.bounds) in 0.7f..1.4f }
            .filter { it.bounds.width() in (w / 12)..(w / 5) }
            .forEach { region ->
                elements += UIElement(UIElementType.SKILL_ICON, region.bounds, region.dominance)
            }

        return elements
    }

    private fun classifyByLabel(label: String?): UIElementType = when {
        label == null -> UIElementType.UNKNOWN
        label.contains("button", ignoreCase = true) -> UIElementType.BUTTON
        label.contains("text", ignoreCase = true) -> UIElementType.DIALOG
        label.contains("icon", ignoreCase = true) -> UIElementType.SKILL_ICON
        else -> UIElementType.UNKNOWN
    }

    private fun aspectRatio(r: Rect): Float =
        if (r.height() == 0) 0f else r.width().toFloat() / r.height()

    private fun mergeResults(
        mlkit: List<UIElement>,
        heuristic: List<UIElement>
    ): List<UIElement> {
        val result = heuristic.toMutableList()
        mlkit.forEach { mk ->
            val overlaps = result.any { iou(it.bounds, mk.bounds) > 0.4f }
            if (!overlaps) result += mk
        }
        return result
    }

    private fun iou(a: Rect, b: Rect): Float {
        val inter = Rect()
        if (!inter.setIntersect(a, b)) return 0f
        val interArea = inter.width() * inter.height().toFloat()
        val unionArea = a.width() * a.height() + b.width() * b.height() - interArea
        return if (unionArea == 0f) 0f else interArea / unionArea
    }
}
