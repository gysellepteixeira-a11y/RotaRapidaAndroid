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
 * V95: diagnostic-only visual bairro hypotheses.
 *
 * V94 found zero lines because it treated the colored table as a continuous
 * dark region. This version uses the row count from the existing dense-table
 * color detector and local foreground/background contrast for each row cell.
 *
 * The output MUST NEVER select or send a route.
 */
internal object VisualBairroV95 {
    data class Result(
        val candidate: String,
        val score: Float,
        val runnerUp: Float,
        val y: Int,
        val examinedRows: Int,
        val usableRows: Int,
        val foregroundPixels: Int,
        val elapsedMs: Long,
        val confident: Boolean,
        val status: String
    )

    private const val W = 48
    private const val H = 12

    private fun luminance(color: Int): Int =
        (Color.red(color) * 3 + Color.green(color) * 6 + Color.blue(color)) / 10

    private data class Cell(val top: Int, val bottom: Int, val left: Int, val right: Int)
    private data class Mask(val data: BooleanArray, val inkPixels: Int)

    private fun maskCell(
        pixels: IntArray, width: Int, height: Int, cell: Cell
    ): Mask? {
        val left = cell.left.coerceIn(0, width - 1)
        val right = cell.right.coerceIn(left + 1, width)
        val top = cell.top.coerceIn(0, height - 1)
        val bottom = cell.bottom.coerceIn(top + 1, height)
        val bw = right - left
        val bh = bottom - top
        if (bw < 40 || bh < 10) return null

        // Estimate local row background using a subsample. Handles colored
        // dark/bright bands independently, unlike V94's global threshold.
        val values = IntArray(((bw + 3) / 4) * ((bh + 2) / 3))
        var count = 0
        for (y in top until bottom step 3) {
            for (x in left until right step 4) {
                values[count++] = luminance(pixels[y * width + x])
            }
        }
        if (count == 0) return null
        values.sort(0, count)
        val background = values[count / 2]

        // Dark glyphs on bright background, or bright glyphs on dark background.
        // Pick a foreground that is a minority of the cell to suppress fills.
        val size = bw * bh
        val dark = BooleanArray(size)
        val bright = BooleanArray(size)
        var dn = 0
        var bn = 0
        for (y in 0 until bh) {
            val off = (top + y) * width + left
            for (x in 0 until bw) {
                val lum = luminance(pixels[off + x])
                val i = y * bw + x
                if (lum < background - 38) { dark[i] = true; dn++ }
                if (lum > background + 38) { bright[i] = true; bn++ }
            }
        }

        val minInk = max(12, size / 500)
        val limit = size * 32 / 100
        val darkValid = dn in minInk..limit
        val brightValid = bn in minInk..limit
        val raw = when {
            darkValid && brightValid -> if (dn <= bn) dark else bright
            darkValid -> dark
            brightValid -> bright
            else -> return null
        }

        // Ignore persistent vertical grid borders / color edges.
        val columnSum = IntArray(bw)
        for (y in 0 until bh) for (x in 0 until bw) {
            if (raw[y * bw + x]) columnSum[x]++
        }
        var xMin = bw
        var xMax = -1
        var yMin = bh
        var yMax = -1
        var ink = 0
        val filtered = BooleanArray(size)
        for (y in 1 until bh - 1) {
            for (x in 3 until bw - 3) {
                if (!raw[y * bw + x] || columnSum[x] > bh * 7 / 10) continue
                filtered[y * bw + x] = true
                xMin = min(xMin, x)
                xMax = max(xMax, x)
                yMin = min(yMin, y)
                yMax = max(yMax, y)
                ink++
            }
        }
        if (ink < minInk || xMax - xMin < 15 || yMax - yMin < 4) return null

        val shape = BooleanArray(W * H)
        val shapeW = max(1, xMax - xMin + 1)
        val shapeH = max(1, yMax - yMin + 1)
        var shapeInk = 0
        for (j in 0 until H) for (i in 0 until W) {
            val x = min(xMax, xMin + ((i + 0.5f) * shapeW / W).toInt())
            val y = min(yMax, yMin + ((j + 0.5f) * shapeH / H).toInt())
            val value = filtered[y * bw + x]
            shape[j * W + i] = value
            if (value) shapeInk++
        }
        return if (shapeInk > 0) Mask(shape, ink) else null
    }

    private fun template(name: String): BooleanArray {
        val bitmap = Bitmap.createBitmap(500, 58, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 32f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            Canvas(bitmap).drawText(name, 5f, 40f, paint)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val ink = BooleanArray(pixels.size)
            var left = bitmap.width
            var right = 0
            var top = bitmap.height
            var bottom = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val i = y * bitmap.width + x
                if (luminance(pixels[i]) < 180) {
                    ink[i] = true
                    left = min(left, x)
                    right = max(right, x + 1)
                    top = min(top, y)
                    bottom = max(bottom, y + 1)
                }
            }
            val shape = BooleanArray(W * H)
            if (right <= left || bottom <= top) return shape
            for (j in 0 until H) for (i in 0 until W) {
                val x = min(right - 1, left + ((i + 0.5f) * (right - left) / W).toInt())
                val y = min(bottom - 1, top + ((j + 0.5f) * (bottom - top) / H).toInt())
                shape[j * W + i] = ink[y * bitmap.width + x]
            }
            return shape
        } finally {
            bitmap.recycle()
        }
    }

    private fun similarity(a: BooleanArray, b: BooleanArray): Float {
        var inter = 0
        var aCount = 0
        var bCount = 0
        for (i in a.indices) {
            if (a[i]) aCount++
            if (b[i]) bCount++
            if (a[i] && b[i]) inter++
        }
        return if (aCount + bCount == 0) 0f else 2f * inter / (aCount + bCount)
    }

    fun evaluate(bitmap: Bitmap, names: List<String>, detectedRows: Int): Result {
        val at = SystemClock.elapsedRealtime()
        val allowed = names.map { it.trim() }.filter { it.isNotBlank() }.take(12)
        if (allowed.isEmpty() || detectedRows !in 6..100) {
            return Result("NONE", 0f, 0f, -1, 0, 0, 0,
                SystemClock.elapsedRealtime() - at, false, "INVALID_INPUT")
        }
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val templates = allowed.map(::template)

        // The detector identified N colored table rows. Border/heading padding
        // is uncertain, so compare modest shifts and 3 possible row counts.
        val counts = listOf(detectedRows - 1, detectedRows, detectedRows + 1)
            .filter { it > 5 }
        var examined = 0
        var usable = 0
        var pixelsSeen = 0
        var best = -1f
        var second = -1f
        var winner = "NONE"
        var winnerY = -1
        for (count in counts) {
            val pitch = height.toFloat() / count
            for (phase in listOf(-0.30f, 0f, 0.30f)) {
                for (row in 0 until count) {
                    val center = (row + 0.5f + phase) * pitch
                    val top = max(0, (center - pitch * 0.42f).toInt())
                    val bottom = min(height, (center + pitch * 0.42f).toInt())
                    if (bottom - top < 10) continue
                    examined++
                    val cell = Cell(top, bottom, 6, width - 6)
                    val mask = maskCell(pixels, width, height, cell) ?: continue
                    usable++
                    pixelsSeen += mask.inkPixels
                    for (i in templates.indices) {
                        val score = similarity(mask.data, templates[i])
                        if (score > best) {
                            second = best
                            best = score
                            winner = allowed[i]
                            winnerY = ((top + bottom) / 2)
                        } else if (score > second) {
                            second = score
                        }
                    }
                }
            }
        }
        val ms = SystemClock.elapsedRealtime() - at
        return Result(
            winner, max(0f, best), max(0f, second), winnerY,
            examined, usable, pixelsSeen, ms,
            best >= 0.76f && best - second >= 0.09f, "ROW_GRID_LOCAL_CONTRAST"
        )
    }
}
