"""V85.14: offline failure diagnosis + two safe composition variants.
All changes are limited to the V85.12 gallery benchmark. Never touch live OCR or send.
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
def once(src,old,new):
    n=src.count(old)
    assert n==1,("v8514 anchor",old[:120],n)
    return src.replace(old,new,1)

helpers=r'''
    // Diagnostic only: describe why the already-existing v8512OnePass returned null.
    // This reads ML Kit's result and coordinates without changing acceptance logic.
    private fun v8514Explain(text:Text?, leftBand:Int, bairroX:Int,
                             tolerance:Int):String {
        if(text==null) return "OCR_RESULTADO_NULO"
        data class Item(val raw:String,val x:Int,val y:Int)
        val items=ArrayList<Item>()
        fun add(t:String,r:Rect?) {
            if(r==null || t.isBlank()) return
            items.add(Item(t.trim().replace('\n',' ').take(80),r.centerX(),r.centerY()))
        }
        for(block in text.textBlocks) for(line in block.lines) {
            add(line.text,line.boundingBox)
            for(element in line.elements) add(element.text,element.boundingBox)
        }
        val winner=v8512Best(text,bairroX)
        val anywhere=v8512Best(text,0)
        val exact=Regex("^[A-Z1][- ]?[0-9]{2}$",RegexOption.IGNORE_CASE)
        val cageTokens=items.filter { exact.matches(it.raw.trim()) }
        val inside=cageTokens.filter { it.x<=leftBand }
        val aligned=if(winner==null) emptyList() else inside.filter {
            kotlin.math.abs(it.y-winner.y)<=tolerance
        }
        val codes=aligned.mapNotNull { RouteParser.extractCage(it.raw) }.toSet()
        val cause=when {
            winner==null && anywhere!=null -> "BAIRRO_FORA_DA_FAIXA_OU_GEOMETRIA"
            winner==null -> "BAIRRO_SEM_MATCH_VALIDO"
            cageTokens.isEmpty() -> "GAIOLA_NAO_RECONHECIDA_COMO_TOKEN"
            inside.isEmpty() -> "GAIOLA_FORA_DA_COLUNA"
            aligned.isEmpty() -> "GAIOLA_FORA_DA_LINHA"
            codes.isEmpty() -> "GAIOLA_REJEITADA_PELO_PARSER"
            codes.size>1 -> "MULTIPLAS_GAIOLAS_NA_LINHA"
            else -> "PROVA_GEOMETRICA_DISPONIVEL"
        }
        val tagged=cageTokens.take(24).joinToString(";") {
            it.raw+"@("+it.x+","+it.y+")"
        }
        val bairroHits=items.filter {
            it.x>=bairroX && RouteParser.matchPriority(it.raw)!=null
        }.take(12).joinToString(";") { it.raw+"@("+it.x+","+it.y+")" }
        val near=items.filter {
            winner!=null && kotlin.math.abs(it.y-winner.y)<=tolerance*2
        }.take(18).joinToString(";") { it.raw+"@("+it.x+","+it.y+")" }
        return "motivo="+cause+
            " | bairro="+(winner?.name ?: "NAO_IDENTIFICADO")+
            " y="+(winner?.y?.toString() ?: "-")+
            " | bandaGaiola="+leftBand+" | bairroX="+bairroX+
            " | toleranciaY="+tolerance+
            "\nCANDIDATOS_BAIRRO: "+bairroHits+
            "\nCANDIDATOS_GAIOLA: "+tagged+
            "\nELEMENTOS_PROXIMOS: "+near+
            "\nOCR_TEXTO: "+text.text.replace('\n','|').take(1600)
    }

    private fun v8514Composite(source:Bitmap,cageWidth:Int,
                               x1:Int,x2:Int,gap:Int):Bitmap {
        val total=cageWidth+gap+(x2-x1)
        val out=Bitmap.createBitmap(total,source.height,Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source,Rect(0,0,cageWidth,source.height),
            Rect(0,0,cageWidth,source.height),paint)
        canvas.drawBitmap(source,Rect(x1,0,x2,source.height),
            Rect(cageWidth+gap,0,total,source.height),paint)
        return out
    }

'''
s=once(s,"    private fun v8512OnePass(",helpers+"    private fun v8512OnePass(")
start=s.index('                            end("V85.12 BENCH OFFLINE | imagem="')
end=s.index('\n                        }\n                    }\n                }\n            }\n        } catch',start)
old=s[start:end]
assert old.startswith('                            end("V85.12 BENCH OFFLINE'),old[:100]
base=old.replace('                            end("V85.12 BENCH OFFLINE','                            val v8514BaseReport=("V85.12 BENCH OFFLINE',1)
added=r'''
                            if(single!=null && special!=null) {
                                end(v8514BaseReport+
                                    "\nV85.14 DIAGNOSTICO: OCR unico ja fechou prova; variantes nao executadas.")
                            } else {
                                val diagnostic=v8514Explain(
                                    text1,cageWidth,cageWidth+whiteGap,tolerance
                                )
                                // Variant A: change only white gap (18px -> 48px).
                                val spaced=v8514Composite(crop,cageWidth,x1,x2,48)
                                process(spaced) { spacedText, spacedMs ->
                                    val spacedRoute=spacedText?.let {
                                        v8512OnePass(it,cageWidth,cageWidth+48,tolerance)
                                    }
                                    val spacedParser=spacedText?.let {
                                        parseVisionText(it,spaced.height,detected.rowCount)
                                    }
                                    val spacedDebug=v8514Explain(
                                        spacedText,cageWidth,cageWidth+48,tolerance
                                    )
                                    if(!spaced.isRecycled) spaced.recycle()
                                    // Variant B: keep original gap, enlarge composite 125%.
                                    val original=v8514Composite(crop,cageWidth,x1,x2,18)
                                    val zoom=Bitmap.createScaledBitmap(original,
                                        (original.width*1.25f).toInt().coerceAtLeast(1),
                                        (original.height*1.25f).toInt().coerceAtLeast(1),true)
                                    if(zoom!==original && !original.isRecycled) original.recycle()
                                    val leftScaled=(cageWidth*1.25f).toInt()
                                    val bairroScaled=((cageWidth+18)*1.25f).toInt()
                                    val tolScaled=(tolerance*1.25f).toInt().coerceAtLeast(1)
                                    process(zoom) { zoomText, zoomMs ->
                                        val zoomRoute=zoomText?.let {
                                            v8512OnePass(it,leftScaled,bairroScaled,tolScaled)
                                        }
                                        val zoomParser=zoomText?.let {
                                            parseVisionText(it,zoom.height,detected.rowCount)
                                        }
                                        val zoomDebug=v8514Explain(
                                            zoomText,leftScaled,bairroScaled,tolScaled
                                        )
                                        if(!zoom.isRecycled) zoom.recycle()
                                        end(v8514BaseReport+
                                            "\nV85.14 DIAGNOSTICO ORIGINAL 100%: "+diagnostic+
                                            "\nV85.14 VARIANTE GAP48: "+shown(spacedRoute)+
                                            " | parser="+shown(spacedParser)+
                                            " | OCR="+spacedMs+"ms | "+same(spacedRoute)+
                                            "\nDETALHES GAP48: "+spacedDebug+
                                            "\nV85.14 VARIANTE ZOOM125: "+shown(zoomRoute)+
                                            " | parser="+shown(zoomParser)+
                                            " | OCR="+zoomMs+"ms | "+same(zoomRoute)+
                                            "\nDETALHES ZOOM125: "+zoomDebug+
                                            "\nVARIANTES SOMENTE DIAGNOSTICO. NENHUM ENVIO.")
                                    }
                                }
                            }'''
s=s[:start]+base+added+s[end:]
assert s.count('v8514Explain(')==4
assert s.count('v8514Composite(')==3
assert 'end(v8514BaseReport+' in s
# Improve bench UI so user can find the new single-image diagnostics quickly.
ui=once(ui,'pick.text="V85.12: TESTAR 3 OCRs EM IMAGEM (SEM ENVIO)"',
            'pick.text="V85.14: DIAGNOSTICAR UMA IMAGEM (SEM ENVIO)"')
ui=once(ui,'v8513BatchButton.text="V85.13: COMPARAR VARIAS IMAGENS (SEM ENVIO)"',
            'v8513BatchButton.text="V85.14: COMPARAR VARIAS IMAGENS (SEM ENVIO)"')
gradle=once(gradle,'applicationIdSuffix = ".s24batchv8513"',
            'applicationIdSuffix = ".s24diagv8514"')
gradle=once(gradle,"versionCode = 8513","versionCode = 8514")
gradle=once(gradle,'versionName = "85.13-s24-batch-three-ocr-offline"',
            'versionName = "85.14-s24-rosario-e08-diagnostic"')
assert strings.count("Rota Rápida (V85.13 OCR LOTE OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.13 OCR LOTE OFFLINE)",
                        "Rota Rápida (V85.14 OCR DIAG OFFLINE)")
ET.fromstring(strings)
for tag in ["setExecutor(v859OcrHintExecutor)","verifySendResult(route, 0, 0)",
            "v858ConfirmEditorItems(root)","ModalFilter.filter(",
            "isFeuRosaRowV684","sendRouteInCurrentChat(route)","V69 GRUPO FECHADO"]:
    assert tag in s,tag
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
a.write_text(ui,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.14: detailed ML Kit boxes and failure reason, 48px gap and 125% zoom, offline-only.")
