package com.gy.rotarapida

import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ActivityNotFoundException
import android.view.WindowInsets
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

class PairActivity : ComponentActivity() {
    private val rec by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val inputs = linkedMapOf<String,Uri>()
    private lateinit var summary: TextView
    private lateinit var truth: EditText
    private lateinit var names: EditText
    private lateinit var fake: CheckBox
    private lateinit var select: Button
    private lateinit var run: Button
    private lateinit var filesButton: Button
    private lateinit var selectionState: TextView
    private lateinit var formError: TextView
    private val gallery = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { accept(it) }
    private val documents = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { accept(it) }
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching {
            requireNotNull(contentResolver.openOutputStream(uri)).use { out -> log.inputStream().use { it.copyTo(out) } }
        }.onFailure { formError.text="Falha ao exportar o relatório." }
    }
    private var active = false
    private val log by lazy { File(filesDir,"last-benchmark.txt") }
    private val standard = listOf("Eurico","Rosario","Manoel Plaza","Mata da Praia","Praia da Baleia","Morada de Laranjeiras")
    private val fixtures = mapOf("0121" to "Morada de Laranjeiras|D39","0122" to "Mata da Praia|A26",
        "0123" to "Morada de Laranjeiras|G16","0124" to "Morada de Laranjeiras|E06","0125" to "-",
        "0126" to "-","0127" to "-","0128" to "Eurico|C14","0129" to "Rosario|B03","0130" to "Rosario|E08")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        panel.isFocusableInTouchMode = true
        panel.requestFocus()
        window.setDecorFitsSystemWindows(false)
        setContentView(ScrollView(this).apply {
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
            addView(panel)
        })
        fun label(s:String) = TextView(this).apply { text=s; panel.addView(this) }
        fun button(s:String) = Button(this).apply { text=s; panel.addView(this) }
        select=button("Selecionar imagens")
        select.id=com.gy.rotarapida.lab.R.id.select_gallery
        filesButton=button("Selecionar em Arquivos")
        filesButton.id=com.gy.rotarapida.lab.R.id.select_documents
        selectionState=label("")
        showSelection()
        select.setOnClickListener {
            openPicker("Galeria") { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        filesButton.setOnClickListener { openPicker("Arquivos") { documents.launch(arrayOf("image/*")) } }
        label("Prioridades, uma por linha")
        names=EditText(this).apply { setText(standard.joinToString("\n")); panel.addView(this) }
        fake=CheckBox(this).apply { text="Incluir FAKE conforme a configuração do teste"; panel.addView(this) }
        label("Confira o gabarito antes de medir. Use arquivo|bairro|gaiola ou arquivo|-. C14 precisa de conferência visual.")
        truth=EditText(this).apply { panel.addView(this) }
        run=button("Medir 20 pares por imagem")
        formError=label("")
        run.setOnClickListener { if (!active) start() }
        button("Ver últimas execuções").setOnClickListener {
            val lines=if(log.exists()) log.readLines().takeLast(40) else emptyList()
            summary.text=lines.joinToString("\n")
        }
        button("Exportar relatório completo").setOnClickListener {
            if (log.exists()) openPicker("exportação") { export.launch("S24-OCR-AB.txt") }
            else formError.text="Ainda não há relatório para exportar."
        }
        summary=label(getPreferences(0).getString("summary","Selecione as imagens do ensaio.").orEmpty())
        summary.setTextIsSelectable(true)
        if (state != null) {
            val keys=state.getStringArrayList("files").orEmpty()
            val uris=state.getStringArrayList("uris").orEmpty()
            keys.zip(uris).forEach { (key,uri) -> inputs[key]=Uri.parse(uri) }
            names.setText(state.getString("priorities") ?: names.text)
            truth.setText(state.getString("truth").orEmpty())
            fake.isChecked=state.getBoolean("fake")
            showSelection()
        }
    }

    private fun countText() = if(inputs.size==1) "1 imagem selecionada" else "${inputs.size} imagens selecionadas"

    private fun showSelection(message:String="") {
        selectionState.text=listOf(countText(),message).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun openPicker(source:String, launch:()->Unit) {
        try { launch() }
        catch (e:ActivityNotFoundException) { pickerError(source) }
        catch (e:SecurityException) { pickerError(source) }
    }

    private fun pickerError(source:String) {
        val hint=if(source=="Galeria") "Toque em Selecionar em Arquivos." else "Tente Selecionar imagens."
        val message="Não foi possível abrir $source. $hint"
        showSelection(message)
        formError.text=message
    }

    private fun accept(uris:List<Uri>) {
        if (active) return
        if (uris.isEmpty()) {
            showSelection("Seleção cancelada ou vazia.")
            return
        }
        val incoming=linkedMapOf<String,Uri>()
        for ((i,uri) in uris.distinct().withIndex()) {
            var filename="imagem ${i+1}"
            try {
                filename=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                    if(it.moveToFirst()) it.getString(0) else null
                }?.takeIf { it.isNotBlank() } ?: filename
                val problem=when {
                    filename.any { it in "|\r\n" } -> "O nome de $filename contém um separador do gabarito."
                    filename in incoming -> "Duas imagens têm o nome $filename. Renomeie uma delas."
                    else -> null
                }
                if(problem!=null) { showSelection(problem); return }
                contentResolver.openInputStream(uri)?.use { require(it.read()!=-1) } ?: error("empty stream")
                incoming[filename]=uri
            } catch (e:Exception) {
                showSelection("Não foi possível ler $filename. Selecione a imagem novamente.")
                return
            }
        }
        val old=truth.text.lines().associateBy { it.substringBefore('|') }
        val draft=incoming.map { (f,uri) ->
            val existing=old[f]?.takeIf { inputs[f]==uri }
            val key=Regex("WA([0-9]{4})\\.jpg$",RegexOption.IGNORE_CASE).find(f)?.groupValues?.get(1)
            existing ?: (f+"|"+(fixtures[key] ?: "?"))
        }
        inputs.clear(); inputs.putAll(incoming)
        truth.setText(draft.joinToString("\n"))
        formError.text=""
        showSelection()
    }

    override fun onSaveInstanceState(out:Bundle) {
        super.onSaveInstanceState(out)
        out.putStringArrayList("files",ArrayList(inputs.keys))
        out.putStringArrayList("uris",ArrayList(inputs.values.map { it.toString() }))
        out.putString("truth",truth.text.toString())
        out.putString("priorities",names.text.toString())
        out.putBoolean("fake",fake.isChecked)
    }

    private data class Sample(val file:String,val arm:String,val round:Int,val key:String,val ms:Double,val ok:Boolean)
    private fun start() {
        val priorities=names.text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val validated=validateAnswers(inputs.keys,priorities,truth.text.toString())
        formError.text=validated.errors.joinToString("\n")
        if(validated.errors.isNotEmpty()) return
        val expected=validated.answers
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
        filesButton.isEnabled=false; select.isEnabled=false; run.isEnabled=false; truth.isEnabled=false; names.isEnabled=false; fake.isEnabled=false
        fun stop(msg:String) {
            active=false
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            filesButton.isEnabled=true; select.isEnabled=true; run.isEnabled=true; truth.isEnabled=true; names.isEnabled=true; fake.isEnabled=true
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
