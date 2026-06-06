package com.hawkeye.app.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TextBlock(
    val text: String,
    val bounds: Rect,
    val confidence: Float
)

/**
 * On-device OCR via ML Kit — no model download, no training.
 * Reads any text visible on the game screen (damage numbers,
 * HP values, item names, dialogue, UI labels).
 */
object GameTextRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognize(bitmap: Bitmap): List<TextBlock> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val blocks = result.textBlocks.flatMap { block ->
                        block.lines.mapNotNull { line ->
                            val bounds = line.boundingBox ?: return@mapNotNull null
                            TextBlock(
                                text = line.text.trim(),
                                bounds = bounds,
                                confidence = line.confidence ?: 1f
                            )
                        }
                    }
                    cont.resume(blocks)
                }
                .addOnFailureListener { cont.resumeWithException(it) }
        }

    /** Extract all numeric values found on screen (HP, damage, scores). */
    fun extractNumbers(blocks: List<TextBlock>): List<Pair<Int, Rect>> =
        blocks.mapNotNull { block ->
            val digits = block.text.filter { it.isDigit() || it == ',' }
                .replace(",", "")
            digits.toIntOrNull()?.let { it to block.bounds }
        }

    /** Find a specific label (e.g. "HP", "MP", "ATK") and return its value. */
    fun findLabel(blocks: List<TextBlock>, label: String): String? {
        val upper = label.uppercase()
        return blocks
            .firstOrNull { it.text.uppercase().contains(upper) }
            ?.text
    }
}
