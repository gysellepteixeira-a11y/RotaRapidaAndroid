package com.gy.rotarapida

import kotlin.math.abs

/** Return the left grid edge of the unique column with repeated inset badges, or -1.
 * The caller keeps the original grid, neighbourhood crop, cage crop and OCR pipeline.
 */
internal object AgencyMarkers {
    private fun colored(pixel: Int): Boolean {
        val r = (pixel ushr 16) and 255
        val g = (pixel ushr 8) and 255
        val b = pixel and 255
        return (r > 155 && g in 46..174 && b < 125 && r > g + 55) ||
            (g > 105 && r < 190 && b < 150 && g > r + 25)
    }

    private fun light(pixel: Int): Boolean {
        val r = (pixel ushr 16) and 255
        val g = (pixel ushr 8) and 255
        val b = pixel and 255
        return minOf(r, g, b) >= 175 && maxOf(r, g, b) - minOf(r, g, b) <= 65
    }

    private data class Span(val left: Int, val right: Int)

    private fun badge(pixels: IntArray, w: Int, left: Int, right: Int, top: Int, bottom: Int): Span? {
        val pitch = bottom - top
        val last = right - 2
        // Read near the top shoulder, usually above the letters inside the badge.
        val y = top + (pitch / 4)
        val base = y * w
        var x = left + 2
        val latestStart = minOf(last, left + pitch)
        var whiteBefore = false
        while (x <= latestStart && !colored(pixels[base + x])) {
            if (light(pixels[base + x])) whiteBefore = true
            x += 2
        }
        if (!whiteBefore || x > latestStart) return null
        val start = x
        var end = x
        var hits = 0
        val permittedGap = pitch
        while (x <= last && x - end <= permittedGap) {
            if (colored(pixels[base + x])) {
                end = x
                hits++
            }
            x += 2
        }
        val size = end - start + 1
        if (size < 2 * pitch || 2 * hits < size * 0.65 || end + 2 > last) return null
        if ((end + 2..minOf(last, end + pitch / 2) step 2).none { light(pixels[base + it]) }) return null
        // The same horizontal position must return to the cell background at a row end.
        val cornerIsLight = (1..maxOf(2, pitch / 5)).any { dy ->
            light(pixels[(top + dy) * w + start]) || light(pixels[(bottom - dy) * w + start])
        }
        if (!cornerIsLight) return null
        return Span(start, end)
    }

    fun select(pixels: IntArray, w: Int, cuts: List<Int>, gridY: List<Int>): Int {
        if (gridY.size < 3) return -1
        val gaps = gridY.zipWithNext { a, b -> b - a }
        val pitch = gaps.sorted()[(gaps.size - 1) / 2]
        if (pitch < 8) return -1
        val rows = gaps.indices.filter { gaps[it] in (pitch * 2 / 3)..(pitch * 3 / 2) }
        if (rows.size < 2) return -1
        val samples = minOf(10, rows.size)
        var winner = -1
        for (j in 0 until cuts.lastIndex) {
            if (cuts[j + 1] - cuts[j] < 2 * pitch) continue
            val spans = ArrayList<Span>(samples)
            for (i in 0 until samples) {
                val k = rows[i * (rows.size - 1) / (samples - 1)]
                badge(pixels, w, cuts[j], cuts[j + 1], gridY[k], gridY[k + 1])?.let(spans::add)
            }
            val required = maxOf(2, (samples + 1) / 2)
            if (spans.size < required) continue
            val tolerance = maxOf(3, pitch / 4)
            if (spans.none { a -> spans.count { b ->
                    abs(a.left - b.left) <= tolerance && abs(a.right - b.right) <= tolerance
                } >= required }) continue
            if (winner >= 0) return -1
            winner = j
        }
        return if (winner in 2 until cuts.lastIndex - 1) winner else -1
    }
}
