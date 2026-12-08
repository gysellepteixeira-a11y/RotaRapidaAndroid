"""V85.23: geometry-detected Bairro/Gaiola + two small OCR jobs.
All tests offline, read gallery images; strict uncertainty -> SEM_PROVA.
App's live WhatsApp sending and detection are unchanged.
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
def once(src,old,new):
    assert src.count(old)==1,(old[:100],src.count(old))
    return src.replace(old,new,1)
impl=r'''
    // V85.23 OFFLINE: the green/orange agency pills mark a column;
    // its immediate left grid cell is Bairro, leftmost cell is Gaiola.
    // This is a hypothesis tested, NOT used in production sending.
    fun v8523GeoOcr(uri:android.net.Uri, finished:(String)->Unit) {
        if(v8512BenchBusy || processing || Prefs.isEnabled(this) || v84Destroyed) {
            finished("OFF|AUTOMACAO_ATIVA"); return
        }
        v8512BenchBusy=true
        val allAt=SystemClock.elapsedRealtimeNanos()
        var source:Bitmap?=null
        fun end(result:String) {
            try {source?.takeUnless {it.isRecycled}?.recycle()} catch (_:Throwable) {}
            v8512BenchBusy=false
            finished(result)
        }
        Thread({
            try {
                source=contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
                val src=source ?: run {end("ERRO|DECODE");return@Thread}
                val w=src.width
                val h=src.height
                if(w<200 || h<45 || w.toLong()*h>3500000L) {
                    end("ERRO|DIMENSOES");return@Thread
                }
                val pixels=IntArray(w*h)
                src.getPixels(pixels,0,w,0,0,w,h)
                val geomAt=SystemClock.elapsedRealtimeNanos()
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
                val geomUs=(SystemClock.elapsedRealtimeNanos()-geomAt)/1000L
                if(cuts.size<5 || gridY.size<2) {
                    end("SEM_PROVA|GEOMETRIA_INSUFICIENTE|"+geomUs);return@Thread
                }
                // Score each cell by repeated green/orange color in its
                // interior BELOW the header; orange row highlights alone
                // must not dominate all other rows.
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
                val bestAgency=scores.indices.maxByOrNull {scores[it]} ?: -1
                if(bestAgency<2 || bestAgency>=scores.size-1 ||
                    scores[bestAgency]<0.035f) {
                    end("SEM_PROVA|AGENCIA_AMBIGUA|"+geomUs+
                        "|"+scores.joinToString(","));return@Thread
                }
                val bairroLeft=cuts[bestAgency-1]+2
                val bairroRight=cuts[bestAgency]-2
                val cageLeft=(cuts[0]+2).coerceAtLeast(0)
                val cageRight=cuts[1]-2
                if(bairroRight-bairroLeft<70 || cageRight-cageLeft<25) {
                    end("SEM_PROVA|COLUNAS_ESTREITAS|"+geomUs);return@Thread
                }
                val headerBottom=gridY.first().coerceIn(8,h-12)
                val contentTop=(headerBottom+1).coerceAtMost(h-8)
                val contentHeight=h-contentTop
                val prepUs=(SystemClock.elapsedRealtimeNanos()-allAt)/1000L
                val bairro=Bitmap.createBitmap(src,bairroLeft,contentTop,
                    bairroRight-bairroLeft,contentHeight)
                val ocrAt=SystemClock.elapsedRealtimeNanos()
                try {
                    recognizer.process(InputImage.fromBitmap(bairro,0))
                        .addOnCompleteListener {task ->
                            val bairroMs=(SystemClock.elapsedRealtimeNanos()-ocrAt)/1000000L
                            val hit=if(task.isSuccessful) v8512Best(task.result) else null
                            bairro.recycle()
                            if(hit==null) {
                                end("SEM_PROVA|BAIRRO_OCR|"+geomUs+"|"+prepUs+
                                    "|"+bairroMs+"|"+bestAgency)
                            } else {
                                val center=(contentTop+hit.y).coerceIn(contentTop,h-1)
                                // Grid can provide a precise row crop. Use fallback
                                // pitch-based crop when a boundary is missing.
                                val above=gridY.filter {it<center}.lastOrNull()
                                    ?: (center-12).coerceAtLeast(contentTop)
                                val below=gridY.firstOrNull {it>center}
                                    ?: (center+12).coerceAtMost(h)
                                val y1=(above+1).coerceIn(contentTop,h-2)
                                val y2=(below-1).coerceIn(y1+2,h)
                                val slice=Bitmap.createBitmap(src,cageLeft,y1,
                                    cageRight-cageLeft,y2-y1)
                                val ratio=minOf(3.8f,
                                    (850f/slice.width.toFloat()).coerceAtLeast(1f))
                                val cage=if(ratio>1.05f)
                                    Bitmap.createScaledBitmap(slice,
                                        (slice.width*ratio).toInt(),
                                        (slice.height*ratio).toInt(),true)
                                    else slice
                                if(cage!==slice) slice.recycle()
                                val cageAt=SystemClock.elapsedRealtimeNanos()
                                try {
                                    recognizer.process(InputImage.fromBitmap(cage,0))
                                        .addOnCompleteListener {ct ->
                                            val cageMs=(SystemClock.elapsedRealtimeNanos()-cageAt)/1000000L
                                            val code=if(ct.isSuccessful)
                                                RouteParser.extractCage(ct.result.text) else null
                                            cage.recycle()
                                            val candidate=if(code!=null)
                                                hit.name+" -> "+code else "SEM_PROVA"
                                            val status=if(code!=null) "CANDIDATO" else "SEM_PROVA"
                                            val totalUs=(SystemClock.elapsedRealtimeNanos()-allAt)/1000L
                                            end("OK|"+status+"|"+candidate+"|"+
                                                geomUs+"|"+prepUs+"|"+bairroMs+
                                                "|"+cageMs+"|"+totalUs+"|"+
                                                bestAgency+"|"+bairroLeft+"|"+
                                                bairroRight+"|"+cageLeft+"|"+
                                                cageRight+"|"+gridY.size+
                                                "|"+gridX.size)
                                        }
                                } catch(error:Throwable) {
                                    cage.recycle()
                                    end("ERRO|GAIOLA:"+error.javaClass.simpleName)
                                }
                            }
                        }
                } catch(error:Throwable) {
                    bairro.recycle()
                    end("ERRO|BAIRRO:"+error.javaClass.simpleName)
                }
            } catch(error:Throwable) {
                end("ERRO|"+error.javaClass.simpleName)
            }
        },"RotaGeoOCR8523").start()
    }

'''
s=once(s,"    // V85.19: compute an actual single-first wall time.",impl+"    // V85.19: compute an actual single-first wall time.")
a=once(a,'v8513BatchButton.text="V85.22: TESTAR GEOMETRIA SEM OCR"',
       'v8513BatchButton.text="V85.23: GEOMETRIA + OCR RESTRITO"')
a=once(a,'"RotaRapida-V8522-Geometria.csv"',
       '"RotaRapida-V8523-Geometria-OCR.csv"')
start=a.index("        fun runNext(step:Int) {",a.index("    private fun v8513BeginBatch("))
end=a.index("        runNext(0)\n",start)+len("        runNext(0)\n")
replacement=r'''        // One candidate and one reference per image, twice.
        // References use the original V85.19 offline two-OCR reference
        // and are intentionally excluded from candidate wall timing.
        val total=selected.size*2
        fun runNext(step:Int) {
            if(step>=total || Prefs.isEnabled(this)) {
                v8513Working=false
                v8513BatchButton.isEnabled=true
                val header=listOf("arquivo","repeticao",
                    "geometria_status","rota_geometria",
                    "geometria_us","preparo_us","bairro_ms","gaiola_ms",
                    "tempo_candidato_us","agencia_indice",
                    "bairro_x1","bairro_x2","gaiola_x1","gaiola_x2",
                    "linhas_detectadas","colunas_detectadas",
                    "referencia_status","referencia_rota",
                    "referencia_ocr_bairro_ms","referencia_ocr_gaiola_ms",
                    "referencia_total_ms","concordancia","relatorio_geometria")
                val rows=v8513Results.map {(tag,report)->
                    val name=tag.substringAfter("|")
                    val repeat=tag.substringBefore("|")
                    val parts=report.split("##REFERENCE##",limit=2)
                    val cand=parts[0].split("|")
                    val ref=parts.getOrElse(1){""}.split("|")
                    val candOk=cand.getOrElse(0){""}=="OK"
                    val refOk=ref.getOrElse(0){""}=="OK"
                    val candidate=if(candOk) cand.getOrElse(2){""} else ""
                    val baseline=if(refOk) ref.getOrElse(3){""} else ""
                    val agree=when {
                        candidate.isEmpty() || candidate=="SEM_PROVA" -> "SEM_PROVA"
                        baseline.isEmpty() || baseline=="SEM_PROVA" -> "SEM_REFERENCIA"
                        candidate==baseline -> "IGUAL"
                        else -> "DIVERGENTE"
                    }
                    val cells=ArrayList<String>()
                    cells.add(name);cells.add(repeat)
                    cells.add(cand.getOrElse(1){"ERRO"})
                    cells.add(candidate)
                    for(i in 3..14) cells.add(if(candOk) cand.getOrElse(i){""} else "")
                    cells.add(ref.getOrElse(1){"SEM_REFERENCIA"})
                    cells.add(baseline)
                    cells.add(ref.getOrElse(6){""})
                    cells.add(ref.getOrElse(7){""})
                    cells.add(ref.getOrElse(8){""})
                    cells.add(agree)
                    cells.add(parts[0])
                    cells.joinToString(";"){v8513CsvCell(it)}
                }
                v8513Csv=header.joinToString(";")+"\n"+
                    rows.joinToString("\n")+"\n"
                v8513Export.isEnabled=rows.isNotEmpty()
                val agreement=v8513Results.count { (_,report)->
                    val parts=report.split("##REFERENCE##",limit=2)
                    val c=parts[0].split("|")
                    val r=parts.getOrElse(1){""}.split("|")
                    c.getOrElse(0){""}=="OK" &&
                        c.getOrElse(2){""}!="SEM_PROVA" &&
                        c.getOrElse(2){""}==r.getOrElse(3){""}
                }
                v8512Report.text="V85.23 GEOMETRIA + OCR OFFLINE\n"+
                    "Imagens="+selected.size+" | execucoes="+v8513Results.size+
                    "\nRotas iguais a referencia="+agreement+
                    "\nSem referencia nao significa erro de rota."+
                    "\nOCR de referencia separado do tempo candidato."+
                    "\nNenhuma mensagem enviada. Exporte CSV."
                return
            }
            val index=step/2
            val repeat="R"+(step%2+1)
            val uri=selected[index]
            val name=v8513Name(uri,"imagem_"+(index+1))
            v8512Report.text="V85.23 "+(step+1)+"/"+total+
                "\n"+name+" | SEM ENVIO"
            try {
                service.v8523GeoOcr(uri) {candidate->
                    // The existing reference cannot evaluate all short tables:
                    // it may return FORA_ESCOPO, which is exported explicitly.
                    service.v8519FastFirst(uri,false) {baseline->
                        runOnUiThread {
                            v8513Results.add((repeat+"|"+name) to
                                (candidate+"##REFERENCE##"+baseline))
                            runNext(step+1)
                        }
                    }
                }
            } catch(error:Throwable) {
                v8513Results.add((repeat+"|"+name) to
                    ("ERRO|"+error.javaClass.simpleName))
                runNext(step+1)
            }
        }
        runNext(0)
'''
a=a[:start]+replacement+a[end:]
grad=once(grad,'applicationIdSuffix = ".s24geometryv8522"',
    'applicationIdSuffix = ".s24geoocrv8523"')
grad=once(grad,"versionCode = 8522","versionCode = 8523")
grad=once(grad,'versionName = "85.22-s24-geometry-offline"',
    'versionName = "85.23-s24-geometry-ocr-offline"')
assert strings.count("Rota Rápida (V85.22 GEOMETRIA OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.22 GEOMETRIA OFFLINE)",
    "Rota Rápida (V85.23 GEOMETRIA OCR)")
ET.fromstring(strings)
assert "fun v8523GeoOcr(" in s
assert "service.v8523GeoOcr(uri)" in a
assert "verifySendResult(route, 0, 0)" in s
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.23 geometry + restricted OCR, separate original reference, offline only.")
