package com.gy.rotarapida

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltraThinProofV80Test {
    private fun item(t:String,x:Int,y:Int,w:Int=30)=ScreenText(t,x,y,x+w,y+10)
    @Test fun requiresCageInSameRowAndHighestRecognizedPriority() {
        RouteParser.configurePriorities(listOf("Rosario","Morada de Laranjeiras"))
        val route=RouteResult("Morada de Laranjeiras","E06",1)
        val bairro=item("Morada de Laranjeiras",200,20,160)
        val cage=item("E06",10,20)
        assertTrue(UltraThinProofV80.accept(route,listOf(bairro,cage)))
        assertFalse(UltraThinProofV80.accept(route,listOf(bairro,item("E06",10,40))))
        assertFalse(UltraThinProofV80.accept(route,listOf(bairro,cage,item("A01",50,20))))
        assertFalse(UltraThinProofV80.accept(route,listOf(bairro,cage,item("Rosario",200,40))))
        assertFalse(UltraThinProofV80.accept(route,listOf(bairro)))
    }
}
