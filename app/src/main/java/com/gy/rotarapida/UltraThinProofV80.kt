package com.gy.rotarapida

import java.util.Locale
import kotlin.math.abs

// Conservative acceptance of a single full-width OCR. An unreadable higher
// priority can still be missed by OCR, so real mixed-priority samples matter.
internal object UltraThinProofV80 {
    private val cageToken=Regex("""^[A-Z1][-.\s]?\d{2}$""")
    private fun sameRow(a:ScreenText,b:ScreenText):Boolean {
        val h=minOf(a.bottom-a.top,b.bottom-b.top).coerceAtLeast(1)
        return abs(a.centerY-b.centerY)<=maxOf(2,h/2)
    }
    fun accept(route:RouteResult,items:List<ScreenText>):Boolean {
        val hits=items.mapNotNull { item ->
            if(RouteParser.isFeuRosaRowV684(item.text)) null
            else RouteParser.matchPriority(item.text)?.let { it.first to item }
        }
        if(hits.minOfOrNull { it.first }!=route.priorityIndex) return false
        val cages=items.mapNotNull { item ->
            val raw=item.text.trim().uppercase(Locale.ROOT)
            if(!cageToken.matches(raw)) null
            else RouteParser.extractCage(raw)?.let { it to item }
        }
        return hits.any { (priority,bairro) ->
            if(priority!=route.priorityIndex) false
            else if(items.any { RouteParser.isFeuRosaRowV684(it.text) && sameRow(it,bairro) }) false
            else {
                val onRow=cages.filter { (_,cage) ->
                    cage.right<=bairro.right && sameRow(cage,bairro)
                }.map { it.first }.toSet()
                onRow==setOf(route.cage)
            }
        }
    }
}
