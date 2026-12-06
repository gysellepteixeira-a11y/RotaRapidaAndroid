"""CPU/Perfetto A/B on V85.1, preserving all OCR inputs, route logic and send."""
from pathlib import Path
import xml.etree.ElementTree as ET

svc_path=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gradle_path=Path("app/build.gradle.kts")
strings_path=Path("app/src/main/res/values/strings.xml")
s=svc_path.read_text(encoding="utf-8")
g=gradle_path.read_text(encoding="utf-8")
r=strings_path.read_text(encoding="utf-8")

def once(src,old,new):
    assert src.count(old)==1,("CPU V851",old[:160],src.count(old))
    return src.replace(old,new,1)

def method(src,name):
    a=src.index("    private fun "+name+"(")
    b=src.find("\n    private fun ",a+20)
    return a,(b if b>=0 else len(src))

# Add trace counters; trace sections are asynchronous so they span the actual Task.
anchor='    private var tracePathV67=""\n'
fields='''    private val cpuDiagCounterV851=java.util.concurrent.atomic.AtomicInteger(0)
    private var cpuDiagBairroWallV851=0L
    private var cpuDiagCageWallV851=0L
    private var cpuDiagBairroDispatchTidV851=0
    private var cpuDiagCageDispatchTidV851=0
'''
s=once(s,anchor,fields+anchor)
s=once(s,'        tracePathV67=""\n','''        tracePathV67=""
        cpuDiagBairroWallV851=0L
        cpuDiagCageWallV851=0L
        cpuDiagBairroDispatchTidV851=0
        cpuDiagCageDispatchTidV851=0
''')

def instrument(src,name,needle,label,store,tid):
    a,b=method(src,name)
    t=src[a:b]
    at='''        val cpuDiagCookie=cpuDiagCounterV851.incrementAndGet()
        val cpuDiagAt=SystemClock.elapsedRealtimeNanos()
        val cpuDiagThread=android.os.Process.myTid()
        android.os.Trace.beginAsyncSection("RR_V851_'''+label+'''",cpuDiagCookie)
'''
    callback='''            .addOnCompleteListener { cpuDiagTask ->
                android.os.Trace.endAsyncSection("RR_V851_'''+label+'''",cpuDiagCookie)
                val cpuDiagWall=((SystemClock.elapsedRealtimeNanos()-cpuDiagAt)/1_000_000L).coerceAtLeast(0L)
                '''+store+'''=cpuDiagWall
                '''+tid+'''=cpuDiagThread
                android.util.Log.i("RR_CPU_DIAG",
                    "V851 CPU | etapa='''+label+'''" +
                    " | wall="+cpuDiagWall+"ms"+
                    " | dispatchTid="+cpuDiagThread+
                    " | callbackTid="+android.os.Process.myTid()+
                    " | concluido="+cpuDiagTask.isSuccessful+
                    " | nota=wall_inclui_espera_e_callback")
            }
'''
    t=once(t,needle,at+needle+callback)
    return src[:a]+t+src[b:]

s=instrument(s,"readDenseBairroFirst",
    '        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))\n',
    "BAIRRO","cpuDiagBairroWallV851","cpuDiagBairroDispatchTidV851")

# Instrument only dense cage; original 2-step route/crop unchanged.
a,b=method(s,"readDenseCageOnly")
t=s[a:b]
needle="        recognizer.process(input)\n"
if t.count(needle)!=1:
    raise RuntimeError("Dense cage OCR call not found")
s=instrument(s,"readDenseCageOnly",needle,
    "GAIOLA","cpuDiagCageWallV851","cpuDiagCageDispatchTidV851")

# Capture main detection and decode using the existing V67/V78 wall/CPU metrics.
a,b=method(s,"idReport")
t=s[a:b]
t=once(t,'            appendLine("RESUMO")\n','''            appendLine("V85.1 CPU DIAG | bairroWall="+cpuDiagBairroWallV851+"ms | gaiolaWall="+cpuDiagCageWallV851+"ms | bairroTid="+cpuDiagBairroDispatchTidV851+" | gaiolaTid="+cpuDiagCageDispatchTidV851+" | scanCPU="+v78DenseScanCpuMs+"ms | scanWall="+traceScanMsV67+"ms | decodeWall="+traceDecodeMsV67+"ms | trace=RR_V851_BAIRRO,RR_V851_GAIOLA | tipo=wall_ate_Task_complete")
            appendLine("RESUMO")
''')
s=s[:a]+t+s[b:]

# Keep separate installed package so the active accessibility service is explicit.
g=once(g,'applicationIdSuffix = ".pocotextv851"','applicationIdSuffix = ".s24cpudiagv851"')
r=once(r,"Rota Rápida (POCO TEXT V85.1)","Rota Rápida (S24 V85.1 CPU)")
ET.fromstring(r)
assert "hasExactNativeRouteProofV70(" in s
assert "ModalFilter.filter(" in s
assert "readDenseCageOnly(" in s
assert "verifySendResult(route, 0, 0)" in s
assert "sendSmsOnlyV664(" not in s
assert s.count('android.os.Trace.beginAsyncSection("RR_V851_')==2
assert s.count('android.os.Trace.endAsyncSection("RR_V851_')==2
assert s.count("recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))")==1

svc_path.write_text(s,encoding="utf-8")
gradle_path.write_text(g,encoding="utf-8")
strings_path.write_text(r,encoding="utf-8")
print("V85.1 CPU: same ML Kit and send, two async Perfetto slices + per-task CPU diagnosis.")
