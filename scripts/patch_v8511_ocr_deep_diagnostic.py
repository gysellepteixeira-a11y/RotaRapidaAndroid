"""V85.11 diagnostic-only OCR timings on the verified V85.9 Turbo build.

Records executor queue/run wall time and Bairro ML Kit submission-to-callback
wall time. These metrics are deliberately NOT labeled model inference time.
No second recognizer, no changes to routing, crops, warm cadence, UI, or sending.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src, old, new):
    n=src.count(old)
    assert n==1,(old[:100],n)
    return src.replace(old,new,1)
def section(src,name):
    a=src.index("    private fun "+name+"(")
    b=src.index("\n    private fun ",a+20)
    return a,b

# Worker-side counters: these are descriptive, not a profile of ML Kit
# internal/native threads. All writes happen on its existing single worker.
marker='''    private val v859OcrHintExecutor = java.util.concurrent.Executor { job ->
        v857OcrExecutor.execute {
'''
repl='''    @Volatile private var v8511QueueSumNs=0L
    @Volatile private var v8511QueueMaxNs=0L
    @Volatile private var v8511JobSumNs=0L
    @Volatile private var v8511JobMaxNs=0L
    @Volatile private var v8511WorkerJobs=0
    private var v8511BairroWarmBusy=false
    private var v8511BairroStartedAt=0L
    private var v8511BairroCallbackWall=0L
    private var v8511BairroCallbackCpu=0L
    private var v8511BairroStartCpu=0L

    private val v859OcrHintExecutor = java.util.concurrent.Executor { job ->
        val v8511QueuedAt=System.nanoTime()
        v857OcrExecutor.execute {
            val v8511QueueNs=(System.nanoTime()-v8511QueuedAt).coerceAtLeast(0L)
            v8511QueueSumNs+=v8511QueueNs
            v8511QueueMaxNs=maxOf(v8511QueueMaxNs,v8511QueueNs)
'''
s=once(s,marker,repl)
s=once(s,'''                val duration = (System.nanoTime() - started).coerceAtLeast(1L)
                val session = v859HintSession''','''                val duration = (System.nanoTime() - started).coerceAtLeast(1L)
                v8511WorkerJobs++
                v8511JobSumNs+=duration
                v8511JobMaxNs=maxOf(v8511JobMaxNs,duration)
                val session = v859HintSession''')

a,b=section(s,"readDenseBairroFirst")
t=s[a:b]
t=once(t,'''        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
''','''        // V85.11: ML Kit elapsed includes scheduling, native inference and callback.
        // No additional OCR requests or listeners.
        v8511BairroWarmBusy=ocrWarmBusyV66
        v8511BairroStartedAt=SystemClock.elapsedRealtime()
        v8511BairroStartCpu=SystemClock.currentThreadTimeMillis()
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
''')
t=once(t,'''                val bairroOcrMs = SystemClock.elapsedRealtime() - started
''','''                val bairroOcrMs = SystemClock.elapsedRealtime() - started
                v8511BairroCallbackWall=SystemClock.elapsedRealtime()-v8511BairroStartedAt
                v8511BairroCallbackCpu=SystemClock.currentThreadTimeMillis()-v8511BairroStartCpu
''')
t=once(t,'''            .addOnFailureListener { error ->
''','''            .addOnFailureListener { error ->
                v8511BairroCallbackWall=SystemClock.elapsedRealtime()-v8511BairroStartedAt
                v8511BairroCallbackCpu=SystemClock.currentThreadTimeMillis()-v8511BairroStartCpu
''')
s=s[:a]+t+s[b:]

# Dedicated diagnostic line, in image report only. Queue/job sums may include
# prior warmups. This is explicitly spelled out in the diagnostic.
a,b=section(s,"idReport")
t=s[a:b]
t=once(t,'            appendLine("RESUMO")','''            appendLine("V85.11 OCR DIAG | bairroWall="+v8511BairroCallbackWall+"ms | callbackThreadCpuDelta="+v8511BairroCallbackCpu+"ms | warmAtStart="+v8511BairroWarmBusy)
            appendLine("V85.11 EXECUTOR cumulativo | jobs="+v8511WorkerJobs+" | queueTotal="+(v8511QueueSumNs/1000000L)+"ms | queueMax="+(v8511QueueMaxNs/1000000L)+"ms | jobTotal="+(v8511JobSumNs/1000000L)+"ms | jobMax="+(v8511JobMaxNs/1000000L)+"ms | incluiWarm=true")
            appendLine("V85.11 NOTA | wallOCR inclui MLKit interno e callbacks; jobExecutor nao equivale a inferencia")
            appendLine("RESUMO")''')
s=s[:a]+t+s[b:]

gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24ocrdiagv8511"')
gradle=once(gradle,'versionCode = 859','versionCode = 8511')
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.11-s24-ocr-deep-diagnostic"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V85.11 OCR DIAG)")
ET.fromstring(strings)
for marker in ('v859OcrHintExecutor','v857OcrExecutor.shutdown()','readDenseCageOnly(','verifySendResult(route, 0, 0)','v858ConfirmEditorItems(root)','runOcrWarmV66()'):
    assert marker in s,marker
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.11: OCR wall, executor queue/run timing, warm-at-start; OCR and sending preserved")
