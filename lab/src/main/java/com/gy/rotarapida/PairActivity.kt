package com.gy.rotarapida

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.*
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.math.ceil

internal fun percentile(ms: List<Double>, q: Double): Double? {
    if (ms.isEmpty()) return null
    val sorted = ms.sorted()
    return if (q == 0.5) (sorted[(sorted.size-1)/2]+sorted[sorted.size/2])/2
        else sorted[(ceil(q*sorted.size).toInt()-1).coerceIn(sorted.indices)]
}

class PairActivity : Activity() {
    private val rec by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val inputs = linkedMapOf<String,Uri>()
    private lateinit var summary: TextView
    private lateinit var truth: EditText
    private lateinit var names: EditText
    private lateinit var fake: CheckBox
    private lateinit var select: Button
    private lateinit var run: Button
    private var active = false
    private val log by lazy { File(filesDir,"last-benchmark.txt") }
    private val standard = listOf("Eurico","Rosario","Manoel Plaza","Mata da Praia","Praia da Baleia","Morada de Laranjeiras")
    private val fixtures = mapOf("0121" to "Morada de Laranjeiras|D39","0122" to "Mata da Praia|A26",
        "0123" to "Morada de Laranjeiras|G16","0124" to "Morada de Laranjeiras|E06","0125" to "-",
        "0126" to "-","0127" to "-","0128" to "Eurico|C14","0129" to "Rosario|B03","0130" to "Rosario|E08")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        setContentView(ScrollView(this).apply { addView(panel) })
        fun label(s:String) = TextView(this).apply { text=s; panel.addView(this) }
        fun button(s:String) = Button(this).apply { text=s; panel.addView(this) }
        select=button("Selecionar imagens")
        select.setOnClickListener { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type="image/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
        },1) }
        label("Prioridades, uma por linha")
        names=EditText(this).apply { setText(standard.joinToString("\n")); panel.addView(this) }
        fake=CheckBox(this).apply { text="Incluir FAKE conforme a configuração do teste"; panel.addView(this) }
        label("Confira o gabarito antes de medir. Use arquivo|bairro|gaiola ou arquivo|-. C14 precisa de conferência visual.")
        truth=EditText(this).apply { panel.addView(this) }
        run=button("Medir 20 pares por imagem")
        run.setOnClickListener { if (!active) start() }
        button("Ver últimas execuções").setOnClickListener {
            val lines=if(log.exists()) log.readLines().takeLast(40) else emptyList()
            summary.text=lines.joinToString("\n")
        }
        button("Exportar relatório completo").setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type="text/plain"; putExtra(Intent.EXTRA_TITLE,"S24-OCR-AB.txt")
            },2)
        }
        summary=label(getPreferences(0).getString("summary","Selecione as imagens do ensaio.").orEmpty())
        summary.setTextIsSelectable(true)
    }

    override fun onActivityResult(code:Int,result:Int,data:Intent?) {
        super.onActivityResult(code,result,data)
        if(result!=RESULT_OK || data==null) return
        if(code==2) {
            data.data?.let { uri -> if (log.exists()) contentResolver.openOutputStream(uri)?.use { out ->
                log.inputStream().use { it.copyTo(out) }
            } }
            return
        }
        if(code!=1 || active) return
        val clip=data.clipData
        val uris=if(clip!=null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        inputs.clear()
        for (u in uris.distinct()) {
            val name=contentResolver.query(u,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if(it.moveToFirst()) it.getString(0) else null
            } ?: u.lastPathSegment.orEmpty()
            if(name in inputs || '|' in name || '\n' in name) {
                inputs.clear(); summary.text="Seleção com nomes inválidos ou repetidos."; return
            }
            inputs[name]=u
        }
        truth.setText(inputs.keys.joinToString("\n") { f ->
            val key=Regex("WA([0-9]{4})\\.jpg$",RegexOption.IGNORE_CASE).find(f)?.groupValues?.get(1)
            f+"|"+(fixtures[key] ?: "?")
        })
    }

    private data class Sample(val file:String,val arm:String,val round:Int,val key:String,val ms:Double,val ok:Boolean)
    private fun start() {
        val priorities=names.text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val expected=truth.text.lines().associate { it.substringBefore('|') to it.substringAfter('|',"").trim() }
        if(inputs.isEmpty() || expected.keys!=inputs.keys || priorities.isEmpty() ||
            expected.values.any { it!="-" && (it.substringBefore('|') !in priorities || !Regex("[A-Z][0-9]{2}").matches(it.substringAfter('|',""))) }) {
            summary.text="Confira as imagens, as prioridades e todas as linhas do gabarito."; return
        }
        RouteParser.configurePriorities(priorities)
        val includeFake=fake.isChecked
        fun ns()=SystemClock.elapsedRealtimeNanos()
        val records=mutableListOf<Sample>()
        val files=inputs.keys.sorted()
        val plan=buildList {
            for(round in 0..20) for((i,f) in files.withIndex()) {
                val first=if((i+round)%2==0) "A" else "B"
                add(Triple(round,f,first)); add(Triple(round,f,if(first=="A") "B" else "A"))
            }
        }
        log.writeText("A=V85.25 FULL experimental; B=placa + A se inconclusiva; 0=aquecimento; ms decorridos; etapas em us\n"+
            "prioridades="+priorities.joinToString("|")+" fake="+includeFake+"\n"+truth.text+"\n")
        active=true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        select.isEnabled=false; run.isEnabled=false; truth.isEnabled=false; names.isEnabled=false; fake.isEnabled=false
        fun stop(msg:String) {
            active=false
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            select.isEnabled=true; run.isEnabled=true; truth.isEnabled=true; names.isEnabled=true; fake.isEnabled=true
            summary.text=msg; log.appendText(msg+"\n"); getPreferences(0).edit().putString("summary",msg).apply()
        }
        fun next(index:Int) {
            if(isDestroyed || isFinishing) { active=false; rec.close(); return }
            if(index==plan.size) {
                val out=StringBuilder()
                val gains=mutableListOf<Double>()
                for(f in files) {
                    val rows=records.filter { it.file==f }
                    val pairs=rows.groupBy { it.round }.values.filter { pair -> pair.size==2 && pair.all { it.ok && it.key!="-" } }
                    fun values(arm:String)=pairs.map { p -> p.single { it.arm==arm }.ms }
                    val av=values("A"); val bv=values("B")
                    val diff=av.zip(bv){ x,y -> x-y }; gains+=diff
                    fun fmt(x:Double?)=x?.let { "%.1f".format(it) } ?: "—"
                    out.appendLine(f+"  acertos A/B "+listOf("A","B").joinToString("/") { arm -> rows.count { it.arm==arm && it.ok }.toString() }+
                        " de 20; pares "+av.size+"; med/p95 ms A "+fmt(percentile(av,0.5))+"/"+fmt(percentile(av,0.95))+
                        " B "+fmt(percentile(bv,0.5))+"/"+fmt(percentile(bv,0.95))+"; Δ "+fmt(percentile(diff,0.5)))
                }
                out.appendLine("Δ mediano pareado (A−B, ms): "+(percentile(gains,0.5) ?: "—"))
                stop(out.toString()); return
            }
            val (round,f,arm)=plan[index]
            val uri=inputs.getValue(f)
            val start=ns()
            val source=try { contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }
                catch(e:Exception){ null }
            if(source==null) { stop("Falha de decode em "+f); return }
            val decoded=ns()
            val image=ModalFilter.filter(source,source,0,includeFake)
            val ready=ns()
            val pipeline=ExperimentalImagePipeline(rec,arm=="B")
            pipeline.run(image) { initial ->
                val decision=ns()
                fun finish(result:ExperimentalImageResult, retried:Boolean) {
                    val end=ns()
                    if (!image.isRecycled) image.recycle()
                    if(isDestroyed || isFinishing) { active=false; rec.close(); return }
                    val route=result.route
                    val key=route?.let { it.neighborhood+"|"+it.cage.uppercase() } ?: "-"
                    val ok=key==expected[f] && (route==null || priorities.indexOf(route.neighborhood)==route.priorityIndex)
                    val ms=(end-start)/1e6
                    if(round>0) records+=Sample(f,arm,round,key,ms,ok)
                    val line="r=$round $arm $f resultado=$key ok=$ok totalMs=$ms decodeUs="+(decoded-start)/1000+
                        " filtroUs="+(ready-decoded)/1000+" geoMs="+initial.geometryMs+" OCRms="+initial.ocrMs+
                        " "+initial.reason+" "+initial.profile+" fallbackUs="+(if(retried) (end-decision)/1000 else 0)+
                        (if(retried) " "+result.reason+" "+result.profile else "")
                    log.appendText(line+"\n")
                    summary.text="${index+1}/${plan.size}\n"+line
                    summary.post { next(index+1) }
                }
                if(arm=="B" && initial.route==null && !isDestroyed && !isFinishing)
                    ExperimentalImagePipeline(rec,false).run(image) { finish(it,true) }
                else finish(initial,false)
            }
        }
        next(0)
    }
    override fun onDestroy() { if(!active) rec.close(); super.onDestroy() }
}
