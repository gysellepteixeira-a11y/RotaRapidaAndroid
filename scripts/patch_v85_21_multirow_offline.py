"""V85.21 offline multi-row visual training-set collection.
Unlike V85.20 (only winning row), extract visual fingerprints for every
OCR-labelled priority bairro row. Evaluate leave-one-image-out on distinct
image files, not the repeated ABBA passes. No WhatsApp production changes.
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
    assert src.count(old)==1,(old[:120],src.count(old))
    return src.replace(old,new,1)
# The original ML Kit OCR step already returns all lines. Use them for
# labels ONLY in offline calibration. Nothing is predicted from live pixel
# matching; no WhatsApp action occurs.
helper=r'''
    private fun v8521AllLabeledRows(text:Text?,dense:Bitmap,
        x1:Int,x2:Int,rowPitch:Float):String {
        if(text==null) return ""
        val outputs=LinkedHashMap<String,String>()
        val half=maxOf(10,(rowPitch*0.46f).toInt())
        val limit=minOf(100,dense.height)
        for(block in text.textBlocks) for(line in block.lines) {
            if(RouteParser.isFeuRosaRowV684(line.text)) continue
            val hits=ArrayList<Pair<String,Rect>>()
            fun hit(raw:String,rect:Rect?) {
                if(rect==null) return
                val match=RouteParser.matchPriority(raw) ?: return
                hits.add(match.second to rect)
            }
            hit(line.text,line.boundingBox)
            for(element in line.elements) hit(element.text,element.boundingBox)
            for((name,rect) in hits) {
                val y=rect.centerY().coerceIn(0,dense.height-1)
                val row=(y/rowPitch).toInt()
                val key=name+"@"+row
                if(outputs.containsKey(key) || outputs.size>=100) continue
                val top=(y-half).coerceIn(0,dense.height-1)
                val bottom=(y+half+1).coerceIn(top+1,dense.height)
                if(bottom-top<3 || x2-x1<80) continue
                val fingerprint=v8520RowDescriptor(dense,x1,top,x2-x1,bottom-top).first
                outputs[key]=name+"~"+row+"~"+fingerprint
            }
        }
        return outputs.values.joinToString(",")
    }

'''
s=once(s,"    // V85.19: compute an actual single-first wall time.",helper+"    // V85.19: compute an actual single-first wall time.")
s=once(s,
    '''                    val pixelDescriptor=v8520RowDescriptor(crop,x1,top,
                        x2-x1,bottom-top)
                    val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)''',
    '''                    val pixelDescriptor=v8520RowDescriptor(crop,x1,top,
                        x2-x1,bottom-top)
                    val v8521AllAt=SystemClock.elapsedRealtimeNanos()
                    val v8521Rows=v8521AllLabeledRows(bairroText,crop,x1,x2,rowPitch)
                    val v8521AllUs=(SystemClock.elapsedRealtimeNanos()-v8521AllAt)/1000L
                    val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)''')
s=once(s,
    '''                            "|"+best.y+"|"+detected.rowCount)
                    }
                }
            }''',
    '''                            "|"+best.y+"|"+detected.rowCount+
                            "|"+v8521Rows+"|"+v8521AllUs)
                    }
                }
            }''')
a=once(a,
    'v8513BatchButton.text="V85.20: TESTAR ASSINATURAS VISUAIS"',
    'v8513BatchButton.text="V85.21: TESTAR LINHAS VISUAIS"')
a=once(a,
    '"RotaRapida-V8520-Assinaturas-Visuais.csv"',
    '"RotaRapida-V8521-Linhas-Visuais.csv"')
a=once(a,
    '''                    "assinatura_visual;tempo_assinatura_ms;y_linha;linhas_detectadas"''',
    '''                    "assinatura_visual;tempo_assinatura_ms;y_linha;linhas_detectadas;"+
                    "linhas_rotuladas_ocr;tempo_descritores_us"''')
a=once(a,
    '''                        v.getOrElse(12){""}).joinToString(";"){v8513CsvCell(it)}''',
    '''                        v.getOrElse(12){""},v.getOrElse(13){""},
                        v.getOrElse(14){""}).joinToString(";"){v8513CsvCell(it)}''')
# Keep the V85.20 selected-row report for comparison.
# New evaluation excludes all repeats of the same file from the training
# group and abstains if nobody from another file has the same label.
marker='''                v8512Report.text="V85.20 VISUAL ROW LAB\\n"+'''
assert marker in a
evaluate=r'''                data class Row(val file:String,val name:String,val bits:ByteArray)
                val byFile=LinkedHashMap<String,List<Row>>()
                for((tag,result) in v8513Results) {
                    val file=tag.split("|",limit=3).getOrNull(2) ?: continue
                    if(byFile.containsKey(file)) continue
                    val fields=result.split("|")
                    val data=fields.getOrNull(13).orEmpty()
                    val rows=ArrayList<Row>()
                    for(token in data.split(",")) {
                        val cells=token.split("~",limit=3)
                        if(cells.size!=3) continue
                        try {
                            rows.add(Row(file,cells[0],
                                android.util.Base64.decode(cells[2],
                                    android.util.Base64.NO_WRAP)))
                        } catch (_:Exception) {}
                    }
                    byFile[file]=rows
                }
                val datasetRows=byFile.values.flatten()
                val classes=datasetRows.groupBy {it.name}
                    .mapValues {(_,r)->r.map {it.file}.distinct().size}
                fun hd(a:ByteArray,b:ByteArray):Int {
                    if(a.size!=b.size) return Int.MAX_VALUE
                    var out=0
                    for(i in a.indices) out+=java.lang.Integer.bitCount(
                        (a[i].toInt() xor b[i].toInt()) and 255)
                    return out
                }
                var evaluated=0
                var matched=0
                var unsupported=0
                var rejected=0
                var wrong=0
                for(row in datasetRows) {
                    val training=datasetRows.asSequence().filter {it.file!=row.file}
                        .map {it to hd(it.bits,row.bits)}
                        .filter {it.second<Int.MAX_VALUE}
                        .sortedBy {it.second}.take(2).toList()
                    if(training.isEmpty()) {unsupported++;continue}
                    // If no independently observed example of THIS label,
                    // success is impossible; count missing-class separately.
                    if(training.none {it.first.name==row.name} &&
                        classes.getOrDefault(row.name,0)<2) {
                        unsupported++; continue
                    }
                    evaluated++
                    val first=training[0]
                    val gap=if(training.size>1) training[1].second-first.second else 0
                    // Report provisional prediction only with hard thresholds.
                    if(first.second>40 || gap<12) {rejected++;continue}
                    if(first.first.name==row.name) matched++ else wrong++
                }
                val rowSummary="\nV85.21 TODAS LINHAS: "+datasetRows.size+
                    " templates OCR, arquivos="+byFile.size+
                    " | classes_com_2_arquivos="+classes.count {it.value>=2}+
                    "\nLOFO avaliadas="+evaluated+
                    " | aceitas_certas="+matched+
                    " | aceitas_erradas="+wrong+
                    " | abstencoes="+rejected+
                    " | classe_sem_exemplo="+unsupported+
                    "\nOs rotulos sao do OCR, NAO verificados manualmente."+
                    "\nNao avalia detector em 5 imagens rejeitadas; nenhum envio."
'''
a=a.replace(marker,evaluate+'                v8512Report.text="V85.21 MULTI-ROW LAB\\n"+',1)
a=once(a,
    r'''                    "\nExporte o CSV e envie para analise."+visualSummary+''',
    r'''                    "\nExporte o CSV e envie para analise."+visualSummary+rowSummary+''')
grad=once(grad,'applicationIdSuffix = ".s24visualrowv8520"',
          'applicationIdSuffix = ".s24multirowv8521"')
grad=once(grad,'versionCode = 8520','versionCode = 8521')
grad=once(grad,'versionName = "85.20-s24-visual-row-offline"',
          'versionName = "85.21-s24-multirow-offline"')
assert strings.count("Rota Rápida (V85.20 VISUAL ROW LAB)")==2
strings=strings.replace("Rota Rápida (V85.20 VISUAL ROW LAB)",
    "Rota Rápida (V85.21 MULTI-ROW LAB)")
ET.fromstring(strings)
assert "fun v8521AllLabeledRows(" in s
assert "verifySendResult(route, 0, 0)" in s
assert "service.v8519FastFirst(uri,modeB)" in a
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.21 all priority-labeled rows + independent-image matching, offline only.")
