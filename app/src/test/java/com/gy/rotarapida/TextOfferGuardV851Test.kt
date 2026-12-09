package com.gy.rotarapida

import org.junit.Assert.*
import org.junit.Test

class TextOfferGuardV851Test {
    @Test fun fullNewAdminTable() {
        val raw = """
B-14	AT20261128DPOO3	Ausente	126	0	Serra	Jardim Carapina
B-22	AT20261128DPNZM	Ausente	133	0	Serra	Novo Horizonte
B-23	AT20261128DPNZL	Ausente	133	0	Serra	Novo Horizonte
C-02	AT20261128DPNXH	Ausente	136	0	Serra	das Laranjeiras
C-12	AT20261128DPMZ3	Ausente	141	0	Serra	Parque Jacaraípe
C-17	AT20261128DPMME	Ausente	127	0	Serra	Central Carapina
C-18	AT20261128DPJPY	Ausente	126	0	Serra	Central Carapina
C-20	AT20261128DPJM6	Ausente	129	0	Serra	Feu Rosa
C-22	AT20261128DPMIN	Ausente	130	0	Serra	Vila Nova de Colares
C-28	AT20261128DPM8N	Ausente	130	0	Serra	Feu Rosa
C-29	AT20261128DPMAU	Ausente	143	0	Serra	Jardim Limoeiro
C-35	AT20261128DPLJP	Ausente	134	0	Serra	Morada de Laranjeiras
""".trim()
        val rows=TextOfferGuardV85.rows(raw)
        assertEquals(12,rows.size)
        assertEquals("C35",rows.last().cage)
        assertEquals("Morada de Laranjeiras",rows.last().neighborhood)
        assertEquals(12,TextOfferGuardV85.rows(raw.replace('\t',' ')).size)
    }

    @Test fun bothFormatsAndStatusVariants() {
        for(raw in listOf(
            "C-35\tAT20261128DPLJP\tOutro nome\t134\t3\tSerra\tMorada de Laranjeiras",
            "C-35 AT20261128DPLJP Outro nome 134 3 Serra Morada de Laranjeiras",
            "C-35  AT20261128DPLJP  Outro nome  134  3  Serra  Morada de Laranjeiras",
            "C-35\tAT20261128DPLJP\t134\t\tOutro nome\tSerra\tMorada de Laranjeiras"
        )) {
            val row=TextOfferGuardV85.rows(raw).single()
            assertEquals("C35",row.cage)
            assertEquals("Morada de Laranjeiras",row.neighborhood)
        }
    }

    @Test fun malformedNewLayoutStillBlocked() {
        for(raw in listOf(
            "Nome: Entregador\nID: 123456\nModal: Passeio\nGaiola: C-35",
            "Rosario A09",
            "C-35\tAT20261128DPLJP\tAusente\t134\tX\tSerra\tRosario",
            "C-35\tAT20261128DPLJP\tAusente\tX\t0\tSerra\tRosario",
            "C-35\tAT20261128DPLJP\tAusente\t134\t0\tSerra\nRosario",
            "mensagem citada\nC-35\tAT20261128DPLJP\tAusente\t134\t0\tSerra\tRosario"
        )) assertTrue(raw,TextOfferGuardV85.rows(raw).isEmpty())
    }
}
