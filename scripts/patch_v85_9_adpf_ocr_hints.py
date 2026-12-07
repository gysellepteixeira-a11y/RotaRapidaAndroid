"""V85.9: experimental Android Dynamic Performance Framework hint session.
Only wraps the existing ML Kit executor jobs; no artificial CPU load.
If unsupported, uses the same executor behavior as V85.8.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(h,old,new):
    n=h.count(old)
    assert n==1, (old[:100],n)
    return h.replace(old,new,1)

# Keep existing v857 worker, foreground priority and recognizer lifecycle.
# TextRecognitionOptions.executor is the only execution path wrapped.
needle='''    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v857OcrExecutor).build())
    }'''
replacement='''    // V85.9: send workload duration hints only for jobs executed on our OCR worker.
    // ML Kit may run some inference on internal threads: this does NOT control them.
    @Volatile private var v859HintStatus = "NOT_STARTED"
    @Volatile private var v859HintTasks = 0
    private var v859HintAttempted = false
    private var v859HintSession: android.os.PerformanceHintManager.Session? = null

    private val v859OcrHintExecutor = java.util.concurrent.Executor { job ->
        v857OcrExecutor.execute {
            if (!v859HintAttempted) {
                v859HintAttempted = true
                v859HintStatus = "UNSUPPORTED"
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    try {
                        val manager = getSystemService(android.content.Context.PERFORMANCE_HINT_SERVICE)
                            as? android.os.PerformanceHintManager
                        val session = manager?.createHintSession(
                            intArrayOf(android.os.Process.myTid()), 16_000_000L
                        )
                        if (session != null) {
                            v859HintSession = session
                            v859HintStatus = "ACTIVE"
                        }
                    } catch (_: RuntimeException) {
                        v859HintStatus = "UNAVAILABLE"
                    }
                }
            }
            val started = System.nanoTime()
            try {
                job.run()
            } finally {
                v859HintTasks += 1
                val duration = (System.nanoTime() - started).coerceAtLeast(1L)
                val session = v859HintSession
                if (session != null) {
                    try {
                        session.reportActualWorkDuration(duration)
                    } catch (_: RuntimeException) {
                        v859HintStatus = "REPORT_FAILED"
                        try { session.close() } catch (_: Exception) {}
                        v859HintSession = null
                    }
                }
            }
        }
    }
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v859OcrHintExecutor).build())
    }'''
s=once(s,needle,replacement)

# Clean up on worker before shutting it down. All accesses to session are
# serialized on the same OCR executor thread.
s=once(s,'        v857OcrExecutor.shutdown()','''        try {
            v857OcrExecutor.execute {
                try { v859HintSession?.close() } catch (_: Exception) {}
                v859HintSession = null
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
        v857OcrExecutor.shutdown()''')

# Add an explicit status into the already existing per-image diagnostic.
anchor='''            appendLine("RESUMO")'''
report_start=s.index("    private fun idReport(")
report_end=s.index("    private fun ",report_start+25)
report=s[report_start:report_end]
assert report.count(anchor)==1,report.count(anchor)
report=report.replace(anchor,'''            appendLine("V85.9 TURBO | ADPF="+v859HintStatus+" | tarefasOCRexecutor="+v859HintTasks+" | alvoJob=16ms")
            appendLine("RESUMO")''',1)
s=s[:report_start]+report+s[report_end:]

gradle=once(gradle,'applicationIdSuffix = ".s24confirmv858"','applicationIdSuffix = ".s24turbov859"')
gradle=once(gradle,'versionCode = 858','versionCode = 859')
gradle=once(gradle,'versionName = "85.8-s24-confirm-editor-scan"','versionName = "85.9-s24-adpf-ocr-hints"')
assert strings.count("Rota Rápida (S24 V85.8 CONFIRM EDITOR)")==2
strings=strings.replace("Rota Rápida (S24 V85.8 CONFIRM EDITOR)","Rota Rápida (S24 V85.9 TURBO ADPF)")
ET.fromstring(strings)
for x in ('val streamFirst=false','setExecutor(v859OcrHintExecutor)','v858ConfirmEditorItems(root)',
          'verifySendResult(route, 0, 0)','ModalFilter.filter(','isFeuRosaRowV684',
          'V69 GRUPO FECHADO','readMediaOriginalFull(media)','messageStillInEditor(items)'):
    assert x in s,x
assert "sendSmsOnlyV664(" not in s
assert s.count("reportActualWorkDuration(duration)")==1
assert s.count("v857OcrExecutor.shutdown()")==1
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.9 ADPF: 16ms target hints per OCR executor job, graceful no-op fallback, no routing/send changes")
