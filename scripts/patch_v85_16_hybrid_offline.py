"""V85.16 offline A/B: production-style dense priority and isolated cage OCR.

The app's AccessibilityService shipping path is intentionally unchanged.
The laboratory's A follows V85.9's successful DENSE_BAIRRO_FIRST path,
including top-based tie break and unicode cage recovery, NOT its entire
MediaStore / fallback / WhatsApp pipeline. B uses the composite OCR solely
for priority and Y, then uses the very same isolated cage method as A.

Warnings in report: A is dense-path reference only; B agreement needs A;
full priority omissions and non-dense fallbacks remain unproven.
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
    n=source.count(old)
    assert n==1, ("V85.16 ANCHOR",old[:130],n)
    return source.replace(old,new,1)

def live_region(source,name):
    begin=source.index("    private fun "+name+"(")
    end=source.find("\n    private fun ",begin+25)
    return source[begin: end if end!=-1 else len(source)]

protected={
    name:live_region(s,name)
    for name in ("sendRouteInCurrentChat","readDenseBairroFirst",
                 "readDenseCageOnly","verifySendResult")
}

helpers=r'''
    // Production V85.9 uses priority index and bottom-most *top*, not centerY
    // for ties. Only consider neighborhood-side boxes in the combined bitmap.
    private data class V8516Hit(
        val name:String, val priority:Int, val y:Int, val top:Int, val raw:String
    )
    private fun v8516Best(text:Text,minimumX:Int):V8516Hit? {
        var best:V8516Hit?=null
        fun consider(raw:String,box:Rect?) {
            if(box==null || raw.isBlank() || box.centerX()<minimumX) return
            val candidate=RouteParser.matchPriority(raw) ?: return
            val hit=V8516Hit(candidate.second,candidate.first,
                (box.top+box.bottom)/2,box.top,raw)
            val current=best
            if(current==null || hit.priority<current.priority ||
                (hit.priority==current.priority && hit.top>current.top)) best=hit
        }
        for(block in text.textBlocks) for(line in block.lines) {
            // Match the live V85.9 full-line Feu Rosa guard before elements.
            if(RouteParser.isFeuRosaRowV684(line.text)) continue
            consider(line.text,line.boundingBox)
            for(element in line.elements) consider(element.text,element.boundingBox)
        }
        return best
    }
    private fun v8516Hits(text:Text?, minimumX:Int):String {
        if(text==null) return "-"
        val candidates=LinkedHashSet<String>()
        fun collect(raw:String,box:Rect?) {
            if(box==null || box.centerX()<minimumX) return
            val match=RouteParser.matchPriority(raw) ?: return
            candidates.add(match.first.toString()+":"+match.second+"@"+box.top)
        }
        for(block in text.textBlocks) for(line in block.lines) {
            if(RouteParser.isFeuRosaRowV684(line.text)) continue
            collect(line.text,line.boundingBox)
            for(element in line.elements) collect(element.text,element.boundingBox)
        }
        return candidates.take(20).joinToString(";").ifBlank { "-" }
    }

    // Extraction mirrored from the live V85.9 readDenseCageOnly success path.
    // Never infer E08 from E-0: an incomplete code stays incomplete.
    private fun v8516ExtractCage(text:Text?):String? {
        if(text==null) return null
        fun extract(raw:String):String? {
            RouteParser.extractCage(raw)?.let { return it }
            val normalized=raw.uppercase(java.util.Locale.ROOT)
                .replace('\u2010','-').replace('\u2011','-')
                .replace('\u2012','-').replace('\u2013','-')
                .replace('\u2014','-').replace('\u2212','-')
                .replace('\u2043','-').replace('_','-')
            val match=Regex("""(?<![A-Z0-9])([A-Z1])[-.\s]?(\d{2})(?!\d)""")
                .find(normalized) ?: return null
            val letter=if(match.groupValues[1]=="1") "I" else match.groupValues[1]
            return letter.lowercase(java.util.Locale.ROOT)+match.groupValues[2]
        }
        extract(text.text)?.let { return it }
        for(block in text.textBlocks) for(line in block.lines) {
            extract(line.text)?.let { return it }
            for(element in line.elements) extract(element.text)?.let { return it }
        }
        return null
    }

'''
s=once(s,"    private fun v8515CompositeCage(",helpers+"    private fun v8515CompositeCage(")
# Correct A's two known differences from production V85.9.
s=once(s,"                val best=textB?.let { v8512Best(it) }",
       "                val best=textB?.let { v8516Best(it,0) }")
s=once(s,
       "                    val baselineCage=textC?.text?.let { RouteParser.extractCage(it) }",
       "                    val baselineCage=v8516ExtractCage(textC)")

s=once(s,"            process(bairro) { textB,msB ->",
       "            val v8516CommonPrepMs=SystemClock.elapsedRealtime()-totalAt\n            process(bairro) { textB,msB ->")
s=once(s,"                    val whiteGap=18",
       "                    val v8516CompositeStarted=SystemClock.elapsedRealtime()\n                    val whiteGap=18")
s=once(s,"                    process(composite) { text1,ms1 ->",
       "                    val v8516CompositePrepMs=SystemClock.elapsedRealtime()-v8516CompositeStarted\n                    process(composite) { text1,ms1 ->")

# New B experiment: take *only* priority+Y from the composite OCR and read
# cage via A's isolated 3.8x region on the original dense bitmap.
benchmark=r'''
                    fun v8516Run(priorReport:String, sourceOcr:Text?,
                            sourceOcrMs:Long, compositePrepMs:Long) {
                        fun format(route:RouteResult?):String =
                            if(route==null) "SEM PROVA" else route.neighborhood+" -> "+route.cage
                        val aPriority=best.priority
                        val aRaw=v8516Hits(textB,0)
                        val bRaw=v8516Hits(sourceOcr,cageWidth+18)
                        val prefix=priorReport+
                            "\nV85.16 ESCOPO: A_DENSO_RECONSTRUIDO, NAO V85.9 E2E; "+
                            "nao reproduz FD-first nem todos fallbacks de tabelas curtas/ultrafinas."+
                            "\nV85.16 A DENSO: "+format(baseline)+
                            " | prioridade="+aPriority+
                            " | y="+best.y+
                            " | OCR="+(msB+msC)+"ms"+
                            " | preparo_comum="+v8516CommonPrepMs+"ms"+
                            "\nV85.16 A PRIORIDADES: "+aRaw+
                            "\nV85.16 B PRIORIDADES: "+bRaw
                        val chosen=sourceOcr?.let { v8516Best(it,cageWidth+18) }
                        fun finishNoProof(reason:String) {
                            end(prefix+
                                "\nV85.16 B HIBRIDO: SEM PROVA"+
                                " | prioridade=- | y=-"+
                                " | OCR1="+sourceOcrMs+"ms"+
                                " | OCR_GAIOLA=0ms"+
                                " | PREPARO="+compositePrepMs+"ms"+
                                " | OCR_TOTAL="+sourceOcrMs+"ms"+
                                " | COMPARACAO=SEM_PROVA"+
                                " | FALLBACK=NECESSARIO"+
                                " | motivo="+reason+
                                "\nV85.16 SEGURANCA: comparacao com A nao substitui prova independente; nenhum envio.")
                        }
                        if(chosen==null) { finishNoProof("BAIRRO_COMPOSTO_NAO_CONFIRMADO"); return }
                        if(chosen.y !in 0 until crop.height) {
                            finishNoProof("Y_FORA_IMAGEM"); return
                        }
                        val bPrepAt=SystemClock.elapsedRealtime()
                        val half=maxOf(10,(rowPitch*0.46f).toInt())
                        val top=(chosen.y-half).coerceIn(0,crop.height-1)
                        val bottom=(chosen.y+half+1).coerceIn(top+1,crop.height)
                        val bSlice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)
                        val bRatio=minOf(3.8f,(900f/bSlice.width.toFloat()).coerceAtLeast(1f))
                        val bCage=if(bRatio>1.05f) Bitmap.createScaledBitmap(
                            bSlice,(bSlice.width*bRatio).toInt().coerceAtLeast(1),
                            (bSlice.height*bRatio).toInt().coerceAtLeast(1),true
                        ) else bSlice
                        if(bCage!==bSlice && !bSlice.isRecycled) bSlice.recycle()
                        val bPreparation=SystemClock.elapsedRealtime()-bPrepAt+
                            compositePrepMs
                        process(bCage) { cageText,bCageMs ->
                            val bCode=v8516ExtractCage(cageText)
                            if(!bCage.isRecycled) bCage.recycle()
                            val candidate=bCode?.let {
                                RouteResult(chosen.name,it,chosen.priority)
                            }
                            val alignment=kotlin.math.abs(best.y-chosen.y)
                            val equal=candidate!=null && baseline!=null &&
                                candidate.neighborhood==baseline.neighborhood &&
                                candidate.cage==baseline.cage &&
                                candidate.priorityIndex==baseline.priorityIndex &&
                                alignment<=half
                            val compare=when {
                                candidate==null -> "SEM_PROVA"
                                baseline==null -> "A_SEM_REFERENCIA"
                                equal -> "IGUAL"
                                else -> "DIVERGENTE"
                            }
                            val reason=when {
                                candidate==null -> "GAIOLA_ISOLADA_NAO_CONFIRMADA"
                                chosen.priority!=aPriority -> "PRIORIDADE_DIVERGENTE"
                                chosen.name!=best.name -> "BAIRRO_DIVERGENTE"
                                alignment>half -> "LINHA_DIVERGENTE"
                                baseline==null -> "A_SEM_PROVA"
                                candidate.cage!=baseline.cage -> "GAIOLA_DIVERGENTE"
                                else -> "ACORDO_APENAS_COM_A"
                            }
                            val totalOcr=sourceOcrMs+bCageMs
                            end(prefix+
                                "\nV85.16 B HIBRIDO: "+format(candidate)+
                                " | prioridade="+chosen.priority+
                                " | y="+chosen.y+
                                " | OCR1="+sourceOcrMs+"ms"+
                                " | OCR_GAIOLA="+bCageMs+"ms"+
                                " | PREPARO="+bPreparation+"ms"+
                                " | OCR_TOTAL="+totalOcr+"ms"+
                                " | COMPARACAO="+compare+
                                " | FALLBACK="+(if(equal) "NAO_VERIFICAVEL_SEM_A" else "NECESSARIO")+
                                " | motivo="+reason+
                                " | delta_y="+alignment+
                                "\nV85.16 SEGURANCA: B nunca valida ausencia de prioridades omitidas; "+
                                "acordo com A e apenas observacional. Nenhum envio.")
                        }
                    }
'''
anchor="                    val baseline=baselineCage?.let { RouteResult(best.name,it,best.priority) }"
s=once(s,anchor,anchor+"\n"+benchmark)
# Route V85.15 completion to the V85.16 experiment, after old diagnostics.
s=once(s,"                    fun v8515RunVariants(priorReport:String) {",
       "                    fun v8515RunVariants(priorReport:String,sourceOcr:Text?,sourceOcrMs:Long,compositePrepMs:Long) {")
s=once(s,"                                end(priorReport+",
       "                                v8516Run(priorReport+")
s=once(s,
    '"\\nAmbos sao experimentos offline. Resultado DIVERGENTE invalida o candidato, mesmo se o formato da gaiola for valido."\n                                )',
    '"\\nAmbos sao experimentos offline. Resultado DIVERGENTE invalida o candidato, mesmo se o formato da gaiola for valido.",\n                                    sourceOcr,sourceOcrMs,compositePrepMs\n                                )')
s=once(s,
    '"\\nV85.14 DIAGNOSTICO: OCR unico ja fechou prova; variantes nao executadas.")',
    '"\\nV85.14 DIAGNOSTICO: OCR unico ja fechou prova; variantes nao executadas.",\n                                    text1,ms1,v8516CompositePrepMs)')
s=once(s,
    '"\\nVARIANTES SOMENTE DIAGNOSTICO. NENHUM ENVIO.")',
    '"\\nVARIANTES SOMENTE DIAGNOSTICO. NENHUM ENVIO.",\n                                            text1,ms1,v8516CompositePrepMs)')
assert s.count("v8516Run(priorReport+")==1
assert s.count("v8515RunVariants(v8514BaseReport+")==2
assert "v8516Best(it,0)" in s
assert "v8516ExtractCage(textC)" in s

# Add structured B data to the existing batch CSV (preserve 20 old columns).
marker="        val recognized=if(base==null) \"ERRO_OU_FORA_DO_ESCOPO\" else \"BASE_ENCONTRADA\""
addition=r'''
        val aLine=report.lineSequence().firstOrNull { it.startsWith("V85.16 A DENSO: ") }.orEmpty()
        val bLine=report.lineSequence().firstOrNull { it.startsWith("V85.16 B HIBRIDO: ") }.orEmpty()
        fun field(line:String,field:String):String =
            Regex("""\b"""+Regex.escape(field)+"""=([^|]+)""")
                .find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        fun route(line:String,header:String):String =
            line.substringAfter(header,"").substringBefore("|").trim()
'''
ui=once(ui,marker,addition+marker)
ui=once(ui,
    "            pick(lowSpecial,1),pick(lowSpecial,2),report)",
    '''            pick(lowSpecial,1),pick(lowSpecial,2),report,
            route(aLine,"V85.16 A DENSO: "),field(aLine,"prioridade"),
            field(aLine,"y"),field(aLine,"OCR"),field(aLine,"preparo_comum"),
            route(bLine,"V85.16 B HIBRIDO: "),field(bLine,"prioridade"),
            field(bLine,"y"),field(bLine,"OCR1"),field(bLine,"OCR_GAIOLA"),
            field(bLine,"PREPARO"),field(bLine,"OCR_TOTAL"),
            field(bLine,"COMPARACAO"),field(bLine,"FALLBACK"))''')
ui=once(ui,
    '"gaiola85_rota","gaiola85_comparacao","relatorio")',
    '''"gaiola85_rota","gaiola85_comparacao","relatorio",
            "a_denso_rota","a_prioridade","a_y","a_ocr_ms","preparo_comum_ms",
            "b_hibrido_rota","b_prioridade","b_y","b_ocr1_ms","b_gaiola_ms",
            "b_preparo_ms","b_ocr_total_ms","b_comparacao","b_fallback")''')

ui=once(ui,
    '            val rate100=good.count { it[10]=="IGUAL" }',
    '''            val rate100=good.count { it[10]=="IGUAL" }
            val hIgual=good.count { it.getOrNull(32)=="IGUAL" }
            val hDivergente=good.count { it.getOrNull(32)=="DIVERGENTE" }
            val hSemProva=good.count { it.getOrNull(32)=="SEM_PROVA" }
            val hOcr=good.mapNotNull { it.getOrNull(31)?.toIntOrNull() }.average()''')
ui=once(ui,
    '                "\\nTempo lote="+(android.os.SystemClock.elapsedRealtime()-started)+"ms"+',
    '''                "\\nV85.16 HIBRIDO: IGUAL="+hIgual+
                " | DIVERGENTE="+hDivergente+
                " | SEM_PROVA="+hSemProva+
                " | OCR medio="+ms(hOcr)+"ms (so OCR, sem preparo)"+
                "\\nTempo lote="+(android.os.SystemClock.elapsedRealtime()-started)+"ms"+''')

ui=once(ui,
    'pick.text="V85.15: COMPARAR GAIOLAS (SEM ENVIO)"',
    'pick.text="V85.16: OCR HIBRIDO A/B (SEM ENVIO)"')
ui=once(ui,
    'v8513BatchButton.text="V85.15: COMPARAR VARIAS IMAGENS (SEM ENVIO)"',
    'v8513BatchButton.text="V85.16: COMPARAR VARIAS IMAGENS (SEM ENVIO)"')
gradle=once(gradle,'applicationIdSuffix = ".s24cagediagv8515"',
            'applicationIdSuffix = ".s24hybridofflinev8516"')
gradle=once(gradle,"versionCode = 8515","versionCode = 8516")
gradle=once(gradle,'versionName = "85.15-s24-cage-column-offline"',
            'versionName = "85.16-s24-hybrid-ocr-offline"')
assert strings.count("Rota Rápida (V85.15 GAIOLA OFFLINE)")==2
strings=strings.replace("Rota Rápida (V85.15 GAIOLA OFFLINE)",
                        "Rota Rápida (V85.16 HIBRIDO OFFLINE)")
ET.fromstring(strings)

for name,region in protected.items():
    assert live_region(s,name)==region,("Live processing changed",name)
for tag in ("setExecutor(v859OcrHintExecutor)","v858ConfirmEditorItems(root)",
            "verifySendResult(route, 0, 0)","fun v8512Bench(uri:",
            "v8514Explain(","isFeuRosaRowV684","V69 GRUPO FECHADO"):
    assert tag in s,tag
assert "sendSmsOnlyV664(" not in s
assert "v8516Run(priorReport+" in s
assert '"b_ocr_total_ms"' in ui
p.write_text(s,encoding="utf-8")
a.write_text(ui,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.16: dense A equivalent tie/recovery; B bairro from composite + isolated cage. Offline CSV with A/B timing and warnings; WhatsApp code untouched.")
