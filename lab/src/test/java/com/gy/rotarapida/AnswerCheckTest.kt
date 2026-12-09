package com.gy.rotarapida

import org.junit.Assert.*
import org.junit.Test

class AnswerCheckTest {
    private val files=setOf("2438.jpg","2439.jpg")
    private val names=listOf("Mata da Praia")
    @Test fun validAnswersKeepTheScoringKeys() {
        val result=validateAnswers(files,names,"2438.jpg|Mata da Praia|A26\n2439.jpg|-\n")
        assertTrue(result.errors.toString(),result.errors.isEmpty())
        assertEquals(mapOf("2438.jpg" to "Mata da Praia|A26","2439.jpg" to "-"),result.answers)
    }
    @Test fun emptySelectionHasItsOwnAction() {
        assertTrue(validateAnswers(emptySet(),names,"").errors.single().contains("Selecionar imagens"))
    }
    @Test fun missingDuplicateUnknownAndMalformedAreNamed() {
        val result=validateAnswers(files,names,"2438.jpg|?\n2438.jpg|-\nother.jpg|-")
        for(fragment in listOf("Linha 1, 2438.jpg — falta","Linha 2, 2438.jpg — gabarito repetido",
            "Linha 3, other.jpg — arquivo não selecionado","2439.jpg — falta a linha")) {
            assertTrue(result.errors.toString(),result.errors.any { it.startsWith(fragment) })
        }
    }
    @Test fun invalidCageAndPriorityHaveSeparateMessages() {
        val result=validateAnswers(files,names,"2438.jpg|Mata da Praia|26\n2439.jpg|Outro|D39")
        assertTrue(result.errors.first().contains("2438.jpg — gaiola '26'"))
        assertTrue(result.errors.last().contains("2439.jpg — bairro 'Outro'"))
        assertTrue(validateAnswers(files,emptyList(),"").errors.first().contains("prioridades"))
    }
}
