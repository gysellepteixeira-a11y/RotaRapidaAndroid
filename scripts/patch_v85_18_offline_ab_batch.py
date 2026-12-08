"""V85.18 offline ABBA benchmark: two real ML Kit executor configurations.

A uses existing V85.9 OCR recognizer (dedicated worker, ADPF).
B uses ML Kit default options. Both use identical offline OCR image paths.
Not a simulation of whole old APK versions, and not an accuracy oracle.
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
    assert n==1,(old[:100],n)
    return src.replace(old,new,1)

s=once(s,"    @Volatile private var v8512BenchBusy=false",'''    private var v8518DefaultEngine:com.google.mlkit.vision.text.TextRecognizer?=null
    private fun v8518EngineB():com.google.mlkit.vision.text.TextRecognizer {
        val existing=v8518DefaultEngine
        if(existing!=null) return existing
        return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
            v8518DefaultEngine=it
        }
    }
    @Volatile private var v8512BenchBusy=false''')
s=once(s,"fun v8512Bench(uri:android.net.Uri, finished:(String)->Unit) {",
    "fun v8512Bench(uri:android.net.Uri, modeB:Boolean=false, finished:(String)->Unit) {")
s=once(s,"        v8512BenchBusy=true\n        val totalAt=SystemClock.elapsedRealtime()",
    '''        v8512BenchBusy=true
        val engine=try { if(modeB) v8518EngineB() else recognizer } catch(error:Throwable) {
            v8512BenchBusy=false
            finished("Falha ao iniciar OCR: "+(error.message ?: "sem detalhes"))
            return
        }
        val totalAt=SystemClock.elapsedRealtime()''')
start=s.index("    fun v8512Bench(")
end=s.index("\n    private data class BairroFirstHit(",start)
part=s[start:end]
part=once(part,"recognizer.process(InputImage.fromBitmap(bmp,0))",
          "engine.process(InputImage.fromBitmap(bmp,0))")
part=once(part,'end("V85.12 BENCH OFFLINE | imagem="+dims',
    'end("V85.18 MODO "+(if(modeB) "B_DEFAULT" else "A_ADPF")+"\\nV85.12 BENCH OFFLINE | imagem="+dims')
s=s[:start]+part+s[end:]
s=once(s,"        if(v8512CurrentService===this) v8512CurrentService=null",
    '''        if(v8512CurrentService===this) v8512CurrentService=null
        try { v8518DefaultEngine?.close() } catch (_:Throwable) {}
        v8518DefaultEngine=null''')

a=once(a,'v8513BatchButton.text="V85.13: COMPARAR VARIAS IMAGENS (SEM ENVIO)"',
    'v8513BatchButton.text="V85.18: COMPARAR OCR A/B (SEM ENVIO)"')
a=once(a,'"RotaRapida-V8513-Resultados.csv"','"RotaRapida-V8518-Resultados-AB.csv"')
start=a.index("        fun runNext(index:Int) {",a.index("    private fun v8513BeginBatch("))
end=a.index("        runNext(0)\n",start)+len("        runNext(0)\n")
loop=r'''        // ABBA for each image: alternate modes, two repeats per mode.
        val pattern=listOf(false,true,true,false)
        val totalRuns=selected.size*pattern.size
        fun runNext(step:Int) {
            if(step>=totalRuns || Prefs.isEnabled(this)) {
                v8513Working=false
                v8513BatchButton.isEnabled=true
                val rows=v8513Results.map { (name,result)->v8513Row(name,result) }
                v8513Csv=v8513MakeCsv(rows)
                v8513Export.isEnabled=rows.isNotEmpty()
                val valid=rows.filter { it[3]=="BASE_ENCONTRADA" }
                fun avg(mode:String):String {
                    val values=valid.filter {it[0].startsWith(mode+"|")}
                        .mapNotNull {it[5].toDoubleOrNull()}
                    return if(values.isEmpty()) "-" else
                        "%.1f".format(java.util.Locale.US,values.average())+"ms"
                }
                v8512Report.text="V85.18 OCR A/B | imagens="+selected.size+
                    " | execucoes="+v8513Results.size+
                    "\nA: executor personalizado+ADPF, OCR medio="+avg("A")+
                    "\nB: executor padrao MLKit, OCR medio="+avg("B")+
                    "\nCSV inclui todas as repeticoes e estrategias offline."+
                    "\nComparacao de OCR, NAO das versoes completas do APK."+
                    "\nIGUAL = concorda com 2 OCR, NAO acerto comprovado."+
                    "\nNenhuma mensagem enviada. Exporte CSV."+
                    (if(step<totalRuns) "\nInterrompido: automacao ativada." else "")
                return
            }
            val index=step/pattern.size
            val turn=step%pattern.size
            val modeB=pattern[turn]
            val mode=if(modeB) "B" else "A"
            val repeat=if(turn<2) "R1" else "R2"
            val uri=selected[index]
            val name=v8513Name(uri,"imagem_"+(index+1))
            v8512Report.text="V85.18 OCR A/B "+(step+1)+"/"+totalRuns+
                "\n"+name+" | "+mode+" "+repeat+" | sem envio"
            try {
                service.v8512Bench(uri, modeB) { report ->
                    runOnUiThread {
                        v8513Results.add(mode+"|"+repeat+"|"+name to report)
                        runNext(step+1)
                    }
                }
            } catch(error:Exception) {
                v8513Results.add(mode+"|"+repeat+"|"+name to ("ERRO: "+error.message))
                runNext(step+1)
            }
        }
        runNext(0)
'''
a=a[:start]+loop+a[end:]
grad=once(grad,'applicationIdSuffix = ".s24batchv8513"',
    'applicationIdSuffix = ".s24benchmarkv8518"')
grad=once(grad,"versionCode = 8513","versionCode = 8518")
grad=once(grad,'versionName = "85.13-s24-batch-three-ocr-offline"',
    'versionName = "85.18-s24-ab-batch-offline"')
assert strings.count("Rota Rápida (V85.13 OCR LOTE OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.13 OCR LOTE OFFLINE)",
    "Rota Rápida (V85.18 BENCHMARK AB)")
ET.fromstring(strings)
assert "engine.process(InputImage.fromBitmap(bmp,0))" in s
assert "service.v8512Bench(uri, modeB) { report ->" in a
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.18 ABBA offline: selected images x4, results in CSV; no sending.")
