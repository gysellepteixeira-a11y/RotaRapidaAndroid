"""V86.1 adaptive one-pass OCR shadow using geometry relative to detected table.
Leaves all V85.9 live OCR, route choice, priorities, WhatsApp sending and proof intact.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src,old,new):
    n=src.count(old)
    assert n==1,("V861 anchor",old[:120],n)
    return src.replace(old,new,1)
anchor="""        val started = SystemClock.elapsedRealtime()
        v78BairroWidth=bairroBitmap.width"""
s=once(s,anchor,"""        // V86.1 separate adaptive one-pass OCR, observational only.
        // The original denseBitmap remains owned by the V85.9 pipeline.
        AdaptiveOcrShadowV861.start(
            this, denseBitmap, x1, x2, rowCount
        )

"""+anchor)
anchor="    private fun sendRouteInCurrentChat(route: RouteResult) {"
s=once(s,anchor,anchor+"""
        AdaptiveOcrShadowV861.recordLegacy(this,route.neighborhood,route.cage)
""")
anchor='''            appendLine("V85.9 TURBO | ADPF="+v859HintStatus+" | tarefasOCRexecutor="+v859HintTasks+" | alvoJob=16ms")'''
s=once(s,anchor,anchor+'''
            appendLine("V86.1 ADAPTATIVO | "+AdaptiveOcrShadowV861.snapshot())''')
g0='applicationIdSuffix = ".s24turbov859"'
assert g0 in gradle
gradle=gradle.replace(g0,'applicationIdSuffix = ".s24adaptivev861"')
gradle=once(gradle,"versionCode = 859","versionCode = 861")
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "86.1-s24-adaptive-shadow"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V86.1 ADAPTATIVO TESTE)")
ET.fromstring(strings)
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
helper=Path("app/src/main/java/com/gy/rotarapida/AdaptiveOcrShadowV861.kt")
assert not helper.exists()
helper.write_text(r'''package com.gy.rotarapida

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

/**
 * V86.1 - compare ONE OCR on a geometry-adapted cage+neighborhood mosaic with
 * existing production two-OCR path. No candidate can be used to send.
 */
internal object AdaptiveOcrShadowV861 {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var serial = 0L
    private var startedMs = 0L
    private var status = "SEM_AMOSTRA"
    private var legacy = ""
    private var candidate = ""
    private var lastContext: Context? = null

    @Synchronized fun snapshot(): String = status

    @Synchronized fun recordLegacy(context: Context, neighborhood: String, cage: String) {
        if (startedMs == 0L) return
        legacy = neighborhood + " -> " + cage
        updateStatus()
        publish(context)
    }

    @Synchronized private fun updateStatus() {
        val relation = when {
            legacy.isEmpty() -> "AGUARDANDO_ENVIO"
            candidate.isEmpty() -> "SEM_PROVA"
            candidate == legacy -> "IGUAL"
            else -> "DIVERGENTE"
        }
        val head=status.substringBefore(" | BASE=")
        status=head+" | BASE="+legacy.ifBlank { "PENDENTE" }+
            " | CANDIDATO="+candidate.ifBlank { "SEM_PROVA" }+
            " | COMPARACAO="+relation+" | NUNCA_ENVIA"
    }

    private fun publish(context: Context) {
        Log.i("RR_ADAPTIVE_V861", "V86.1 ADAPTATIVO | "+snapshot())
        // Update the diagnostic visible from the app, even if shadow finishes
        // after the WhatsApp confirmation; preserve all original measurements.
        val report=Prefs.speedDiagnostic(context)
        if (report.contains("V86.1 ADAPTATIVO |")) {
            val newLine="V86.1 ADAPTATIVO | "+snapshot()
            val updated=report.replace(Regex("V86[.]1 ADAPTATIVO [|][^\\n]*"),newLine)
            if(updated!=report) Prefs.setSpeedDiagnosticReport(context,updated)
        }
    }

    fun start(context: Context, dense: Bitmap, x1: Int, x2: Int, rows: Int) {
        val seq: Long
        synchronized(this) {
            serial++
            seq=serial
            startedMs=SystemClock.elapsedRealtime()
            status="EXECUTANDO"
            legacy=""
            candidate=""
            lastContext=context.applicationContext
        }
        val begun=SystemClock.elapsedRealtime()
        // Positions come from the live Agency anchor and measured table size,
        // NOT fixed source-image coordinates. Preserve row Y in both columns.
        val cageWidth=maxOf(52,(dense.width*0.115f).toInt()).coerceAtMost(dense.width)
        val bairroWidth=x2-x1
        val expandedCage=(cageWidth*2).coerceAtMost(450)
        val gap=20
        val totalWidth=expandedCage+gap+bairroWidth
        val composite=try {
            Bitmap.createBitmap(totalWidth,dense.height,Bitmap.Config.ARGB_8888).also { out ->
                val canvas=Canvas(out)
                canvas.drawColor(Color.WHITE)
                val paint=Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(dense,Rect(0,0,cageWidth,dense.height),
                    Rect(0,0,expandedCage,dense.height),paint)
                canvas.drawBitmap(dense,Rect(x1,0,x2,dense.height),
                    Rect(expandedCage+gap,0,totalWidth,dense.height),paint)
            }
        } catch(e: Throwable) {
            synchronized(this) {
                if(serial==seq) { status="PREPARO_FALHOU:"+e.javaClass.simpleName; publish(context) }
            }
            return
        }
        val prep=SystemClock.elapsedRealtime()-begun
        val ocrAt=SystemClock.elapsedRealtime()
        try {
            recognizer.process(InputImage.fromBitmap(composite,0))
                .addOnSuccessListener { result ->
                    val ocrMs=SystemClock.elapsedRealtime()-ocrAt
                    var bestName=""
                    var bestPriority=Int.MAX_VALUE
                    var bestTop=Int.MIN_VALUE
                    var bestY=-1
                    val bairroFrom=expandedCage+gap
                    fun consider(raw: String, box: Rect?) {
                        if(box==null || box.centerX()<bairroFrom) return
                        val match=RouteParser.matchPriority(raw) ?: return
                        if(match.first<bestPriority ||
                            (match.first==bestPriority && box.top>bestTop)) {
                            bestName=match.second
                            bestPriority=match.first
                            bestTop=box.top
                            bestY=box.centerY()
                        }
                    }
                    for(block in result.textBlocks) for(line in block.lines) {
                        if(RouteParser.isFeuRosaRowV684(line.text)) continue
                        consider(line.text,line.boundingBox)
                        for(element in line.elements) consider(element.text,element.boundingBox)
                    }
                    var code:String?=null
                    if(bestY>=0) {
                        val rowPitch=dense.height.toFloat()/rows.coerceAtLeast(1)
                        val tolerance=maxOf(6,(rowPitch*0.48f).toInt())
                        // Candidate cages must be inside the detected cage column
                        // AND on the selected neighborhood's geometric row.
                        fun cage(raw:String,box:Rect?) {
                            if(box==null || box.centerX()>=expandedCage ||
                                kotlin.math.abs(box.centerY()-bestY)>tolerance) return
                            val found=RouteParser.extractCage(raw)
                            if(found!=null && code==null) code=found
                        }
                        for(block in result.textBlocks) for(line in block.lines) {
                            cage(line.text,line.boundingBox)
                            for(element in line.elements) cage(element.text,element.boundingBox)
                        }
                    }
                    synchronized(this) {
                        if(serial==seq) {
                            candidate=if(bestName.isNotBlank() && code!=null)
                                bestName+" -> "+code else ""
                            status="OCR_UNICO="+ocrMs+"ms | PREPARO="+prep+
                                "ms | dimensao="+totalWidth+"x"+dense.height+
                                " | prioridade="+(if(bestPriority==Int.MAX_VALUE) "-" else bestPriority.toString())+
                                " | linhaY="+bestY
                            updateStatus()
                            publish(context)
                        }
                    }
                }
                .addOnFailureListener { e ->
                    synchronized(this) {
                        if(serial==seq) {
                            status="OCR_FALHOU:"+e.javaClass.simpleName+
                                " | PREPARO="+prep+"ms"
                            updateStatus()
                            publish(context)
                        }
                    }
                }
                .addOnCompleteListener { composite.recycle() }
        } catch(e:Throwable) {
            composite.recycle()
            synchronized(this) {
                if(serial==seq) {
                    status="INICIO_FALHOU:"+e.javaClass.simpleName
                    updateStatus()
                    publish(context)
                }
            }
        }
    }
}
''',encoding="utf-8")
# Production protections must still exist.
for needle in ("verifySendResult(route, 0, 0)","V69 GRUPO FECHADO",
    "ModalFilter.filter(","readDenseCageOnly(","isFeuRosaRowV684"):
    assert needle in s,needle
print("V86.1 shadow installed: adaptive geometric OCR one pass, original sending intact")
