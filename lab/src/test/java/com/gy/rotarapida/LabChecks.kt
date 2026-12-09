package com.gy.rotarapida

import org.junit.Test
import org.junit.Assert.*

class LabChecks {
    @Test fun sameRowOnlyAfterReordering() {
        val rows=listOf(ScreenText("A26",2,10,50,28),ScreenText("Mata da Praia",160,10,340,28),
            ScreenText("D39",2,40,50,58),ScreenText("Morada de Laranjeiras",160,40,340,58))
        for ((name,cage) in listOf("Mata da Praia" to "A26","Morada de Laranjeiras" to "D39")) {
            RouteParser.configurePriorities(listOf(name))
            assertEquals(RouteResult(name,cage,0),RouteParser.parseImageScreenTexts(rows))
        }
    }
    @Test fun pairedMedianAndTail() {
        assertNull(percentile(emptyList(),0.5))
        assertEquals(2.5,percentile(listOf(8.0,2.0,1.0,3.0),0.5)!!,0.0)
        assertEquals(19.0,percentile((1..20).map { it.toDouble() },0.95)!!,0.0)
    }
    @Test fun rejectTwoCodesAndUnexplainedInk() {
        val lines=listOf("B03","D39").map { Line(it,Box(5,4,10,6), emptyList()) }
        assertNull(parseSingle(Reading("B03 D39",lines)))
        val w=40
        val pixels=IntArray(w*20){-1}
        for(y in 5..12) for(x in 20..24) pixels[y*w+x]=0
        assertTrue(residual(Raster(w,20,pixels),Cell(0,1,39,19),listOf(Box(2,4,8,7))))
    }
}
