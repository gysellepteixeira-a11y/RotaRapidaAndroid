"""V85.15: two offline cage-column preprocessing trials, on top of V85.14.

Compare (1) horizontal 2x cage enlargement and (2) 2x plus binary
contrast. Keep barrio column unchanged, row geometry unchanged and
never make OCR results eligible to WhatsApp send.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
a=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
ui=a.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")

def once(source,old,new):
    count=source.count(old)
    assert count==1,("V85.15 anchor",old[:130],count)
    return source.replace(old,new,1)

send_start=s.index("    private fun sendRouteInCurrentChat(")
send_end=s.index("\n    private fun ",send_start+25)
original_send=s[send_start:send_end]

helper=r'''
    // V85.15 offline-only: expand JUST the cage strip horizontally, maintaining
    // exact Y coordinates; barrio pixels and row selection remain unchanged.
    // Binary trial is an explicit alternative, never an automatic correction.
    private fun v8515CompositeCage(
        dense:Bitmap, cageWidth:Int, x1:Int, x2:Int, binary:Boolean
    ):Bitmap {
        val expanded=(cageWidth*2).coerceAtMost(900)
        val gap=18
        val totalWidth=expanded+gap+(x2-x1)
        val height=dense.height
        val output=Bitmap.createBitmap(totalWidth,height,Bitmap.Config.ARGB_8888)
        val c=android.graphics.Canvas(output)
        c.drawColor(android.graphics.Color.WHITE)
        val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        if(binary) {
            val pixels=IntArray(cageWidth*height)
            dense.getPixels(pixels,0,cageWidth,0,0,cageWidth,height)
            for(i in pixels.indices) {
                val color=pixels[i]
                val y=(77*android.graphics.Color.red(color)+
                    150*android.graphics.Color.green(color)+
                    29*android.graphics.Color.blue(color)) shr 8
                pixels[i]=if(y<=178) android.graphics.Color.BLACK
                          else android.graphics.Color.WHITE
            }
            val pre=Bitmap.createBitmap(cageWidth,height,Bitmap.Config.ARGB_8888)
            pre.setPixels(pixels,0,cageWidth,0,0,cageWidth,height)
            c.drawBitmap(pre,Rect(0,0,cageWidth,height),
                Rect(0,0,expanded,height),paint)
            pre.recycle()
        } else {
            c.drawBitmap(dense,Rect(0,0,cageWidth,height),
                Rect(0,0,expanded,height),paint)
        }
        c.drawBitmap(dense,Rect(x1,0,x2,height),
            Rect(expanded+gap,0,totalWidth,height),paint)
        return output
    }

'''
s=once(s,"    private fun v8514Composite(",helper+"    private fun v8514Composite(")

anchor="                    val baseline=baselineCage?.let { RouteResult(best.name,it,best.priority) }"
extra=r'''
                    // Every input is evaluated, including formerly successful
                    // images, to expose false-positive cage codes as DIVERGENTE.
                    // This function only extends the offline report.
                    fun v8515RunVariants(priorReport:String) {
                        val tolerance=maxOf(4,(rowPitch*0.46f).toInt())
                        fun format(result:RouteResult?):String =
                            if(result==null) "SEM PROVA"
                            else result.neighborhood+" -> "+result.cage
                        fun check(result:RouteResult?):String = when {
                            result==null || baseline==null -> "NAO_AVALIADO"
                            result.neighborhood==baseline.neighborhood &&
                                result.cage==baseline.cage &&
                                result.priorityIndex==baseline.priorityIndex -> "IGUAL"
                            else -> "DIVERGENTE"
                        }
                        val prepA=SystemClock.elapsedRealtime()
                        val stretched=v8515CompositeCage(crop,cageWidth,x1,x2,false)
                        val prepareA=SystemClock.elapsedRealtime()-prepA
                        val band=(cageWidth*2).coerceAtMost(900)
                        val bairroStart=band+18
                        process(stretched) { stretchText,msA ->
                            val routeA=stretchText?.let {
                                v8512OnePass(it,band,bairroStart,tolerance)
                            }
                            val debugA=v8514Explain(
                                stretchText,band,bairroStart,tolerance
                            )
                            if(!stretched.isRecycled) stretched.recycle()
                            val prepB=SystemClock.elapsedRealtime()
                            val enhanced=v8515CompositeCage(crop,cageWidth,x1,x2,true)
                            val prepareB=SystemClock.elapsedRealtime()-prepB
                            process(enhanced) { enhancedText,msB ->
                                val routeB=enhancedText?.let {
                                    v8512OnePass(it,band,bairroStart,tolerance)
                                }
                                val debugB=v8514Explain(
                                    enhancedText,band,bairroStart,tolerance
                                )
                                if(!enhanced.isRecycled) enhanced.recycle()
                                end(priorReport+
                                    "\nV85.15 CAGE_X2: "+format(routeA)+
                                    " | "+check(routeA)+
                                    " | OCR="+msA+"ms | preparo="+prepareA+"ms"+
                                    "\nV85.15 DETALHES CAGE_X2: "+debugA+
                                    "\nV85.15 CAGE_X2_BINARIO: "+format(routeB)+
                                    " | "+check(routeB)+
                                    " | OCR="+msB+"ms | preparo="+prepareB+"ms"+
                                    "\nV85.15 DETALHES CAGE_X2_BINARIO: "+debugB+
                                    "\nAmbos sao experimentos offline. Resultado DIVERGENTE invalida o candidato, mesmo se o formato da gaiola for valido."
                                )
                            }
                        }
                    }
'''
s=once(s,anchor,anchor+extra)
# Replace just the two terminal completions of the V85.14 diagnostic.
assert s.count("end(v8514BaseReport+")==2,s.count("end(v8514BaseReport+")
s=s.replace("end(v8514BaseReport+","v8515RunVariants(v8514BaseReport+")
assert s.count("v8515RunVariants(v8514BaseReport+")==2
assert s.count("end(priorReport+")==1
assert "private fun v8515CompositeCage(" in s
assert s.count("v8515CompositeCage(crop,cageWidth,x1,x2,")==2

ui=once(ui,'pick.text="V85.14: DIAGNOSTICAR UMA IMAGEM (SEM ENVIO)"',
        'pick.text="V85.15: COMPARAR GAIOLAS (SEM ENVIO)"')
ui=once(ui,'v8513BatchButton.text="V85.14: COMPARAR VARIAS IMAGENS (SEM ENVIO)"',
        'v8513BatchButton.text="V85.15: COMPARAR VARIAS IMAGENS (SEM ENVIO)"')

gradle=once(gradle,'applicationIdSuffix = ".s24diagv8514"',
            'applicationIdSuffix = ".s24cagediagv8515"')
gradle=once(gradle,"versionCode = 8514","versionCode = 8515")
gradle=once(gradle,'versionName = "85.14-s24-rosario-e08-diagnostic"',
            'versionName = "85.15-s24-cage-column-offline"')
assert strings.count("Rota Rápida (V85.14 OCR DIAG OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.14 OCR DIAG OFFLINE)",
                        "Rota Rápida (V85.15 GAIOLA OFFLINE)")
ET.fromstring(strings)

new_send_start=s.index("    private fun sendRouteInCurrentChat(")
new_send_end=s.index("\n    private fun ",new_send_start+25)
assert s[new_send_start:new_send_end]==original_send, "Live send path modified"
for mark in ["setExecutor(v859OcrHintExecutor)","v858ConfirmEditorItems(root)",
    "verifySendResult(route, 0, 0)","v8512OnePass(",
    "v8514Explain(","isFeuRosaRowV684","ModalFilter.filter(",
    "V69 GRUPO FECHADO"]:
    assert mark in s,mark
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
a.write_text(ui,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.15: original OCR + cage x2 + cage x2 binary; all candidates audited offline, live pipeline identical.")
