from pathlib import Path
import xml.etree.ElementTree as ET
root=Path("app/src/main/java/com/gy/rotarapida")
p=root/"WhatsRouteAccessibilityService.kt"
a=root/"MainActivity.kt"
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
m=a.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(h,old,new):
    assert h.count(old)==1,(old[:100],h.count(old))
    return h.replace(old,new,1)
worker = """package com.gy.rotarapida

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

// Explicit manual CPU load for 30 seconds, isolated from OCR and WhatsApp logic.
object CpuLoadV8511 {
    const val MAX_MS=30_000L
    @Volatile var active=false
        private set
    @Volatile var status="NOT_STARTED"
        private set
    @Volatile var workers=0
        private set
    @Volatile var startAt=0L
        private set
    @Volatile private var sink=0L

    @Synchronized fun start(context:Context):Boolean {
        if(active) return false
        val app=context.applicationContext
        if(thermal(app)>=2 || battery(app)>=400) {
            status="HOT_BEFORE_START"
            return false
        }
        workers=Runtime.getRuntime().availableProcessors().coerceIn(1,12)
        startAt=SystemClock.elapsedRealtime()
        status="RUNNING"
        active=true
        for(i in 0 until workers) {
            Thread({
                var x=(i+1).toLong()
                while(active && SystemClock.elapsedRealtime()-startAt<MAX_MS) {
                    repeat(16384) {
                        x=x xor (x shl 13)
                        x=x xor (x ushr 7)
                        x=x xor (x shl 17)
                    }
                    sink=x
                }
                if(active && SystemClock.elapsedRealtime()-startAt>=MAX_MS) stop("TIME_LIMIT")
            },"V8511-CPU-"+i).apply { isDaemon=true; start() }
        }
        Thread({
            while(active) {
                if(SystemClock.elapsedRealtime()-startAt>=MAX_MS) { stop("TIME_LIMIT"); break }
                if(thermal(app)>=2) { stop("THERMAL_MODERATE"); break }
                if(battery(app)>=400) { stop("BATTERY_40C"); break }
                try { Thread.sleep(200L) } catch (_:InterruptedException) { stop("INTERRUPTED"); break }
            }
        },"V8511-THERMAL-GUARD").apply { isDaemon=true; start() }
        return true
    }
    @Synchronized fun stop(reason:String="USER_STOP") {
        if(!active) return
        active=false
        status=reason
    }
    private fun thermal(c:Context):Int=try {
        if(Build.VERSION.SDK_INT>=29)
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        else 0
    } catch (_:Exception) { 2 }
    private fun battery(c:Context):Int=try {
        c.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,400) ?: 400
    } catch (_:Exception) { 400 }
}
"""
(root/"CpuLoadV8511.kt").write_text(worker,encoding="utf-8")
m=once(m,"    private lateinit var status: TextView",'''    private lateinit var status: TextView
    private lateinit var cpuButton: Button
    private lateinit var cpuInfo: TextView''')
m=once(m,"            status.text = Prefs.status(this@MainActivity)",'''            status.text = Prefs.status(this@MainActivity)
            if(::cpuButton.isInitialized) {
                cpuButton.text=if(CpuLoadV8511.active) "PARAR CARGA CPU" else "INICIAR CPU 100% (30s)"
                cpuInfo.text=if(CpuLoadV8511.active)
                    "CPU carregada por "+CpuLoadV8511.workers+" threads. Abra WhatsApp. Maximo 30s."
                else "Carga parada: "+CpuLoadV8511.status
            }''')
m=once(m,"        setContentView(R.layout.activity_main)",'''        setContentView(R.layout.activity_main)
        val scroll=(findViewById<android.view.ViewGroup>(android.R.id.content)
            .getChildAt(0) as android.widget.ScrollView)
        val content=scroll.getChildAt(0) as android.widget.LinearLayout
        cpuButton=Button(this)
        cpuInfo=TextView(this)
        cpuButton.text="INICIAR CPU 100% (30s)"
        cpuInfo.text="Teste experimental, para automaticamente em 30s ou por calor."
        content.addView(cpuButton,1)
        content.addView(cpuInfo,2)
        cpuButton.setOnClickListener {
            if(CpuLoadV8511.active) CpuLoadV8511.stop()
            else CpuLoadV8511.start(this)
            cpuButton.text=if(CpuLoadV8511.active) "PARAR CARGA CPU" else "INICIAR CPU 100% (30s)"
            cpuInfo.text=CpuLoadV8511.status
        }''')
s=once(s,"    private var v84WarmOverlapAtRoute=false",'''    private var v84WarmOverlapAtRoute=false
    private var v8511LoadAtRoute=false''')
s=once(s,"        v84WarmOverlapAtRoute=ocrWarmBusyV66",'''        v84WarmOverlapAtRoute=ocrWarmBusyV66
        v8511LoadAtRoute=CpuLoadV8511.active''')
a0=s.index("    private fun idReport(")
b0=s.index("    private fun ",a0+25)
report=s[a0:b0]
report=once(report,'            appendLine("RESUMO")','''            appendLine("V85.11 CPU | ativaNaImagem="+v8511LoadAtRoute+" | ativaAgora="+CpuLoadV8511.active+" | workers="+CpuLoadV8511.workers+" | estado="+CpuLoadV8511.status)
            appendLine("RESUMO")''')
s=s[:a0]+report+s[b0:]
gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24cpubenchv8511"')
gradle=once(gradle,'versionCode = 859','versionCode = 8511')
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.11-s24-cpu-load-30s"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V85.11 CPU TEST)")
ET.fromstring(strings)
for mark in ("verifySendResult(route, 0, 0)","v858ConfirmEditorItems(root)","setExecutor(v859OcrHintExecutor)","ModalFilter.filter("):
    assert mark in s,mark
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
a.write_text(m,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.11 ready: user-started 30s CPU saturation, auto thermal cutoff, no OCR/send change")
