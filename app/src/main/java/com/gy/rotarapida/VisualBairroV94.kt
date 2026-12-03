package com.gy.rotarapida

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.min

/**
 * Visual-only experiment. No ML Kit, OCR or route submission is called here.
 * Rendered typography is a hypothesis; scores are NOT proof of correct reading.
 */
internal object VisualBairroV94 {
    data class Result(
        val candidate: String,
        val score: Float,
        val runnerUp: Float,
        val y: Int,
        val rows: Int,
        val elapsedMs: Long,
        val confident: Boolean
    )

    private const val W = 48
    private const val H = 12

    private fun maskInk(pixels: IntArray, width: Int, height: Int): BooleanArray {
        val out = BooleanArray(width * height)
        // Conservative dark-on-light threshold. Only the test uses this mask.
        for (i in pixels.indices) {
            val color = pixels[i]
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            out[i] = r * 3 + g * 6 + b < 1560
        }
        return out
    }

    private data class Band(val top: Int, val bottom: Int, val left: Int, val right: Int)

    private fun bands(ink: BooleanArray, width: Int, height: Int): List<Band> {
        val rowCount = IntArray(height)
        for (y in 0 until height) {
            var n = 0
            val base = y * width
            for (x in 0 until width) if (ink[base + x]) n++
            rowCount[y] = n
        }
        val found = ArrayList<Band>()
        var y = 0
        while (y < height) {
            if (rowCount[y] < 3) { y++; continue }
            val top = y
            var last = y
            y++
            while (y < height) {
                if (rowCount[y] >= 3) last = y
                if (y - last > 3) break
                y++
            }
            val bottom = last + 1
            if (bottom - top in 7..42) {
                var minX = width
                var maxX = -1
                for (yy in top until bottom) {
                    for (xx in 0 until width) if (ink[yy * width + xx]) {
                        minX = min(minX, xx)
                        maxX = max(maxX, xx)
                    }
                }
                if (maxX - minX in 22 until width) {
                    found.add(Band(top, bottom, minX, maxX + 1))
                }
            }
            y = max(y, last + 4)
        }
        return found
    }

    private fun normalized(
        ink: BooleanArray, sourceWidth: Int, box: Band
    ): BooleanArray {
        val result = BooleanArray(W * H)
        val bw = max(1, box.right - box.left)
        val bh = max(1, box.bottom - box.top)
        for (j in 0 until H) for (i in 0 until W) {
            val x = min(box.right - 1, box.left + ((i + 0.5f) * bw / W).toInt())
            val y = min(box.bottom - 1, box.top + ((j + 0.5f) * bh / H).toInt())
            result[j * W + i] = ink[y * sourceWidth + x]
        }
        return result
    }

    private fun template(name: String): BooleanArray {
        val bitmap = Bitmap.createBitmap(430, 56, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 32f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            Canvas(bitmap).drawText(name, 5f, 38f, paint)
            val data = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(data, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val ink = maskInk(data, bitmap.width, bitmap.height)
            var left = bitmap.width; var right = 0
            var top = bitmap.height; var bottom = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                if (ink[y * bitmap.width + x]) {
                    left = min(left, x); right = max(right, x + 1)
                    top = min(top, y); bottom = max(bottom, y + 1)
                }
            }
            if (right <= left || bottom <= top) return BooleanArray(W * H)
            return normalized(ink, bitmap.width, Band(top, bottom, left, right))
        } finally {
            bitmap.recycle()
        }
    }

    private fun similarity(a: BooleanArray, b: BooleanArray): Float {
        var intersection = 0
        var totalA = 0
        var totalB = 0
        for (i in a.indices) {
            if (a[i]) totalA++
            if (b[i]) totalB++
            if (a[i] && b[i]) intersection++
        }
        return if (totalA + totalB == 0) 0f else 2f * intersection / (totalA + totalB)
    }

    fun evaluate(bitmap: Bitmap, names: List<String>): Result {
        val started = SystemClock.elapsedRealtime()
        val allowed = names.map { it.trim() }.filter { it.isNotBlank() }.take(12)
        if (allowed.isEmpty()) return Result("NONE", 0f, 0f, -1, 0, 0, false)

        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val ink = maskInk(pixels, bitmap.width, bitmap.height)
        val regions = bands(ink, bitmap.width, bitmap.height)
        val templates = allowed.map { template(it) }

        var bestScore = -1f; var second = -1f
        var bestName = "NONE"; var bestY = -1
        for (region in regions) {
            val sample = normalized(ink, bitmap.width, region)
            for (index in templates.indices) {
                val score = similarity(sample, templates[index])
                if (score > bestScore) {
                    second = bestScore
                    bestScore = score
                    bestName = allowed[index]
                    bestY = (region.top + region.bottom) / 2
                } else if (score > second) {
                    second = score
                }
            }
        }
        val elapsed = SystemClock.elapsedRealtime() - started
        return Result(
            bestName, max(0f, bestScore), max(0f, second), bestY,
            regions.size, elapsed,
            bestScore >= 0.75f && bestScore - second >= 0.10f
        )
    }
}
