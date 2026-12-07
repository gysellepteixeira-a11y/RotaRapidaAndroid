"""V85.13: select multiple gallery images, run existing V85.12 offline
three-path benchmark sequentially, summarize equivalence and export CSV.
NEVER modifies WhatsApp OCR or sends any messages.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
a=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=a.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src,old,new):
    n=src.count(old)
    assert n==1,("V85.13 anchor",old[:140],n)
    return src.replace(old,new,1)

s=once(s,"    private lateinit var v8512Report: TextView","""    private lateinit var v8512Report: TextView
    private lateinit var v8513Export: Button
    private lateinit var v8513BatchButton: Button
    private var v8513Working=false
    private var v8513Csv=""
    private val v8513Results=ArrayList<Pair<String,String>>()
""")
s=once(s,"        area.addView(v8512Report,2)","""        area.addView(v8512Report,2)
        v8513BatchButton=Button(this)
        v8513BatchButton.text="V85.13: COMPARAR VARIAS IMAGENS (SEM ENVIO)"
        area.addView(v8513BatchButton,3)
        v8513Export=Button(this)
        v8513Export.text="EXPORTAR RESULTADO CSV"
        v8513Export.isEnabled=false
        area.addView(v8513Export,4)
        v8513BatchButton.setOnClickListener {
            if(v8513Working) {
                v8512Report.text="Comparacao em lote em andamento."
            } else if(Prefs.isEnabled(this)) {
                v8512Report.text="Desligue a Automacao ativa antes de selecionar as imagens."
            } else {
                val intent=Intent(Intent.ACTION_OPEN_DOCUMENT)
                intent.addCategory(Intent.CATEGORY_OPENABLE)
                intent.type="image/*"
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                startActivityForResult(intent,8513)
            }
        }
        v8513Export.setOnClickListener {
            if(v8513Csv.isNotEmpty() && !v8513Working) {
                val save=Intent(Intent.ACTION_CREATE_DOCUMENT)
                save.addCategory(Intent.CATEGORY_OPENABLE)
                save.type="text/csv"
                save.putExtra(Intent.EXTRA_TITLE,"RotaRapida-V8513-Resultados.csv")
                startActivityForResult(save,8514)
            }
        }
""")
s=once(s,"    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {","""    // The two-pass result here is a reconstructed offline benchmark, NOT
    // independent ground truth of the actual WhatsApp send.
    private fun v8513Field(line:String,pattern:String,index:Int):String {
        return Regex(pattern).find(line)?.groupValues?.getOrNull(index).orEmpty().trim()
    }
    private fun v8513Number(line:String,pattern:String,index:Int):Int? =
        v8513Field(line,pattern,index).toIntOrNull()
    private fun v8513Name(uri:android.net.Uri,fallback:String):String {
        return try {
            contentResolver.query(uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,null,null)?.use { cursor ->
                if(cursor.moveToFirst()) cursor.getString(0) ?: fallback else fallback
            } ?: fallback
        } catch (_:Exception) { fallback }
    }
    private fun v8513Row(name:String,report:String):List<String> {
        val base=Regex("""^BASE V85\\.9 2 OCR: (.*?) \\| OCR=(\\d+)ms \\(bairro=(\\d+), gaiola=(\\d+)\\)$""",
            RegexOption.MULTILINE).find(report)
        val full=Regex("""^1\\. OCR UNICO 100%: (.*?) \\| OCR=(\\d+)ms \\| (.*?)$""",
            RegexOption.MULTILINE).find(report)
        val special=Regex("""^2\\. GAIOLA ESPECIAL \\(geometria e regex\\): (.*?) \\| parse=(\\d+)ms \\| (.*?)$""",
            RegexOption.MULTILINE).find(report)
        val low=Regex("""^3\\. OCR UNICO 85%: (.*?) \\| OCR=(\\d+)ms \\| (.*?)$""",
            RegexOption.MULTILINE).find(report)
        val lowSpecial=Regex("""^\\s*Gaiola especial 85%: (.*?) \\| (.*?)$""",
            RegexOption.MULTILINE).find(report)
        fun pick(m:MatchResult?,i:Int)=m?.groupValues?.getOrNull(i).orEmpty().trim()
        val routeImage=Regex("""imagem=(\\d+x\\d+) \\| linhas=(\\d+)""").find(report)
        val recognized=if(base==null) "ERRO_OU_FORA_DO_ESCOPO" else "BASE_ENCONTRADA"
        return listOf(name,pick(routeImage,1),pick(routeImage,2),recognized,
            pick(base,1),pick(base,2),pick(base,3),pick(base,4),
            pick(full,1),pick(full,2),pick(full,3),
            pick(special,1),pick(special,2),pick(special,3),
            pick(low,1),pick(low,2),pick(low,3),
            pick(lowSpecial,1),pick(lowSpecial,2),report)
    }
    private fun v8513CsvCell(raw:String):String {
        val clean=raw.replace("\\r"," ").replace("\\n"," | ")
        return "\\"" + clean.replace("\\"","\\"\\"") + "\\""
    }
    private fun v8513MakeCsv(rows:List<List<String>>):String {
        val header=listOf("arquivo","dimensoes","linhas","status_base",
            "base_rota","base_ms","bairro_ms","gaiola_ms",
            "ocr100_rota","ocr100_ms","ocr100_comparacao",
            "gaiola_especial_rota","gaiola_parse_ms","gaiola_comparacao",
            "ocr85_rota","ocr85_ms","ocr85_comparacao",
            "gaiola85_rota","gaiola85_comparacao","relatorio")
        return (listOf(header)+rows).joinToString("\\n") {
            it.joinToString(";") { cell -> v8513CsvCell(cell) }
        }+"\\n"
    }
    private fun v8513BeginBatch(uris:List<android.net.Uri>) {
        if(v8513Working) return
        if(Prefs.isEnabled(this)) {
            v8512Report.text="Desligue a automacao para executar apenas OCR offline."
            return
        }
        val service=WhatsRouteAccessibilityService.v8512CurrentService
        if(service==null) {
            v8512Report.text="Ative SOMENTE a Acessibilidade V85.13 e mantenha a automacao OFF."
            return
        }
        val selected=uris.distinctBy { it.toString() }.take(50)
        if(selected.isEmpty()) { v8512Report.text="Nenhuma imagem selecionada."; return }
        v8513Working=true
        v8513Csv=""
        v8513Results.clear()
        v8513Export.isEnabled=false
        v8513BatchButton.isEnabled=false
        val started=android.os.SystemClock.elapsedRealtime()
        fun displaySummary():String {
            val rows=v8513Results.map { (name,result)->v8513Row(name,result) }
            val good=rows.filter { it[3]=="BASE_ENCONTRADA" }
            val rate100=good.count { it[10]=="IGUAL" }
            val rateSpecial=good.count { it[13]=="IGUAL" }
            val rate85=good.count { it[16]=="IGUAL" }
            val baseAvg=good.mapNotNull { it[5].toIntOrNull() }.average()
            val fullAvg=good.mapNotNull { it[9].toIntOrNull() }.average()
            val lowAvg=good.mapNotNull { it[15].toIntOrNull() }.average()
            fun ms(value:Double)=if(value.isNaN()) "-" else "%.1f".format(java.util.Locale.US,value)
            val top="V85.13 LOTE OFFLINE | total="+rows.size+
                " | referencias="+good.size+
                "\\nOCR 100% IGUAL="+rate100+"/"+good.size+
                " | GAIOLA IGUAL="+rateSpecial+"/"+good.size+
                " | OCR 85% IGUAL="+rate85+"/"+good.size+
                "\\nMedia OCR: base="+ms(baseAvg)+"ms | unico="+ms(fullAvg)+
                "ms | 85%="+ms(lowAvg)+"ms"+
                "\\nTempo lote="+(android.os.SystemClock.elapsedRealtime()-started)+"ms"+
                "\\nIGUAL significa apenas acordo com a referencia de 2 OCR offline, nao verdade absoluta."+
                "\\nNao houve envio de mensagens. CSV pronto para exportar.\\n"
            return top+rows.joinToString("\\n") { x ->
                x[0]+" | base="+x[5]+"ms | unico="+x[9]+"ms "+x[10]+
                " | especial="+x[13]+" | 85%="+x[15]+"ms "+x[16]
            }
        }
        fun runNext(index:Int) {
            if(index>=selected.size || Prefs.isEnabled(this)) {
                v8513Working=false
                v8513BatchButton.isEnabled=true
                val rows=v8513Results.map { (name,result)->v8513Row(name,result) }
                v8513Csv=v8513MakeCsv(rows)
                v8513Export.isEnabled=rows.isNotEmpty()
                v8512Report.text=displaySummary()+
                    (if(index<selected.size) "\\nLote interrompido: automacao foi ativada." else "")
                return
            }
            val uri=selected[index]
            val name=v8513Name(uri,"imagem_"+(index+1))
            v8512Report.text="V85.13 processando "+(index+1)+"/"+selected.size+
                ": "+name+"\\nSem envio. Aguarde o resultado do lote."
            try {
                service.v8512Bench(uri) { report ->
                    runOnUiThread {
                        v8513Results.add(name to report)
                        runNext(index+1)
                    }
                }
            } catch(error:Exception) {
                v8513Results.add(name to ("ERRO: "+error.message))
                runNext(index+1)
            }
        }
        runNext(0)
    }

    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {""")
s=once(s,"        super.onActivityResult(requestCode,resultCode,data)\n        if(requestCode!=8512 || resultCode!=RESULT_OK) return","""        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK) return
        if(requestCode==8513) {
            val selected=ArrayList<android.net.Uri>()
            val items=data?.clipData
            if(items!=null) for(i in 0 until items.itemCount) {
                items.getItemAt(i).uri?.let { selected.add(it) }
            }
            data?.data?.let { selected.add(it) }
            v8513BeginBatch(selected)
            return
        }
        if(requestCode==8514) {
            val uri=data?.data ?: return
            try {
                contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(v8513Csv.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
                v8512Report.text="CSV salvo. "+v8513Results.size+
                    " imagens no relatorio; nenhuma mensagem enviada."
            } catch(error:Exception) {
                v8512Report.text="Falha ao salvar CSV: "+error.message
            }
            return
        }
        if(requestCode!=8512) return""")
# Keep the original V85.12 single-image mode and its whole service unchanged.
gradle=once(gradle,'applicationIdSuffix = ".s24threeocrv8512"','applicationIdSuffix = ".s24batchv8513"')
gradle=once(gradle,'versionCode = 8512','versionCode = 8513')
gradle=once(gradle,'versionName = "85.12-s24-three-ocr-offline"','versionName = "85.13-s24-batch-three-ocr-offline"')
assert strings.count("Rota Rápida (V85.12 3 OCR OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.12 3 OCR OFFLINE)","Rota Rápida (V85.13 OCR LOTE OFFLINE)")
ET.fromstring(strings)
for marker in ("fun v8513BeginBatch(","intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)",
    "service.v8512Bench(uri)","startActivityForResult(save,8514)",
    "v8513Csv=v8513MakeCsv(rows)"):
    assert marker in s,marker
a.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.13 offline batch: up to 50 images, sequential ML Kit OCR benchmarks, CSV comparison. No service/send changes.")
