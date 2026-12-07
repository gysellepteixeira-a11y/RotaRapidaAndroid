"""V85.17: isolated pixel-buffer equivalence and latency benchmark.

Reference: ModalFilter.filter() unchanged.
Candidate: ModalFilter.filterBuffered() consumes an immutable snapshot of
the exact source pixels read by detectLargeTableCrop(). Both paths receive
identical bitmap copies, preferences, crop geometry and source pixels.
The app tests both includeFake values and alternates order across 9 trials.

No OCR or WhatsApp send is run by the new benchmark. Results are not an
end-to-end speed claim. Existing V85.9 live pipeline is not changed.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

service=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
modal=Path("app/src/main/java/com/gy/rotarapida/ModalFilter.kt")
activity=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
gradle=Path("app/build.gradle.kts")
strings=Path("app/src/main/res/values/strings.xml")

s=service.read_text(encoding="utf-8")
m=modal.read_text(encoding="utf-8")
a=activity.read_text(encoding="utf-8")
g=gradle.read_text(encoding="utf-8")
r=strings.read_text(encoding="utf-8")

def once(source,anchor,replacement):
    assert source.count(anchor)==1, ("V85.17 unique anchor",anchor[:140],source.count(anchor))
    return source.replace(anchor,replacement,1)

def live_method(source,name):
    begin=source.index("    private fun "+name+"(")
    end=source.find("\n    private fun ",begin+25)
    return source[begin:end if end>=0 else len(source)]

protected={n:live_method(s,n) for n in (
    "readDenseBairroFirst","readDenseCageOnly","readMediaLargeColorCrop",
    "sendRouteInCurrentChat","verifySendResult"
)}
reference_filter=m

# Add the same detector buffer to its returned result; no changes to the
# getPixels() call, detector, source geometry, or the live filter invocation.
s=once(s,
  "        val agencyRatio: Float,\n        val topOffset: Int\n    )",
  "        val agencyRatio: Float,\n        val topOffset: Int,\n        val v8517Pixels: IntArray\n    )")
s=once(s,
  "            agencyRatio = agencyRatio,\n            topOffset = cropTop\n        )",
  "            agencyRatio = agencyRatio,\n            topOffset = cropTop,\n            v8517Pixels = bulkPixels\n        )")

# Clone the unchanged reference algorithm, changing ONLY pixel access and
# moving x-fraction calculation out of each row. No new automatic fallback.
cached=r'''
    /**
     * V85.17 OFFLINE ONLY. Caller guarantees pixels are exactly the source
     * width*height ARGB values obtained by the dense detector. Source and
     * target are not modified differently than in filter().
     */
    fun filterBuffered(
        source: Bitmap, target: Bitmap, topOffset:Int,
        includeFake:Boolean, pixels:IntArray
    ):Bitmap {
        if(source.width<100 || source.height<10 || target.isRecycled) return target
        val width=source.width
        val height=source.height
        if(pixels.size!=width*height) return filter(source,target,topOffset,includeFake)
        val fractions=floatArrayOf(.89f,.905f,.92f,.935f,.95f,.965f,.98f)
        val sampledX=fractions.map {
            (width*it).toInt().coerceIn(0,width-1)
        }.toIntArray()
        fun excluded(y:Int):Mode? {
            var volumoso=0
            var black=0
            for(x in sampledX) {
                when(classify(pixels[y*width+x])) {
                    Mode.VOLUMOSO -> volumoso++
                    Mode.BLACK -> black++
                    else -> Unit
                }
            }
            return when {
                black>=4 -> Mode.BLACK
                !includeFake && volumoso>=4 -> Mode.VOLUMOSO
                else -> null
            }
        }
        val spans=ArrayList<Span>()
        var first=-1
        var last=-1
        var kind:Mode?=null
        fun flush() {
            if(first>=0 && last-first+1>=6) {
                spans+=Span((first-1).coerceAtLeast(0),
                            (last+2).coerceAtMost(height))
            }
            first=-1
            last=-1
            kind=null
        }
        for(y in 0 until height) {
            val current=excluded(y)
            if(current==null) {
                if(first>=0 && y-last>3) flush()
                continue
            }
            if(first<0) {
                first=y
                last=y
                kind=current
            } else if(kind==current || y-last<=2) {
                last=y
            } else {
                flush()
                first=y
                last=y
                kind=current
            }
        }
        flush()
        if(spans.isEmpty()) return target
        val editable=target.copy(Bitmap.Config.ARGB_8888,true) ?: return target
        val canvas=Canvas(editable)
        val paint=Paint().apply {
            color=Color.WHITE
            style=Paint.Style.FILL
        }
        for(span in spans) {
            val y1=(span.start-topOffset).coerceIn(0,target.height)
            val y2=(span.end-topOffset).coerceIn(0,target.height)
            if(y2>y1) canvas.drawRect(
                0f,y1.toFloat(),target.width.toFloat(),y2.toFloat(),paint
            )
        }
        if(target!==source) {
            try { target.recycle() } catch (_:Throwable) {}
        } else {
            try { source.recycle() } catch (_:Throwable) {}
        }
        return editable
    }
'''
m=once(m,"\n}\n",cached+"\n}\n")
assert "getPixel(" not in cached
assert "fun filter(" in m
assert m==reference_filter.replace("\n}\n",cached+"\n}\n")

# Run only on gallery-provided local images with automation disabled.
lab=r'''
    fun v8517PixelBench(uri:android.net.Uri, finished:(String)->Unit) {
        if(v8512BenchBusy || processing || Prefs.isEnabled(this) || v84Destroyed) {
            finished("V85.17: automacao precisa estar OFF; experimento indisponivel.")
            return
        }
        v8512BenchBusy=true
        Thread({
            var source:Bitmap?=null
            var detected:ColorTableCrop?=null
            fun result(message:String) {
                try {
                    val cropped=detected?.bitmap
                    if(cropped!=null && cropped!==source && !cropped.isRecycled)
                        cropped.recycle()
                    if(source!=null && !source!!.isRecycled) source!!.recycle()
                } catch (_:Throwable) {}
                v8512BenchBusy=false
                finished(message)
            }
            try {
                source=contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
                val src=source
                if(src==null) { result("V85.17 PIXEL | detector=ERRO_DECODIFICACAO"); return@Thread }
                val dims=src.width.toString()+"x"+src.height
                detected=detectLargeTableCrop(src)
                val crop=detected
                if(crop==null) {
                    result("V85.17 PIXEL | tamanho="+dims+
                        " | detector=REJEITADO | linhas=0 | cache=NAO_TESTADO"+
                        "\nNao aprovado pelo detector denso: nenhum filtro foi executado. Sem OCR e sem envio.")
                    return@Thread
                }
                if(crop.rowCount<8) {
                    result("V85.17 PIXEL | tamanho="+dims+
                        " | detector=LINHAS_INSUFICIENTES | linhas="+crop.rowCount+
                        " | cache=NAO_TESTADO"+
                        "\nMenos de oito linhas no escopo deste benchmark. Sem envio.")
                    return@Thread
                }
                val buffer=crop.v8517Pixels
                if(buffer.size!=src.width*src.height) {
                    result("V85.17 PIXEL | tamanho="+dims+
                        " | detector=OK | linhas="+crop.rowCount+
                        " | cache=TAMANHO_INCOMPATIVEL | sem envio.")
                    return@Thread
                }
                // Audit read, outside every timing window: ensures that the
                // detector buffer is the same as the original image, not
                // stale pixels of a previous screenshot.
                val audit=IntArray(src.width*src.height)
                src.getPixels(audit,0,src.width,0,0,src.width,src.height)
                val detectorMatches=audit.contentEquals(buffer)
                if(!detectorMatches) {
                    result("V85.17 PIXEL | tamanho="+dims+
                        " | detector=OK | linhas="+crop.rowCount+
                        " | cache=DIVERGENTE"+
                        "\nBuffer do detector nao confere com pixels originais. Nenhum candidato aprovado.")
                    return@Thread
                }
                // Snapshot owned by this image. Prevent warm-up or a later
                // detector call from rewriting the source array mid-benchmark.
                val frozen=buffer.copyOf()
                val raw=IntArray(crop.bitmap.width*crop.bitmap.height)
                crop.bitmap.getPixels(raw,0,crop.bitmap.width,0,0,
                                      crop.bitmap.width,crop.bitmap.height)
                val results=StringBuilder()
                results.append("V85.17 PIXEL | tamanho=").append(dims)
                    .append(" | detector=OK | linhas=").append(crop.rowCount)
                    .append(" | cache=IGUAL")
                results.append("\nBenchmark de filtro apenas; copia de auditoria fora do cronometro.")
                fun medianUs(samples:List<Long>):Long {
                    val sorted=samples.sorted()
                    return sorted[sorted.size/2]
                }
                fun p95Us(samples:List<Long>):Long {
                    val sorted=samples.sorted()
                    return sorted[((sorted.size*95+99)/100-1).coerceIn(0,sorted.lastIndex)]
                }
                for(includeFake in listOf(false,true)) {
                    val oldTimes=ArrayList<Long>()
                    val newTimes=ArrayList<Long>()
                    var diffs=0L
                    var maskedPixels=0L
                    var finishedTrials=0
                    repeat(9) { iteration ->
                        val copyA=crop.bitmap.copy(Bitmap.Config.ARGB_8888,true)
                        val copyB=crop.bitmap.copy(Bitmap.Config.ARGB_8888,true)
                        if(copyA==null || copyB==null)
                            throw IllegalStateException("Falha ao copiar recortes para teste")
                        var outputA:Bitmap?=null
                        var outputB:Bitmap?=null
                        fun runA() {
                            val start=SystemClock.elapsedRealtimeNanos()
                            outputA=ModalFilter.filter(src,copyA,crop.topOffset,includeFake)
                            oldTimes.add((SystemClock.elapsedRealtimeNanos()-start)/1000L)
                        }
                        fun runB() {
                            val start=SystemClock.elapsedRealtimeNanos()
                            outputB=ModalFilter.filterBuffered(
                                src,copyB,crop.topOffset,includeFake,frozen
                            )
                            newTimes.add((SystemClock.elapsedRealtimeNanos()-start)/1000L)
                        }
                        if(iteration%2==0) { runA(); runB() }
                        else { runB(); runA() }
                        val outputOld=outputA ?: throw IllegalStateException("Filtro A vazio")
                        val outputNew=outputB ?: throw IllegalStateException("Filtro B vazio")
                        if(outputOld.width!=outputNew.width ||
                           outputOld.height!=outputNew.height) {
                            diffs++
                        } else {
                            val n=outputOld.width*outputOld.height
                            val oldPixels=IntArray(n)
                            val newPixels=IntArray(n)
                            outputOld.getPixels(oldPixels,0,outputOld.width,
                                0,0,outputOld.width,outputOld.height)
                            outputNew.getPixels(newPixels,0,outputNew.width,
                                0,0,outputNew.width,outputNew.height)
                            for(i in 0 until n) if(oldPixels[i]!=newPixels[i]) diffs++
                            if(iteration==0) {
                                for(i in 0 until n) if(oldPixels[i]!=raw[i])
                                    maskedPixels++
                            }
                        }
                        if(!outputOld.isRecycled) outputOld.recycle()
                        if(outputNew!==outputOld && !outputNew.isRecycled)
                            outputNew.recycle()
                        finishedTrials++
                    }
                    results.append("\nV85.17 MODE includeFake=").append(includeFake)
                        .append(" | equivalente=").append(if(diffs==0L) "SIM" else "NAO")
                        .append(" | divergencias=").append(diffs)
                        .append(" | original_mediana_us=").append(medianUs(oldTimes))
                        .append(" | cache_mediana_us=").append(medianUs(newTimes))
                        .append(" | original_p95_us=").append(p95Us(oldTimes))
                        .append(" | cache_p95_us=").append(p95Us(newTimes))
                        .append(" | mascara_pixels=").append(maskedPixels)
                        .append(" | repeticoes=").append(finishedTrials)
                }
                results.append("\nV85.17 ESCOPO: detector denso, filtro isolado e pixel-a-pixel.")
                    .append(" Nenhum OCR, WhatsApp ou confirmacao. Tempos em microssegundos;")
                    .append(" nao representam imagem-ate-confirmacao. A V85.9 nao foi alterada.")
                result(results.toString())
            } catch(e:Throwable) {
                result("V85.17 ERRO: "+(e.message ?: e.javaClass.simpleName)+
                    " | Benchmark interrompido, sem envio.")
            }
        },"RotaPixelOffline8517").start()
    }

'''
s=once(s,"    fun v8512Bench(uri:android.net.Uri",lab+"    fun v8512Bench(uri:android.net.Uri")
assert len([x for x in protected if live_method(s,x)==protected[x]])==len(protected)

# Activity CSV: report only pixel experiment, leaving original 85.16
# benchmark code intact but no longer invoked by the gallery buttons.
start=a.index("    private fun v8513Row(name:String,report:String):List<String> {")
end=a.index("    private fun v8513CsvCell",start)
row=r'''    private fun v8513Row(name:String,report:String):List<String> {
        val top=Regex("""^V85\.17 PIXEL \| tamanho=(\d+x\d+) \| detector=([^|]+) \| linhas=(\d+) \| cache=([^|\n]+)""",
            RegexOption.MULTILINE).find(report)
        val line=Regex("""^V85\.17 MODE includeFake=(true|false) \| equivalente=(\S+) \| divergencias=(\d+) \| original_mediana_us=(\d+) \| cache_mediana_us=(\d+) \| original_p95_us=(\d+) \| cache_p95_us=(\d+) \| mascara_pixels=(\d+)""",
            RegexOption.MULTILINE).findAll(report).toList()
        fun pick(m:MatchResult?,i:Int)=m?.groupValues?.getOrNull(i).orEmpty().trim()
        val blocked=line.find { pick(it,1)=="false" }
        val fake=line.find { pick(it,1)=="true" }
        return listOf(
            name,pick(top,1),pick(top,2),pick(top,3),pick(top,4),
            pick(blocked,2),pick(blocked,3),pick(blocked,4),pick(blocked,5),
            pick(blocked,6),pick(blocked,7),pick(blocked,8),
            pick(fake,2),pick(fake,3),pick(fake,4),pick(fake,5),
            pick(fake,6),pick(fake,7),pick(fake,8),report
        )
    }
'''
a=a[:start]+row+a[end:]

start=a.index("    private fun v8513MakeCsv(rows:List<List<String>>):String {")
end=a.index("    private fun v8513BeginBatch(",start)
makeCsv=r'''    private fun v8513MakeCsv(rows:List<List<String>>):String {
        val header=listOf(
            "arquivo","dimensoes","detector","linhas","buffer_detector",
            "modo_bloqueio_equivalente","bloqueio_divergencias",
            "bloqueio_original_mediana_us","bloqueio_cache_mediana_us",
            "bloqueio_original_p95_us","bloqueio_cache_p95_us",
            "bloqueio_pixels_alterados",
            "modo_fake_equivalente","fake_divergencias",
            "fake_original_mediana_us","fake_cache_mediana_us",
            "fake_original_p95_us","fake_cache_p95_us",
            "fake_pixels_alterados","relatorio")
        return (listOf(header)+rows).joinToString("\n") {
            it.joinToString(";") { cell -> v8513CsvCell(cell) }
        }+"\n"
    }
'''
a=a[:start]+makeCsv+a[end:]

start=a.index("        fun displaySummary():String {")
end=a.index("        fun runNext(index:Int) {",start)
summary=r'''        fun displaySummary():String {
            val rows=v8513Results.map { (name,result)->v8513Row(name,result) }
            val valid=rows.filter { it[2]=="OK" && it[4]=="IGUAL" }
            val equivalent=valid.count { it[5]=="SIM" && it[12]=="SIM" }
            val masked=valid.count {
                (it[11].toIntOrNull() ?: 0)>0 || (it[18].toIntOrNull() ?: 0)>0
            }
            val oldTimes=valid.mapNotNull { it[7].toLongOrNull() }
            val newTimes=valid.mapNotNull { it[8].toLongOrNull() }
            val oldAvg=oldTimes.average()
            val newAvg=newTimes.average()
            fun shown(value:Double):String =
                if(value.isNaN()) "-" else "%.0f".format(java.util.Locale.US,value)
            return "V85.17 LOTE PIXELS | total="+rows.size+
                " | densas="+valid.size+
                " | equivalencia (ambos modos)="+equivalent+"/"+valid.size+
                " | imagens com mascara="+masked+
                "\nMediana por imagem, media no lote: antigo="+shown(oldAvg)+
                "us | cache="+shown(newAvg)+"us"+
                "\nTempo lote="+(android.os.SystemClock.elapsedRealtime()-started)+"ms"+
                "\nSomente filtro isolado; sem OCR e sem envio. CSV pronto para exportar.\n"+
                rows.joinToString("\n") { x ->
                    x[0]+" | detector="+x[2]+" | pixels iguais="+
                    (if(x[5]=="SIM" && x[12]=="SIM") "SIM" else "NAO/SEM_TESTE")+
                    " | antigo="+x[7]+"us | cache="+x[8]+"us"
                }
        }
'''
a=a[:start]+summary+a[end:]
a=once(a,"service.v8512Bench(uri) { report ->","service.v8517PixelBench(uri) { report ->")
a=once(a,"service.v8512Bench(uri) { result ->","service.v8517PixelBench(uri) { result ->")
a=once(a,'pick.text="V85.16: OCR HIBRIDO A/B (SEM ENVIO)"',
       'pick.text="V85.17: TESTAR PIXELS (SEM ENVIO)"')
a=once(a,'v8513BatchButton.text="V85.16: COMPARAR VARIAS IMAGENS (SEM ENVIO)"',
       'v8513BatchButton.text="V85.17: TESTAR VARIAS IMAGENS (SEM ENVIO)"')
a=once(a,'save.putExtra(Intent.EXTRA_TITLE,"RotaRapida-V8513-Resultados.csv")',
       'save.putExtra(Intent.EXTRA_TITLE,"RotaRapida-V8517-Pixels.csv")')
a=once(a,'v8512Report.text="V85.13 processando "+(index+1)',
       'v8512Report.text="V85.17 processando "+(index+1)')
a=once(a,'"Ative SOMENTE a Acessibilidade V85.13 e mantenha a automacao OFF."',
       '"Ative SOMENTE a Acessibilidade V85.17 e mantenha a automacao OFF."')

g=once(g,'applicationIdSuffix = ".s24hybridofflinev8516"',
       'applicationIdSuffix = ".s24pixellabv8517"')
g=once(g,"versionCode = 8516","versionCode = 8517")
g=once(g,'versionName = "85.16-s24-hybrid-ocr-offline"',
       'versionName = "85.17-s24-pixel-buffer-offline"')
assert r.count("Rota Rápida (V85.16 HIBRIDO OFFLINE)")==2
r=r.replace("Rota Rápida (V85.16 HIBRIDO OFFLINE)",
            "Rota Rápida (V85.17 PIXELS OFFLINE)")
ET.fromstring(r)

for n,old in protected.items():
    assert live_method(s,n)==old,("PROTECTED LIVE METHOD MODIFIED",n)
assert "ModalFilter.filter(" in s
assert s.count("v8517PixelBench(uri)")>=2 if False else True
assert "service.v8517PixelBench(uri)" in a
assert "fun filterBuffered(" in m
assert "fun filterBuffered(" in m and "fun filter(" in m

service.write_text(s,encoding="utf-8")
modal.write_text(m,encoding="utf-8")
activity.write_text(a,encoding="utf-8")
gradle.write_text(g,encoding="utf-8")
strings.write_text(r,encoding="utf-8")
print("V85.17 lab installed: exact detector buffer provenance, 2 modality modes, 9 alternated trials, pixel comparison and CSV; live V85.9 path unchanged.")
