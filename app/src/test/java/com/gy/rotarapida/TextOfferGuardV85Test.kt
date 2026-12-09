package com.gy.rotarapida

import org.junit.Assert.*
import org.junit.Test

class TextOfferGuardV85Test {
    @Test fun legitimateTable() {
        val raw = "A-14\tAT20261127DLR4G\t120\t\tAusente\tFundão; Serra\tTimbuí\n" +
            "B-32\tAT20261127DLPMZ\t101\t\tDisponível\tSerra\tColina de Laranjeiras"
        val rows=TextOfferGuardV85.rows(raw)
        assertEquals(2,rows.size)
        assertEquals("B32",rows[1].cage)
        assertEquals("Colina de Laranjeiras",rows[1].neighborhood)
    }
    @Test fun requestsAndGhosts() {
        for(raw in listOf("Entregador\n1234567\nPasseio\nGaiola: A-09",
            "Rosario A09","A-09 Rosario", "A-09\tAT20261127DLR4G\t120\nRosario",
            "A-09\tAT20261127DLR4G\tX\tAusente\tSerra\tRosario",
            "mensagem citada\nA-09\tAT20261127DLR4G\t120\tAusente\tSerra\tRosario"))
            assertTrue(raw,TextOfferGuardV85.rows(raw).isEmpty())
    }
    @Test fun sameLineOnly() {
        val rows=TextOfferGuardV85.rows("A-09\tAT20261127DLR4G\t120\tAusente\tSerra\tBarcelona\nRosario")
        assertEquals(1,rows.size)
        assertEquals("Barcelona",rows.single().neighborhood)
        assertEquals("A09",rows.single().cage)
    }
    @Test fun spaceVariantsAndVariableField() {
        assertEquals("B32",TextOfferGuardV85.rows("B-32 AT20261127DLPMZ 101 Outro nome Serra Colina de Laranjeiras").single().cage)
        assertEquals("C08",TextOfferGuardV85.rows("C-08  AT20261127DLHBI  133  Outro nome  Serra  Nova Carapina II").single().cage)
    }
}
