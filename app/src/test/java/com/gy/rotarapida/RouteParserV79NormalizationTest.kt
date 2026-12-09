package com.gy.rotarapida

import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteParserV79NormalizationTest {
    private fun legacy(value:String):String =
        Normalizer.normalize(value.lowercase(Locale.ROOT).trim(),Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""),"")
            .replace(Regex("""[^a-z0-9\s]""")," ")
            .replace(Regex("""\s+""")," ")
            .trim()

    @Test fun exactNormalization() {
        val samples=listOf("", "Rosário de Fátima", "Feu Rosa", "Rosa rio",
            "MORADA DE LARANJEIRAS", "Manoel Plaza", "A-26\tMata da Praia",
            "ÁÉÍÓÚ Ç ß İ １２", "\u0000\t\r\n", "I\u0301", "😀 bairro")
        for (sample in samples) assertEquals(sample,legacy(sample),RouteParser.normalize(sample))
        for (i in 0..127) {
            val sample="A"+i.toChar()+"b"
            assertEquals(sample,legacy(sample),RouteParser.normalize(sample))
        }
        val rng=Random(79)
        val alphabet=(0..127).map{it.toChar()}+"áéíóúãõçİß\u0301\u00a0".toList()
        repeat(3000) {
            val sample=buildString { repeat(rng.nextInt(0,70)) { append(alphabet[rng.nextInt(alphabet.size)]) } }
            assertEquals(sample,legacy(sample),RouteParser.normalize(sample))
        }
    }
}
