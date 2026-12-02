from pathlib import Path
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
def once(old,new):
    global s
    assert s.count(old)==1, (old,s.count(old))
    s=s.replace(old,new,1)

# Preserve the recognition model, crop, callbacks and route selection.
# One dedicated worker; the Android scheduler remains in control.
once('''    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
''','''    @Volatile private var v87OcrWorkerReport="NOT_RUN"
    private val v87OcrPool=java.util.concurrent.ThreadPoolExecutor(
        1, 1, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue<Runnable>(),
        java.util.concurrent.ThreadFactory { work ->
            Thread({
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND)
                } catch (_: Exception) {}
                work.run()
            }, "RR-S24-OCR")
        }
    ).apply { allowCoreThreadTimeOut(true) }

    private val v87OcrExecutor=java.util.concurrent.Executor { work ->
        val queued=SystemClock.elapsedRealtime()
        v87OcrPool.execute {
            val start=SystemClock.elapsedRealtime()
            val cpu=SystemClock.currentThreadTimeMillis()
            val priority=try {
                android.os.Process.getThreadPriority(android.os.Process.myTid())
            } catch (_: Exception) { 999 }
            try {
                work.run()
            } finally {
                v87OcrWorkerReport="queue="+(start-queued)+"ms | work="+(SystemClock.elapsedRealtime()-start)+"ms | workerCPU="+(SystemClock.currentThreadTimeMillis()-cpu)+"ms | priority="+priority
            }
        }
    }
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v87OcrExecutor).build())
    }
''')
# Avoid optional idle load during moderate thermal throttling.
# Never suppress real image processing, even in this state.
once('if(pm!=null && pm.currentThermalStatus>=3) return false',
     'if(pm!=null && pm.currentThermalStatus>=2) return false')
# Only keep the optional periodic warm active while armed.
once('''        if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) return true
        val battery=registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,0) ?: 0)!=0''',
     '''        return Prefs.isEnabled(this) && Prefs.searchArmed(this)''')
once('standbyCarregando=true','standbyCarregando=false')
# Capture thermal status at image entry and at report time. The latest
# executor sample is not necessarily an isolated native inference.
once('    private var v84WarmOverlapAtRoute=false',
     '''    private var v87ThermalAtImage=-1
    private fun v87Thermal():Int = try {
        (getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager)?.currentThermalStatus ?: -1
    } catch (_: Exception) { -1 }
    private var v84WarmOverlapAtRoute=false''')
once('        v84WarmOverlapAtRoute=ocrWarmBusyV66',
     '''        v87ThermalAtImage=v87Thermal()
        v84WarmOverlapAtRoute=ocrWarmBusyV66''')
# The textual report also contains RESUMO; use the unique image A/B line.
anchor='            appendLine("V84 AB | solicitado="+v84Requested+" | usado="+v82DecodeMode+" | fd="+v82FdMs+"ms | stream="+v82StreamMs+"ms")\n'
once(anchor,anchor+'''            appendLine("V87 S24 OCR | executor=DEDICATED | thermalInicio="+v87ThermalAtImage+" | thermalFim="+v87Thermal()+" | ultimoWorker="+v87OcrWorkerReport)
''')
for marker in ["UltraThinProofV80.accept(route,screenItems)","ModalFilter.filter(","V69 GRUPO FECHADO","hasExactNativeRouteProofV70(","isFeuRosaRowV684","readMediaOriginalFull(media)","verifySendResult(route, 0, 0)","V84 AB"]:
    assert marker in s,marker
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")

g=Path("app/build.gradle.kts")
t=g.read_text(encoding="utf-8")
assert t.count('applicationIdSuffix = ".pocotextv851"')==1
g.write_text(t.replace('applicationIdSuffix = ".pocotextv851"','applicationIdSuffix = ".s24ocrv87"'),encoding="utf-8")
q=Path("app/src/main/res/values/strings.xml")
t=q.read_text(encoding="utf-8")
assert t.count("Rota Rápida (POCO TEXT V85.1)")==1
q.write_text(t.replace("Rota Rápida (POCO TEXT V85.1)","Rota Rápida (S24 V87)"),encoding="utf-8")
print("V87 S24: dedicated OCR executor, thermal-aware warm, no changes to route logic or send.")
