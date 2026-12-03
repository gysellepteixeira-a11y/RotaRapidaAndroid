from pathlib import Path
import sys
mode=sys.argv[1]
assert mode in ("d","e","f")
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
def once(src,old,new):
    assert src.count(old)==1,(old,src.count(old))
    return src.replace(old,new,1)
if mode=="d":
    a=s.index("    private fun runOcrWarmV66() {")
    b=s.index("\n    private fun ",a+20)
    s=s[:a]+"    private fun runOcrWarmV66() { /* V85.3 D: all warm triggers disabled */ }\n"+s[b:]
    a=s.index("    private fun warmUpRecognizer() {")
    b=s.index("\n    private fun ",a+20)
    # Preserve subsequent declarations if present: replace only balanced function body.
    start=s.index("{",a)
    depth=1
    end=start+1
    while depth:
        if s[end]=="{": depth+=1
        elif s[end]=="}": depth-=1
        end+=1
    s=s[:start+1]+" /* V85.3 D: legacy warm disabled */ "+s[end-1:]
    s=s.replace("handler.postDelayed(this, OCR_WARM_INTERVAL_V66_MS)","/* periodic warm disabled */")
    s=s.replace("handler.postDelayed(ocrWarmRunnableV66, OCR_WARM_INTERVAL_V66_MS)","/* periodic warm disabled */")
    s=once(s,"| intervalo=15s | completo=60s | standbyCarregando=true","| intervalo=OFF | completo=OFF | standbyCarregando=false")
else:
    priority="android.os.Process.THREAD_PRIORITY_DEFAULT" if mode=="e" else "android.os.Process.THREAD_PRIORITY_DISPLAY"
    anchor='''    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }'''
    replacement='''    private val v853Executor=java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread({
            try { android.os.Process.setThreadPriority('''+priority+''') } catch (_: SecurityException) {}
            runnable.run()
        }, "V853-MLKit")
    }
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v853Executor).build())
    }'''
    s=once(s,anchor,replacement)
    s=once(s,"        recognizer.close()","        recognizer.close()\n        v853Executor.shutdown()")
s=once(s,"V85.2 S24 OCR | modo=A","V85.3 S24 OCR | modo="+mode.upper())
p.write_text(s,encoding="utf-8")
p=Path("app/build.gradle.kts")
s=p.read_text(encoding="utf-8")
p.write_text(once(s,'.s24v852a','.s24v853'+mode),encoding="utf-8")
p=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
p.write_text(once(s,"Rota Rápida (S24 V85.2 A)","Rota Rápida (S24 V85.3 "+mode.upper()+")"),encoding="utf-8")
print("V85.3",mode,"applied")
