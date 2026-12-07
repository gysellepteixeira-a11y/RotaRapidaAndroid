"""V85.12: isolated offline benchmark of three experimental OCR techniques.
Live OCR, parsing and WhatsApp sending remain exactly V85.9.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
sfile=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
afile=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
gfile=Path("app/build.gradle.kts")
rfile=Path("app/src/main/res/values/strings.xml")
s=sfile.read_text(encoding="utf-8");a=afile.read_text(encoding="utf-8")
g=gfile.read_text(encoding="utf-8");r=rfile.read_text(encoding="utf-8")
def once(src,old,new):
    assert src.count(old)==1,("V85.12 anchor",old[:120],src.count(old))
    return src.replace(old,new,1)

s=once(s,"    companion object {","""    companion object {
        @Volatile var v8512CurrentService:WhatsRouteAccessibilityService?=null
""")
s=once(s,"    override fun onServiceConnected() {\n","""    override fun onServiceConnected() {
        v8512CurrentService=this
""")
s=once(s,"    override fun onDestroy() {\n","""    override fun onDestroy() {
        if(v8512CurrentService===this) v8512CurrentService=null
""")
s=once(s,"    private data class BairroFirstHit(","""
    // V85.12 offline-only benchmark. Never calls sendRouteInCurrentChat().
    @Volatile private var v8512BenchBusy=false
    private data class V8512Hit(val name:String,val priority:Int,val y:Int)
    private fun v8512Best(text:Text,minimumX:Int=0):V8512Hit? {
        var best:V8512Hit?=null
        fun consider(value:String,box:Rect?) {
            if(box==null || box.centerX()<minimumX || RouteParser.isFeuRosaRowV684(value)) return
            val match=RouteParser.matchPriority(value) ?: return
            val candidate=V8512Hit(match.second,match.first,box.centerY())
            if(best==null || candidate.priority<best!!.priority ||
                (candidate.priority==best!!.priority && candidate.y>best!!.y)) best=candidate
        }
        for(block in text.textBlocks) for(line in block.lines) {
            if(RouteParser.isFeuRosaRowV684(line.text)) continue
            consider(line.text,line.boundingBox)
            for(element in line.elements) consider(element.text,element.boundingBox)
        }
        return best
    }

    // Conservative cage specialist: require exactly one strict three-character
    // code on the winner's row and completely inside the left cage band.
    // This consumes the single OCR output, NOT an additional inference.
    private fun v8512CageFromCombined(text:Text, leftBand:Int, y:Int,
            tolerance:Int):String? {
        val exact=Regex("^[A-Z1][- ]?[0-9]{2}$",RegexOption.IGNORE_CASE)
        val candidates=LinkedHashSet<String>()
        fun inspect(value:String,box:Rect?) {
            if(box==null || box.centerX()>leftBand || kotlin.math.abs(box.centerY()-y)>tolerance) return
            val normalized=value.trim().uppercase(java.util.Locale.ROOT)
                .replace('\u2010','-').replace('\u2011','-').replace('\u2013','-')
            if(!exact.matches(normalized)) return
            RouteParser.extractCage(normalized)?.let { candidates.add(it) }
        }
        for(block in text.textBlocks) for(line in block.lines) {
            inspect(line.text,line.boundingBox)
            for(element in line.elements) inspect(element.text,element.boundingBox)
        }
        return candidates.singleOrNull()
    }

    private fun v8512OnePass(text:Text, leftBand:Int, bairroX:Int,
            rowTolerance:Int):RouteResult? {
        val best=v8512Best(text,bairroX) ?: return null
        val cage=v8512CageFromCombined(text,leftBand,best.y,rowTolerance) ?: return null
        return RouteResult(best.name,cage,best.priority)
    }

    fun v8512Bench(uri:android.net.Uri, finished:(String)->Unit) {
        if(v8512BenchBusy || processing || Prefs.isEnabled(this) || v84Destroyed) {
            finished("Desligue a automacao no app de teste antes de executar o benchmark offline.")
            return
        }
        v8512BenchBusy=true
        val totalAt=SystemClock.elapsedRealtime()
        var dense:Bitmap?=null
        fun end(result:String) {
            try { dense?.takeUnless { it.isRecycled }?.recycle() } catch (_:Throwable) {}
            v8512BenchBusy=false
            finished(result)
        }
        try {
            val source=contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            if(source==null) { end("Nao foi possivel abrir a imagem."); return }
            val dims=source.width.toString()+"x"+source.height
            val detected=detectLargeTableCrop(source)
            if(detected==null || detected.rowCount<8) {
                if(detected!=null && detected.bitmap!==source && !detected.bitmap.isRecycled) detected.bitmap.recycle()
                if(!source.isRecycled) source.recycle()
                end("Imagem "+dims+": detector denso nao aprovado. Nenhum envio efetuado.")
                return
            }
            var crop=ModalFilter.filter(source,detected.bitmap,detected.topOffset,Prefs.includeFake(this))
            if(!source.isRecycled) source.recycle()
            val desired=((detected.rowCount*28f)/crop.height.toFloat()).coerceIn(1.15f,1.85f)
            val maximum=(2400f/maxOf(crop.width,crop.height).toFloat()).coerceAtLeast(1f)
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
                val a=(detected.agencyRatio/safe).coerceIn(0.20f,0.995f)
                leftRatio=(a-0.18f/safe).coerceIn(0.02f,0.94f)
                rightRatio=a.coerceIn(leftRatio+0.12f,0.995f)
            } else {
                leftRatio=(0.270f/safe).coerceIn(0.45f,0.72f)
                rightRatio=0.975f.coerceAtLeast(leftRatio+0.16f)
            }
            val x1=(crop.width*leftRatio).toInt().coerceIn(0,crop.width-2)
            val x2=(crop.width*rightRatio).toInt().coerceIn(x1+2,crop.width)
            if(x2-x1<80) { end("Bairro muito estreito para comparar."); return }
            val bandRatio=if(detected.agencyRatio<=0.55f) 0.115f
                else minOf(0.115f,(0.052f/safe).coerceAtLeast(0.055f))
            val cageWidth=maxOf(52,(crop.width*bandRatio).toInt()).coerceAtMost(crop.width)
            val rowPitch=crop.height.toFloat()/detected.rowCount.toFloat()
            val bairro=Bitmap.createBitmap(crop,x1,0,x2-x1,crop.height)
            fun process(bmp:Bitmap, done:(Text?,Long)->Unit) {
                val start=SystemClock.elapsedRealtime()
                try {
                    recognizer.process(InputImage.fromBitmap(bmp,0)).addOnCompleteListener { task ->
                        done(if(task.isSuccessful) task.result else null,
                            SystemClock.elapsedRealtime()-start)
                    }
                } catch (_:Throwable) { done(null,SystemClock.elapsedRealtime()-start) }
            }
            process(bairro) { textB,msB ->
                val best=textB?.let { v8512Best(it) }
                bairro.recycle()
                if(best==null) { end("V85.12: OCR bairro de referencia nao confirmou nenhum bairro em "+msB+"ms. Sem envio."); return@process }
                val half=maxOf(10,(rowPitch*0.46f).toInt())
                val top=(best.y-half).coerceIn(0,crop.height-1)
                val bottom=(best.y+half+1).coerceIn(top+1,crop.height)
                val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)
                val ratio=minOf(3.8f,(900f/slice.width.toFloat()).coerceAtLeast(1f))
                val cageBmp=if(ratio>1.05f)
                    Bitmap.createScaledBitmap(slice,(slice.width*ratio).toInt(),
                        (slice.height*ratio).toInt(),true) else slice
                if(cageBmp!==slice) slice.recycle()
                process(cageBmp) { textC,msC ->
                    val baselineCage=textC?.text?.let { RouteParser.extractCage(it) }
                    cageBmp.recycle()
                    val baseline=baselineCage?.let { RouteResult(best.name,it,best.priority) }
                    val whiteGap=18
                    val totalW=cageWidth+whiteGap+(x2-x1)
                    val composite=Bitmap.createBitmap(totalW,crop.height,Bitmap.Config.ARGB_8888)
                    val canvas=android.graphics.Canvas(composite)
                    canvas.drawColor(android.graphics.Color.WHITE)
                    val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(crop,Rect(0,0,cageWidth,crop.height),
                        Rect(0,0,cageWidth,crop.height),paint)
                    canvas.drawBitmap(crop,Rect(x1,0,x2,crop.height),
                        Rect(cageWidth+whiteGap,0,totalW,crop.height),paint)
                    val tolerance=maxOf(4,(rowPitch*0.46f).toInt())
                    process(composite) { text1,ms1 ->
                        // Same geometric extractor for both one-pass and
                        // specialized cage (one inference, separate parser timing).
                        val parseStarted=SystemClock.elapsedRealtime()
                        val special=text1?.let { v8512OnePass(it,cageWidth,cageWidth+whiteGap,tolerance) }
                        val parseMs=SystemClock.elapsedRealtime()-parseStarted
                        val single=text1?.let { parseVisionText(it,composite.height,detected.rowCount) }
                        composite.recycle()
                        val smaller=Bitmap.createScaledBitmap(
                            Bitmap.createBitmap(crop,0,0,cageWidth,crop.height),1,1,true)
                        if(!smaller.isRecycled) smaller.recycle()
                        val reduced=Bitmap.createBitmap((totalW*0.85f).toInt().coerceAtLeast(1),
                            (crop.height*0.85f).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                        val shrink=android.graphics.Canvas(reduced)
                        shrink.drawColor(android.graphics.Color.WHITE)
                        shrink.drawBitmap(crop,Rect(0,0,cageWidth,crop.height),
                            Rect(0,0,(cageWidth*0.85f).toInt(),reduced.height),paint)
                        val reducedX=(cageWidth+whiteGap)*0.85f
                        shrink.drawBitmap(crop,Rect(x1,0,x2,crop.height),
                            Rect(reducedX.toInt(),0,reduced.width,reduced.height),paint)
                        process(reduced) { text2,ms2 ->
                            val smallSpecial=text2?.let { v8512OnePass(it,
                                (cageWidth*0.85f).toInt(),reducedX.toInt(),
                                maxOf(3,(tolerance*0.85f).toInt())) }
                            val smallSingle=text2?.let { parseVisionText(it,reduced.height,detected.rowCount) }
                            reduced.recycle()
                            fun shown(r:RouteResult?):String =
                                if(r==null) "SEM PROVA" else r.neighborhood+" -> "+r.cage
                            fun same(r:RouteResult?):String =
                                if(r==null || baseline==null) "nao avaliado"
                                else if(r.neighborhood==baseline.neighborhood && r.cage==baseline.cage &&
                                    r.priorityIndex==baseline.priorityIndex) "IGUAL" else "DIVERGENTE"
                            end("V85.12 BENCH OFFLINE | imagem="+dims+" | linhas="+detected.rowCount+
                                "\nBASE V85.9 2 OCR: "+shown(baseline)+" | OCR="+(msB+msC)+"ms (bairro="+msB+", gaiola="+msC+")"+
                                "\n1. OCR UNICO 100%: "+shown(single)+" | OCR="+ms1+"ms | "+same(single)+
                                "\n2. GAIOLA ESPECIAL (geometria e regex): "+shown(special)+
                                " | parse="+parseMs+"ms | "+same(special)+
                                "\n3. OCR UNICO 85%: "+shown(smallSingle)+" | OCR="+ms2+"ms | "+same(smallSingle)+
                                "\n   Gaiola especial 85%: "+shown(smallSpecial)+" | "+same(smallSpecial)+
                                "\nProcessamento offline: nenhuma mensagem enviada. Nao usar candidato divergente."
                            )
                        }
                    }
                }
            }
        } catch(error:Throwable) {
            end("Benchmark interrompido: "+(error.message ?: error.javaClass.simpleName))
        }
    }


    private data class BairroFirstHit(""")
a=once(a,"    private lateinit var status: TextView","""    private lateinit var status: TextView
    private lateinit var v8512Report: TextView
""")
a=once(a,"        setContentView(R.layout.activity_main)","""        setContentView(R.layout.activity_main)

        val panel=findViewById<android.view.ViewGroup>(android.R.id.content)
        val scroll=panel.getChildAt(0) as android.widget.ScrollView
        val area=scroll.getChildAt(0) as android.widget.LinearLayout
        val pick=Button(this)
        pick.text="V85.12: TESTAR 3 OCRs EM IMAGEM (SEM ENVIO)"
        v8512Report=TextView(this)
        v8512Report.text="Desative a automacao da versao experimental e selecione uma imagem na galeria."
        v8512Report.setTextIsSelectable(true)
        area.addView(pick,1)
        area.addView(v8512Report,2)
        pick.setOnClickListener {
            if(Prefs.isEnabled(this)) {
                v8512Report.text="Desligue Automacao ativa antes do teste offline."
            } else {
                val intent=Intent(Intent.ACTION_OPEN_DOCUMENT)
                intent.addCategory(Intent.CATEGORY_OPENABLE)
                intent.type="image/*"
                startActivityForResult(intent,8512)
            }
        }
""")
a=once(a,"    override fun onResume() {","""    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=8512 || resultCode!=RESULT_OK) return
        val uri=data?.data ?: return
        val service=WhatsRouteAccessibilityService.v8512CurrentService
        if(service==null) {
            v8512Report.text="Ative o servico de Acessibilidade V85.12 para usar o detector real."
            return
        }
        v8512Report.text="Executando benchmark offline; nenhum envio sera realizado."
        service.v8512Bench(uri) { result ->
            runOnUiThread { v8512Report.text=result }
        }
    }

    override fun onResume() {""")
g=once(g,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24threeocrv8512"')
g=once(g,"versionCode = 859","versionCode = 8512")
g=once(g,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.12-s24-three-ocr-offline"')
assert r.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
r=r.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (V85.12 3 OCR OFFLINE)")
ET.fromstring(r)
for key in ('v858ConfirmEditorItems(root)','setExecutor(v859OcrHintExecutor)',
            'ModalFilter.filter(','isFeuRosaRowV684','verifySendResult(route, 0, 0)'):
    assert key in s,key
assert "sendSmsOnlyV664(" not in s
sfile.write_text(s,encoding="utf-8")
afile.write_text(a,encoding="utf-8")
gfile.write_text(g,encoding="utf-8")
rfile.write_text(r,encoding="utf-8")
print("V85.12: gallery offline 2-OCR baseline / one-pass / cage-geometric / 85-percent one-pass. WhatsApp send untouched.")
