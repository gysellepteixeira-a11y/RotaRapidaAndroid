package com.gy.rotarapida

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteParserV8525PriorityTest {
    @Test fun productionPriorityOrderIsPreserved() {
        val expected=listOf(
            "Valparaiso", "Colina de Laranjeiras", "Praia da Baleia",
            "Morada de Laranjeiras", "Eurico", "Manoel Plaza", "Rosario",
            "Helio Ferraz", "Parque Residencial Laranjeiras", "Barcelona", "Maringa"
        )
        expected.forEachIndexed { i,name ->
            assertEquals("priority mismatch for "+name,i,RouteParser.matchPriority(name)?.first)
        }
        assertNull(RouteParser.matchPriority("Feu Rosa"))
    }
}
