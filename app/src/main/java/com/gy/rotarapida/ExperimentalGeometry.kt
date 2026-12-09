package com.gy.rotarapida

internal class Unproven(val reason:String): Exception(reason)
internal data class Raster(val width:Int,val height:Int,val pixels:IntArray) {
    fun getRGB(x:Int,y:Int)=pixels[y*width+x]
}
internal data class Grid(val ys:List<Int>,val left:Int,val right:Int,val cageLeft:Int,val cageRight:Int,val top:Int)
internal fun geometry(im:Raster, arm:Arm):Grid {
    val w=im.width
    val h=im.height
    val pixels=im.pixels
    fun dark(p:Int):Boolean {
        val red=(p shr 16) and 255
        val green=(p shr 8) and 255
        val blue=p and 255
        return red<145 && green<145 && blue<145
    }
    fun colored(p:Int):Boolean {
        val red=(p shr 16) and 255
        val green=(p shr 8) and 255
        val blue=p and 255
        val orange=red>155 && green>45 && green<175 &&
            blue<125 && red>green+55
        val lime=green>105 && red<190 && blue<150 &&
            green>red+25
        return orange || lime
    }
    val gridY=ArrayList<Int>()
    val firstX=(w*0.04f).toInt()
    val lastX=(w*0.95f).toInt()
    for(y in 1 until h) {
        var hits=0
        for(i in 0 until 40) {
            val x=firstX+(lastX-firstX)*i/39
            if(dark(pixels[y*w+x])) hits++
        }
        if(hits>=26 && (gridY.isEmpty() || y-gridY.last()>2)) {
            gridY.add(y)
        }
    }
    val gridX=ArrayList<Int>()
    val yStart=(h*0.12f).toInt().coerceIn(0,h-1)
    val yEnd=(h*0.95f).toInt().coerceIn(yStart,h-1)
    for(x in 1 until w) {
        var hits=0
        for(i in 0 until 24) {
            val y=yStart+(yEnd-yStart)*i/23
            if(dark(pixels[y*w+x])) hits++
        }
        if(hits>=16 && (gridX.isEmpty() || x-gridX.last()>3)) {
            gridX.add(x)
        }
    }
    val cuts=ArrayList<Int>()
    cuts.add(0)
    for(x in gridX) if(x>5 && x<w-5 && x-cuts.last()>=16) cuts.add(x)
    cuts.add(w)

    if(cuts.size<5 || gridY.size<2) throw Unproven("GEOMETRIA_INSUFICIENTE")
    val bestAgency=if(arm==Arm.B) {
        AgencyMarkers.select(pixels,w,cuts,gridY)
    } else {
        val top=(gridY.first()+4).coerceIn(1,h-2)
        val scores=ArrayList<Float>()
        for(j in 0 until cuts.size-1) {
            val left=cuts[j]
            val right=cuts[j+1]
            if(right-left<30) {scores.add(0f);continue}
            var coloredCount=0
            var samples=0
            val rowCount=12
            for(iy in 0 until rowCount) {
                val y=(top+(h-top-2)*(iy*2+1)/(rowCount*2)).coerceIn(top,h-2)
                for(ix in 0 until 20) {
                    val x=(left+5+(right-left-10)*(ix*2+1)/40)
                        .coerceIn(left,right-1)
                    if(colored(pixels[y*w+x])) coloredCount++
                    samples++
                }
            }
            scores.add(coloredCount.toFloat()/samples.toFloat())
        }

        val best=scores.indices.maxByOrNull {scores[it]} ?: -1
        if(best<2 || best>=scores.size-1 || scores[best]<0.035f) -1 else best
    }
    if(bestAgency<0) throw Unproven("AGENCIA_AMBIGUA")
    val left=cuts[bestAgency-1]+2
    val right=cuts[bestAgency]-2
    val cageLeft=cuts[0]+2
    val cageRight=cuts[1]-2
    if(right-left<70 || cageRight-cageLeft<25) throw Unproven("COLUNAS_ESTREITAS")
    val headerBottom=gridY.first().coerceIn(8,h-12)
    return Grid(gridY,left,right,cageLeft,cageRight,(headerBottom+1).coerceAtMost(h-8))
}
