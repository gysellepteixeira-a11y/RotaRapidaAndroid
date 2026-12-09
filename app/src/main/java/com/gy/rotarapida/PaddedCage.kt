package com.gy.rotarapida

internal const val PADDING = 24
private val exactCode = Regex("""([A-Z])\s*[-‐‑–]?\s*([0-9]{2})""")
internal data class Cell(val left:Int, val top:Int, val right:Int, val bottom:Int)

private fun gray(im:Raster,x:Int,y:Int):Int {
    val rgb=im.getRGB(x,y)
    return (77*(rgb shr 16 and 255)+150*(rgb shr 8 and 255)+29*(rgb and 255)) shr 8
}
// Recover a missing divider only when there is a visible line spanning the column.
private fun horizontal(im:Raster,g:Grid,y:Int):Boolean {
    if (y<2 || y>=im.height-2) return false
    var hits=0
    for(i in 1..24) {
        val x=g.left+(g.right-g.left)*i/25
        val v=gray(im,x,y)
        if (v<215 && minOf(gray(im,x,y-2),gray(im,x,y+2))-v>=27) hits++
    }
    return hits>=18
}

internal fun cell(im:Raster,g:Grid,y:Int,timing:Timing):Cell? {
    val gaps=g.ys.zipWithNext {a,b->b-a}.sorted()
    if(gaps.isEmpty()) return null
    val pitch=gaps[(gaps.size-1)/2]
    if(pitch<8) return null
    var top=g.ys.lastOrNull {it<y}
    var bottom=g.ys.firstOrNull {it>y}
    val limit=pitch*4/5
    if(top==null || y-top>limit)
        top=timing.recover { (y-2 downTo maxOf(2,y-limit)).firstOrNull {horizontal(im,g,it)} }
    if(bottom==null || bottom-y>limit)
        bottom=timing.recover { (y+2..minOf(im.height-3,y+limit)).firstOrNull {horizontal(im,g,it)} }
    if(top==null || bottom==null || bottom-top !in pitch*2/3..pitch*3/2) return null
    val first=maxOf(g.top,top+1)
    val last=bottom-1
    if(y !in first+1 until last-1) return null
    var right=g.cageRight
    if(right-g.cageLeft>8*pitch) {
        // A missing vertical divider can make the cage crop include unrelated IDs.
        val border=timing.recover { (g.cageLeft+25..minOf(im.width-4,right+2)).firstOrNull {x->
            var votes=0
            for(yy in first+1 until last-1) {
                val v=gray(im,x,yy)
                if(v<215 && minOf(gray(im,x-3,yy),gray(im,x+3,yy))-v>=28) votes++
            }
            votes*5 >= (last-first-2)*4
        } } ?: return null
        right=border-2
    }
    return Cell(g.cageLeft,first,right,last)
}

internal fun parseSingle(text:Reading):String? {
    val line=text.lines.singleOrNull() ?: return null
    val code=exactCode.matchEntire(line.text.trim().uppercase()) ?: return null
    return code.groupValues[1]+code.groupValues[2]
}

// Check residual ink at source resolution. Ignore the grid at the very edge, and
// isolated full-height vertical dividers, but keep text strokes in the interior.
internal fun residual(im:Raster,c:Cell,boxes:List<Box>):Boolean {
    var run=0
    for(x in c.left+2 until c.right-2) {
        var dark=0
        var outside=0
        for(y in c.top+1 until c.bottom-1) {
            if(gray(im,x,y)>=145) continue
            dark++
            if(boxes.none {b-> x in b.x-2..b.x+b.w+1 && y in b.y-2..b.y+b.h+1}) outside++
        }
        val border=(x-c.left < 10 || c.right-x < 10) && dark >= c.bottom-c.top-3
        run=if(outside>=2 && !border) run+1 else 0
        if(run>=2) return true
    }
    return false
}
