"""V85.19: offline SINGLE FIRST -> original two OCR fallback, compare reference.
Production processing/WhatsApp sending is untouched.
Uses V85.18 two recognizer modes and V85.12 crop/route helpers.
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
    n=src.count(old)
    assert n==1,(old[:120],n)
    return src.replace(old,new,1)

routine=r'''
    // V85.19: compute an actual single-first wall time. Independently validate
    // ALL candidates against the legacy two-OCR reference, including successes.
    // Reference runs AFTER the candidate so it does not delay fast-path timing.
    // Never calls WhatsApp, sendRoute, or accessibility click.
    fun v8519FastFirst(uri:android.net.Uri, modeB:Boolean=false, finished:(String)->Unit) {
        if(v8512BenchBusy || processing || Prefs.isEnabled(this) || v84Destroyed) {
            finished("ERRO|automacao_deve_ficar_desligada"); return
        }
        v8512BenchBusy=true
        val allAt=SystemClock.elapsedRealtime()
        var dense:Bitmap?=null
        fun finish(result:String) {
            try { dense?.takeUnless { it.isRecycled }?.recycle() } catch (_:Throwable) {}
            v8512BenchBusy=false
            finished(result)
        }
        val engine=try { if(modeB) v8518EngineB() else recognizer }
            catch(error:Throwable) {
                finish("ERRO|engine:"+error.javaClass.simpleName); return
            }
        try {
            val source=contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            } ?: run { finish("ERRO|decode"); return }
            val detected=detectLargeTableCrop(source)
            if(detected==null || detected.rowCount<8) {
                if(detected!=null && detected.bitmap!==source &&
                    !detected.bitmap.isRecycled) detected.bitmap.recycle()
                if(!source.isRecycled) source.recycle()
                finish("FORA_ESCOPO|detector"); return
            }
            var crop=ModalFilter.filter(source,detected.bitmap,detected.topOffset,
                Prefs.includeFake(this))
            if(!source.isRecycled) source.recycle()
            val desired=((detected.rowCount*28f)/crop.height.toFloat())
                .coerceIn(1.15f,1.85f)
            val maximum=(2400f/maxOf(crop.width,crop.height).toFloat())
                .coerceAtLeast(1f)
            val scale=minOf(desired,maximum)
            if(scale>1.04f) {
                val scaled=Bitmap.createScaledBitmap(crop,
                    (crop.width*scale).toInt().coerceAtLeast(1),
                    (crop.height*scale).toInt().coerceAtLeast(1),true)
                if(scaled!==crop) { if(!crop.isRecycled) crop.recycle(); crop=scaled }
            }
            dense=crop
            val safe=detected.widthRatio.coerceIn(0.42f,0.90f)
            val anchor=detected.agencyRatio in 0.42f..0.95f ||
                (v76LeftShiftAccepted && detected.agencyRatio in 0.365f..0.42f)
            val leftRatio:Float
            val rightRatio:Float
            if(anchor) {
                val anchorX=(detected.agencyRatio/safe).coerceIn(0.20f,0.995f)
                leftRatio=(anchorX-0.18f/safe).coerceIn(0.02f,0.94f)
                rightRatio=anchorX.coerceIn(leftRatio+0.12f,0.995f)
            } else {
                leftRatio=(0.270f/safe).coerceIn(0.45f,0.72f)
                rightRatio=0.975f.coerceAtLeast(leftRatio+0.16f)
            }
            val x1=(crop.width*leftRatio).toInt().coerceIn(0,crop.width-2)
            val x2=(crop.width*rightRatio).toInt().coerceIn(x1+2,crop.width)
            if(x2-x1<80) { finish("FORA_ESCOPO|bairro_estreito"); return }
            val bandRatio=if(detected.agencyRatio<=0.55f) 0.115f
                else minOf(0.115f,(0.052f/safe).coerceAtLeast(0.055f))
            val cageWidth=maxOf(52,(crop.width*bandRatio).toInt())
                .coerceAtMost(crop.width)
            val whiteGap=18
            val totalW=cageWidth+whiteGap+(x2-x1)
            val rowPitch=crop.height.toFloat()/detected.rowCount.toFloat()
            val tolerance=maxOf(4,(rowPitch*0.46f).toInt())
            val composite=Bitmap.createBitmap(totalW,crop.height,Bitmap.Config.ARGB_8888)
            val canvas=android.graphics.Canvas(composite)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(crop,Rect(0,0,cageWidth,crop.height),
                Rect(0,0,cageWidth,crop.height),paint)
            canvas.drawBitmap(crop,Rect(x1,0,x2,crop.height),
                Rect(cageWidth+whiteGap,0,totalW,crop.height),paint)
            val readyAt=SystemClock.elapsedRealtime()
            fun process(bmp:Bitmap, done:(Text?,Long)->Unit) {
                val at=SystemClock.elapsedRealtime()
                try {
                    engine.process(InputImage.fromBitmap(bmp,0)).addOnCompleteListener {task ->
                        done(if(task.isSuccessful) task.result else null,
                            SystemClock.elapsedRealtime()-at)
                    }
                } catch (_:Throwable) { done(null,SystemClock.elapsedRealtime()-at) }
            }
            process(composite) { singleText,singleMs ->
                val candidate=singleText?.let {
                    v8512OnePass(it,cageWidth,cageWidth+whiteGap,tolerance)
                }
                composite.recycle()
                val fastWall=SystemClock.elapsedRealtime()-allAt
                val bairro=Bitmap.createBitmap(crop,x1,0,x2-x1,crop.height)
                process(bairro) {bairroText,bairroMs ->
                    val best=bairroText?.let {v8512Best(it)}
                    bairro.recycle()
                    if(best==null) {
                        val status=if(candidate!=null) "CANDIDATO_SEM_REFERENCIA"
                            else "AMBOS_SEM_PROVA"
                        finish("OK|"+status+"|"+(candidate?.let{
                            it.neighborhood+" -> "+it.cage
                        } ?: "SEM_PROVA")+"|SEM_PROVA|"+singleMs+"|"+
                            fastWall+"|"+bairroMs+"|0|"+
                            (SystemClock.elapsedRealtime()-allAt))
                        return@process
                    }
                    val half=maxOf(10,(rowPitch*0.46f).toInt())
                    val top=(best.y-half).coerceIn(0,crop.height-1)
                    val bottom=(best.y+half+1).coerceIn(top+1,crop.height)
                    val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)
                    val ratio=minOf(3.8f,(900f/slice.width.toFloat()).coerceAtLeast(1f))
                    val cageBmp=if(ratio>1.05f) Bitmap.createScaledBitmap(slice,
                        (slice.width*ratio).toInt().coerceAtLeast(1),
                        (slice.height*ratio).toInt().coerceAtLeast(1),true)
                        else slice
                    if(cageBmp!==slice) slice.recycle()
                    process(cageBmp) {cageText,cageMs ->
                        val cageCode=cageText?.text?.let {RouteParser.extractCage(it)}
                        cageBmp.recycle()
                        val baseline=cageCode?.let {
                            RouteResult(best.name,it,best.priority)
                        }
                        val status=when {
                            candidate==null && baseline!=null -> "FALLBACK"
                            candidate==null -> "AMBOS_SEM_PROVA"
                            baseline==null -> "CANDIDATO_SEM_REFERENCIA"
                            candidate.neighborhood==baseline.neighborhood &&
                                candidate.cage==baseline.cage &&
                                candidate.priorityIndex==baseline.priorityIndex -> "IGUAL"
                            else -> "DIVERGENTE_NAO_SEGURO"
                        }
                        fun show(route:RouteResult?):String=route?.let {
                            it.neighborhood+" -> "+it.cage
                        } ?: "SEM_PROVA"
                        finish("OK|"+status+"|"+show(candidate)+"|"+show(baseline)+
                            "|"+singleMs+"|"+fastWall+"|"+bairroMs+"|"+cageMs+
                            "|"+(SystemClock.elapsedRealtime()-allAt))
                    }
                }
            }
        } catch(error:Throwable) {
            finish("ERRO|"+error.javaClass.simpleName)
        }
    }

'''
s=once(s,"    private data class BairroFirstHit(",routine+"    private data class BairroFirstHit(")
# Do not change live readDenseBairroFirst, cage parsing, or send logic.
a=once(a,'v8513BatchButton.text="V85.18: COMPARAR OCR A/B (SEM ENVIO)"',
       'v8513BatchButton.text="V85.19: OCR UNICO + FALLBACK OFFLINE"')
a=once(a,'"RotaRapida-V8518-Resultados-AB.csv"',
       '"RotaRapida-V8519-FastFirst.csv"')
start=a.index("        fun runNext(step:Int) {",a.index("    private fun v8513BeginBatch("))
end=a.index("        runNext(0)\n",start)+len("        runNext(0)\n")
loop=r'''        // Same images, balanced ABBA, two passes per OCR executor.
        // Format: OK|status|candidate|reference|singleOCRms|fastWallms|
        //         bairroOCRms|cageOCRms|validationWallms
        val pattern=listOf(false,true,true,false)
        val totalRuns=selected.size*pattern.size
        fun runNext(step:Int) {
            if(step>=totalRuns || Prefs.isEnabled(this)) {
                v8513Working=false
                v8513BatchButton.isEnabled=true
                val header="arquivo;modo;repeticao;status;candidato;referencia;"+
                    "ocr_unico_ms;tempo_rapido_ms;ocr_bairro_ref_ms;"+
                    "ocr_gaiola_ref_ms;tempo_validacao_total_ms"
                val rows=v8513Results.map {(tag,result) ->
                    val p=tag.split("|",limit=3)
                    val v=result.split("|")
                    listOf(p.getOrElse(2){tag},p.getOrElse(0){""},
                        p.getOrElse(1){""},v.getOrElse(1){"ERRO"},
                        v.getOrElse(2){""},v.getOrElse(3){""},
                        v.getOrElse(4){""},v.getOrElse(5){""},
                        v.getOrElse(6){""},v.getOrElse(7){""},
                        v.getOrElse(8){""}).joinToString(";"){v8513CsvCell(it)}
                }
                v8513Csv=header+"\n"+rows.joinToString("\n")+"\n"
                v8513Export.isEnabled=rows.isNotEmpty()
                val statuses=v8513Results.groupingBy {
                    it.second.split("|").getOrElse(1){"ERRO"}
                }.eachCount()
                v8512Report.text="V85.19 FAST FIRST OFFLINE\n"+
                    "Imagens="+selected.size+" | testes="+v8513Results.size+
                    "\nResultados="+statuses.toString()+
                    "\nIGUAL = concordancia, nao prova independente."+
                    "\nFALLBACK = OCR unico falhou; 2 OCR recuperaram."+
                    "\nEsta versao NAO ativa envio pelo metodo experimental."+
                    "\nExporte o CSV e envie para analise."+
                    (if(step<totalRuns) "\nInterrompido." else "")
                return
            }
            val index=step/pattern.size
            val turn=step%pattern.size
            val modeB=pattern[turn]
            val mode=if(modeB) "B" else "A"
            val repeat=if(turn<2) "R1" else "R2"
            val uri=selected[index]
            val name=v8513Name(uri,"imagem_"+(index+1))
            v8512Report.text="V85.19 TESTE "+(step+1)+"/"+totalRuns+
                "\n"+name+" modo="+mode+" | SEM ENVIO"
            val tagged=mode+"|"+repeat+"|"+name
            try {
                service.v8519FastFirst(uri,modeB) {report ->
                    runOnUiThread {
                        v8513Results.add(tagged to report)
                        runNext(step+1)
                    }
                }
            } catch(error:Exception) {
                v8513Results.add(tagged to ("ERRO|"+error.javaClass.simpleName))
                runNext(step+1)
            }
        }
        runNext(0)
'''
a=a[:start]+loop+a[end:]
grad=once(grad,'applicationIdSuffix = ".s24benchmarkv8518"',
    'applicationIdSuffix = ".s24fastfirstv8519"')
grad=once(grad,'versionCode = 8518','versionCode = 8519')
grad=once(grad,'versionName = "85.18-s24-ab-batch-offline"',
    'versionName = "85.19-s24-fast-first-offline"')
assert strings.count("Rota Rápida (V85.18 BENCHMARK AB)")==2
strings=strings.replace("Rota Rápida (V85.18 BENCHMARK AB)",
    "Rota Rápida (V85.19 FAST FIRST)")
ET.fromstring(strings)
for mark in ("fun v8519FastFirst(","runOcrWarmV66()",
    "v858ConfirmEditorItems(root)","verifySendResult(route, 0, 0)",
    "readDenseCageOnly("):
    assert mark in s,mark
assert "sendSmsOnlyV664(" not in s
assert "service.v8519FastFirst(uri,modeB)" in a
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.19 offline only: OCR single first, two-OCR validation, ABBA CSV; no live send changes")
