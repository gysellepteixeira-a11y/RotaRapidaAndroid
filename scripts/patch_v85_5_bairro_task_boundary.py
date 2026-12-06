"""V85.5: observe ML Kit bairro Task completion vs main success callback only.
Applies AFTER patch_s24_v851_baseline.py. No routing or OCR inputs changed.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gradle=Path("app/build.gradle.kts")
strings=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
g=gradle.read_text(encoding="utf-8")
r=strings.read_text(encoding="utf-8")

def once(src,old,new):
    n=src.count(old)
    assert n==1,(old[:120],n)
    return src.replace(old,new,1)

# The direct-executor observer performs a single monotonic clock read and
# atomic write; all logs and formatting remain off the critical callback.
s=once(s,'    private var v84Destroyed=false',
'''    private var v855BairroTaskNs=0L
    private var v855BairroCallbackNs=0L
    private var v855BairroTiming="NA"
    private val v855DirectExecutor=java.util.concurrent.Executor { runnable -> runnable.run() }
    private var v84Destroyed=false''')
a=s.index("    private fun readDenseBairroFirst(")
b=s.index("\n    private fun ",a+25)
t=s[a:b]
t=once(t,
'''        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
            .addOnSuccessListener { text ->''',
'''        val v855Submitted=SystemClock.elapsedRealtimeNanos()
        val v855Completed=java.util.concurrent.atomic.AtomicLong(0L)
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
            .addOnCompleteListener(v855DirectExecutor) {
                v855Completed.set(SystemClock.elapsedRealtimeNanos())
            }
            .addOnSuccessListener { text ->
                val v855Callback=SystemClock.elapsedRealtimeNanos()
                val v855Done=v855Completed.get()
                if(v855Done >= v855Submitted && v855Done <= v855Callback) {
                    v855BairroTaskNs=v855Done-v855Submitted
                    v855BairroCallbackNs=v855Callback-v855Done
                    v855BairroTiming="VALID"
                } else {
                    v855BairroTaskNs=0L
                    v855BairroCallbackNs=0L
                    v855BairroTiming="INVALID_ORDER_OR_MISSING"
                }''')
s=s[:a]+t+s[b:]
s=once(s,'        v84Requested="NOT_USED"\n',
'''        v855BairroTaskNs=0L
        v855BairroCallbackNs=0L
        v855BairroTiming="NA"
        v84Requested="NOT_USED"
''')
a=s.index("    private fun idReport(")
b=s.find("\n    private fun ",a+20)
if b<0: b=len(s)
t=s[a:b]
t=once(t,'            appendLine("RESUMO")\n',
'''            appendLine("V85.5 OCR FRONTEIRA | status="+v855BairroTiming+
                " | task="+(v855BairroTaskNs/1000000.0)+"ms"+
                " | callback="+(v855BairroCallbackNs/1000000.0)+"ms"+
                " | tipo=Task_observavel_nao_CPU_nativa")
            appendLine("RESUMO")
''')
s=s[:a]+t+s[b:]

g=once(g,'applicationIdSuffix = ".s24baselinev851"','applicationIdSuffix = ".s24taskv855"')
g=once(g,'versionCode = 851','versionCode = 855')
g=once(g,'versionName = "85.1-s24baseline"','versionName = "85.5-s24-task-diag"')
assert r.count("Rota Rápida (S24 BASE V85.1)")==2
r=r.replace("Rota Rápida (S24 BASE V85.1)","Rota Rápida (S24 V85.5 OCR TASK)")
ET.fromstring(r)
for marker in ('verifySendResult(route, 0, 0)','ModalFilter.filter(', 'isFeuRosaRowV684', 'readDenseCageOnly(', 'V85.5 OCR FRONTEIRA'):
    assert marker in s,marker
assert s.count('v855DirectExecutor')==2
assert s.count('recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))')==1
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8")
gradle.write_text(g,encoding="utf-8")
strings.write_text(r,encoding="utf-8")
print("V85.5: baseline + bairro completion boundary only. Route/send untouched.")
