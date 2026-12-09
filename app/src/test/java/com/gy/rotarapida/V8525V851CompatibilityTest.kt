package com.gy.rotarapida

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class V8525V851CompatibilityTest {
    @Test fun defaultPriorityOrderMatchesTheS24V851Reference() {
        val expected = listOf(
            "Eurico", "Rosario", "Manoel Plaza", "Mata da Praia",
            "Praia da Baleia", "Morada de Laranjeiras"
        )
        assertEquals(expected, Prefs.defaultNeighborhoods())
        RouteParser.configurePriorities(expected)
        expected.forEachIndexed { index, name ->
            assertEquals(name, index, RouteParser.matchPriority(name)?.first)
        }
    }

    @Test fun editedPriorityOrderAlsoChoosesTheWinningRowsCage() {
        RouteParser.configurePriorities(listOf("Mata da Praia", "Rosario", "Eurico"))
        val winner = RouteParser.parsePlainTexts(
            listOf("E06 Eurico", "B03 Rosário de Fátima", "A26 Mata da Praia")
        )
        assertEquals(RouteResult("Mata da Praia", "a26", 0), winner)
    }

    @Test fun rosarioB03RemainsReadableByTheOriginalParserFallback() {
        RouteParser.configurePriorities(Prefs.defaultNeighborhoods())
        assertEquals(
            RouteResult("Rosario", "b03", 1),
            RouteParser.parsePlainTexts(listOf("B03 Rosário de Fátima"))
        )
        assertNull(RouteParser.parsePlainTexts(listOf("Rosario sem gaiola")))
    }

    @Test fun agencyMarkersPickRepeatedBadgesAndRejectContinuousSalmonFill() {
        val width = 500
        val cuts = listOf(0, 90, 180, 270, 360, 450, 500)
        val ys = (10..230 step 20).toList()
        val white = 0xFFFFFFFF.toInt()
        val salmon = 0xFFE56A45.toInt()
        val pixels = IntArray(width * 240) { white }
        for (row in 0 until ys.lastIndex) {
            val top = ys[row]
            for (x in 278..324) pixels[(top + 5) * width + x] = salmon
        }
        // A full-height salmon band in a rival column is column fill, not badges.
        for (y in 0 until 240) for (x in cuts[2] + 1 until cuts[3] - 1) {
            pixels[y * width + x] = salmon
        }
        assertEquals(3, AgencyMarkers.select(pixels, width, cuts, ys))

        val fillOnly = IntArray(width * 240) { white }
        for (y in 0 until 240) for (x in cuts[3] + 1 until cuts[4] - 1) {
            fillOnly[y * width + x] = salmon
        }
        assertEquals(-1, AgencyMarkers.select(fillOnly, width, cuts, ys))
    }

    @Test fun paddedCageUsesTheWinningRowAndParsesItsCode() {
        val width = 600
        val height = 120
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        val grid = Grid(listOf(10, 30, 50, 70, 90, 110), 0, 599, 400, 445, 10)
        val selected = cell(Raster(width, height, pixels), grid, 60, Timing())
        assertEquals(Cell(400, 51, 445, 69), selected)
        val reading = Reading("B03", listOf(Line("B03", Box(1, 1, 20, 10), emptyList())))
        assertEquals("B03", parseSingle(reading))
    }
}
