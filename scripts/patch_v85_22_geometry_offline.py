"""V85.22: offline no-OCR grid geometry benchmark for ALL image heights.
Measures raw ARGB scan, horizontal/vertical line proposals, old dense detector.
Does not claim to recognize bairro/gaiola; WhatsApp live paths untouched.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
q=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
a=q.read_text(encoding="utf-8")
grad=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(source,anchor,replacement):
    n=source.count(anchor)
    assert n==1,(anchor[:90],n)
    return source.replace(anchor,replacement,1)
benchmark=r'''
    // Offline V85.22. Geometry on full gallery image, no OCR, no sending.
    fun v8522Geometry(uri:android.net.Uri,finished:(String)->Unit) {
        if(v8512BenchBusy || processing || Prefs.isEnabled(this) || v84Destroyed) {
            finished("OFF|AUTOMACAO_ATIVA"); return
        }
        v8512BenchBusy=true
        Thread({
            val allStart=SystemClock.elapsedRealtimeNanos()
            var source:Bitmap?=null
            fun end(report:String) {
                try { source?.takeUnless {it.isRecycled}?.recycle() }
                    catch (_:Throwable) {}
                v8512BenchBusy=false
                finished(report)
            }
            try {
                source=contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
                val bitmap=source ?: run { end("ERRO|DECODIFICAR"); return@Thread }
                val width=bitmap.width
                val height=bitmap.height
                val maxPixels=3_500_000L
                if(width.toLong()*height>maxPixels) {
                    end("FORA_ESCOPO|PIXELS_ACIMA_LIMITE");return@Thread
                }
                val pixels=IntArray(width*height)
                val loadStart=SystemClock.elapsedRealtimeNanos()
                bitmap.getPixels(pixels,0,width,0,0,width,height)
                val loadUs=(SystemClock.elapsedRealtimeNanos()-loadStart)/1000L
                fun dark(pixel:Int):Boolean {
                    val r=(pixel shr 16) and 255
                    val g=(pixel shr 8) and 255
                    val b=pixel and 255
                    return r<135 && g<135 && b<135
                }
                // Grid horizontal rules cross most of the image,
                // unlike letters. Sample 30 distributed x coordinates,
                // also tolerate small discontinuities and orange highlights.
                val scanAt=SystemClock.elapsedRealtimeNanos()
                val ys=ArrayList<Int>()
                val firstX=(width*0.04f).toInt().coerceAtLeast(1)
                val lastX=(width*0.95f).toInt().coerceAtMost(width-1)
                for(y in 1 until height) {
                    var hits=0
                    val n=40
                    for(i in 0 until n) {
                        val x=firstX+(lastX-firstX)*i/(n-1)
                        if(dark(pixels[y*width+x])) hits++
                    }
                    if(hits>=26) ys.add(y)
                }
                fun collapse(values:List<Int>,gap:Int):List<Int> {
                    val points=ArrayList<Int>()
                    var last=-1000
                    for(v in values) {
                        if(v-last>gap) points.add(v)
                        last=v
                    }
                    return points
                }
                val rows=collapse(ys,2)
                // Count vertical rules using many y samples below the header.
                // Do not hardcode the number/location of Bairro/Gaiola columns.
                val xs=ArrayList<Int>()
                val firstY=(height*0.12f).toInt().coerceIn(0,height-1)
                val lastY=(height*0.95f).toInt().coerceIn(firstY,height-1)
                for(x in 1 until width) {
                    var hits=0
                    val n=24
                    for(i in 0 until n) {
                        val y=firstY+(lastY-firstY)*i/(n-1)
                        if(dark(pixels[y*width+x])) hits++
                    }
                    if(hits>=16) xs.add(x)
                }
                val cols=collapse(xs,3)
                val scanUs=(SystemClock.elapsedRealtimeNanos()-scanAt)/1000L
                // Old detector accepts only dense table types; gather
                // its status separately, without changing its thresholds.
                val oldAt=SystemClock.elapsedRealtimeNanos()
                val oldCrop=detectLargeTableCrop(bitmap)
                val oldUs=(SystemClock.elapsedRealtimeNanos()-oldAt)/1000L
                val oldStatus=when {
                    oldCrop==null -> "REJEITADO"
                    oldCrop.rowCount<8 -> "MENOS_8_LINHAS"
                    else -> "APROVADO"
                }
                val oldRows=oldCrop?.rowCount ?: 0
                if(oldCrop!=null && oldCrop.bitmap!==bitmap &&
                    !oldCrop.bitmap.isRecycled) oldCrop.bitmap.recycle()
                val allUs=(SystemClock.elapsedRealtimeNanos()-allStart)/1000L
                val status=if(rows.size>=2 && cols.size>=2)
                    "GEOMETRIA_CANDIDATA" else "GRADE_INCOMPLETA"
                end("OK|"+status+"|"+width+"|"+height+"|"+rows.size+"|"+
                    cols.size+"|"+rows.joinToString(",")+"|"+
                    cols.joinToString(",")+"|"+loadUs+"|"+scanUs+"|"+oldUs+
                    "|"+oldStatus+"|"+oldRows+"|"+allUs)
            } catch(error:Throwable) {
                end("ERRO|"+error.javaClass.simpleName)
            }
        },"RotaGeometry8522").start()
    }

'''
s=once(s,"    // V85.19: compute an actual single-first wall time.",benchmark+"    // V85.19: compute an actual single-first wall time.")
a=once(a,'v8513BatchButton.text="V85.21: TESTAR LINHAS VISUAIS"',
    'v8513BatchButton.text="V85.22: TESTAR GEOMETRIA SEM OCR"')
a=once(a,'"RotaRapida-V8521-Linhas-Visuais.csv"',
    '"RotaRapida-V8522-Geometria.csv"')
start=a.index("        fun runNext(step:Int) {",a.index("    private fun v8513BeginBatch("))
end=a.index("        runNext(0)\n",start)+len("        runNext(0)\n")
replacement=r'''        // Repeat twice per image. Run only raw pixel geometry + legacy
        // dense detector, never ML Kit OCR or WhatsApp messaging.
        val total=selected.size*2
        fun runNext(step:Int) {
            if(step>=total || Prefs.isEnabled(this)) {
                v8513Working=false
                v8513BatchButton.isEnabled=true
                val header=listOf("arquivo","repeticao","status","largura_px",
                    "altura_px","linhas_geometria","colunas_geometria",
                    "coordenadas_linhas_y","coordenadas_colunas_x",
                    "captura_pixels_us","varredura_grade_us",
                    "detector_antigo_us","detector_antigo_status",
                    "detector_antigo_linhas","tempo_total_us")
                val rows=v8513Results.map { (tag,result) ->
                    val tags=tag.split("|",limit=2)
                    val parts=result.split("|")
                    val values=ArrayList<String>()
                    values.add(tags.getOrElse(1){tag})
                    values.add(tags.getOrElse(0){""})
                    values.add(parts.getOrElse(1){"ERRO"})
                    for(i in 2..13) values.add(parts.getOrElse(i){""})
                    values.joinToString(";"){v8513CsvCell(it)}
                }
                v8513Csv=header.joinToString(";")+"\n"+
                    rows.joinToString("\n")+"\n"
                v8513Export.isEnabled=rows.isNotEmpty()
                val statuses=v8513Results.groupingBy {
                    it.second.split("|").getOrElse(1){"ERRO"}
                }.eachCount()
                v8512Report.text="V85.22 GEOMETRIA SEM OCR\n"+
                    "Imagens="+selected.size+" | execucoes="+
                    v8513Results.size+"\nSituacao="+statuses+
                    "\nLinhas/colunas sao candidatas, nao rotas verificadas."+
                    "\nSem reconhecimento OCR ou envio WhatsApp."+
                    "\nExporte CSV para comparar geometrias."
                return
            }
            val index=step/2
            val repeat=step%2+1
            val uri=selected[index]
            val name=v8513Name(uri,"imagem_"+(index+1))
            v8512Report.text="V85.22 geometria "+(step+1)+"/"+total+
                "\n"+name+" | SEM OCR / SEM ENVIO"
            try {
                service.v8522Geometry(uri) {report ->
                    runOnUiThread {
                        v8513Results.add("R"+repeat+"|"+name to report)
                        runNext(step+1)
                    }
                }
            } catch(error:Throwable) {
                v8513Results.add("R"+repeat+"|"+name to
                    ("ERRO|"+error.javaClass.simpleName))
                runNext(step+1)
            }
        }
        runNext(0)
'''
a=a[:start]+replacement+a[end:]
grad=once(grad,'applicationIdSuffix = ".s24multirowv8521"',
    'applicationIdSuffix = ".s24geometryv8522"')
grad=once(grad,"versionCode = 8521","versionCode = 8522")
grad=once(grad,'versionName = "85.21-s24-multirow-offline"',
    'versionName = "85.22-s24-geometry-offline"')
assert strings.count("Rota Rápida (V85.21 MULTI-ROW LAB)")==2
strings=strings.replace("Rota Rápida (V85.21 MULTI-ROW LAB)",
    "Rota Rápida (V85.22 GEOMETRIA OFFLINE)")
ET.fromstring(strings)
assert "fun v8522Geometry(" in s
assert "service.v8522Geometry(uri)" in a
assert "verifySendResult(route, 0, 0)" in s
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.22 geometry-only benchmark: short and long tables, two passes, CSV, live paths preserved.")
