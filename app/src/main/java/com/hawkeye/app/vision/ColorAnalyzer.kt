package com.hawkeye.app.vision

import android.graphics.Bitmap
import android.graphics.Rect

enum class GameColor {
    RED, ORANGE, YELLOW, GREEN, CYAN, BLUE, PURPLE, PINK,
    WHITE, BLACK, GRAY;

    companion object {
        /** Map HSV hue (0-360) + saturation/value to a GameColor. */
        fun fromHSV(h: Float, s: Float, v: Float): GameColor = when {
            v < 0.15f -> BLACK
            v > 0.85f && s < 0.15f -> WHITE
            s < 0.15f -> GRAY
            h < 15 || h >= 345 -> RED
            h < 40 -> ORANGE
            h < 70 -> YELLOW
            h < 155 -> GREEN
            h < 190 -> CYAN
            h < 260 -> BLUE
            h < 290 -> PURPLE
            h < 345 -> PINK
            else -> RED
        }
    }
}

data class ColorRegion(
    val color: GameColor,
    val bounds: Rect,
    /** Fraction of sampled pixels that matched this color (0-1). */
    val dominance: Float
)

/**
 * Lightweight HSV-based color analysis — no ML, no dependencies.
 * Samples the bitmap in a grid and returns the dominant game colors
 * with their approximate screen regions.
 *
 * Used for detecting:
 * - HP/MP bar colors (red, green, blue)
 * - Game sphere / token colors (e.g. Dokkan Ki spheres)
 * - Enemy highlight colors
 * - Status effect indicators
 */
object ColorAnalyzer {

    private const val GRID_COLS = 12
    private const val GRID_ROWS = 8
    private const val MIN_DOMINANCE = 0.3f

    fun analyze(bitmap: Bitmap): List<ColorRegion> {
        val cellW = bitmap.width / GRID_COLS
        val cellH = bitmap.height / GRID_ROWS
        val regions = mutableListOf<ColorRegion>()

        for (row in 0 until GRID_ROWS) {
            for (col in 0 until GRID_COLS) {
                val x0 = col * cellW
                val y0 = row * cellH
                val cell = Bitmap.createBitmap(bitmap, x0, y0,
                    minOf(cellW, bitmap.width - x0),
                    minOf(cellH, bitmap.height - y0))

                val (color, dominance) = dominantColor(cell)
                cell.recycle()

                if (dominance >= MIN_DOMINANCE) {
                    regions.add(ColorRegion(
                        color = color,
                        bounds = Rect(x0, y0, x0 + cellW, y0 + cellH),
                        dominance = dominance
                    ))
                }
            }
        }
        return regions
    }

    /** Find regions matching a specific color (e.g. all RED regions for HP bars). */
    fun findColor(bitmap: Bitmap, target: GameColor): List<ColorRegion> =
        analyze(bitmap).filter { it.color == target }

    /** Returns the single most dominant color across the entire bitmap. */
    fun dominantScreenColor(bitmap: Bitmap): GameColor {
        val tally = mutableMapOf<GameColor, Int>()
        val step = 8  // sample every 8th pixel
        for (y in 0 until bitmap.height step step) {
            for (x in 0 until bitmap.width step step) {
                val c = bitmap.getPixel(x, y)
                tally.merge(pixelToGameColor(c), 1, Int::plus)
            }
        }
        return tally.maxByOrNull { it.value }?.key ?: GameColor.GRAY
    }

    private fun dominantColor(cell: Bitmap): Pair<GameColor, Float> {
        val tally = mutableMapOf<GameColor, Int>()
        val step = maxOf(1, minOf(cell.width, cell.height) / 6)
        var total = 0
        for (y in 0 until cell.height step step) {
            for (x in 0 until cell.width step step) {
                tally.merge(pixelToGameColor(cell.getPixel(x, y)), 1, Int::plus)
                total++
            }
        }
        if (total == 0) return GameColor.GRAY to 0f
        val top = tally.maxByOrNull { it.value } ?: return GameColor.GRAY to 0f
        return top.key to (top.value.toFloat() / total)
    }

    private fun pixelToGameColor(pixel: Int): GameColor {
        val r = (pixel shr 16 and 0xFF) / 255f
        val g = (pixel shr 8  and 0xFF) / 255f
        val b = (pixel        and 0xFF) / 255f
        val (h, s, v) = rgbToHsv(r, g, b)
        return GameColor.fromHSV(h, s, v)
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val v = max
        val s = if (max == 0f) 0f else delta / max
        val h = when {
            delta == 0f -> 0f
            max == r -> 60f * (((g - b) / delta) % 6)
            max == g -> 60f * ((b - r) / delta + 2)
            else      -> 60f * ((r - g) / delta + 4)
        }.let { if (it < 0) it + 360f else it }
        return Triple(h, s, v)
    }
}
