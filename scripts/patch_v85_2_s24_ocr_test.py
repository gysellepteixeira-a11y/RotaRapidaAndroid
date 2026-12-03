from pathlib import Path
import sys
mode=sys.argv[1]
assert mode in ("a","b","c")
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
def once(src,old,new):
    assert src.count(old)==1,(old,src.count(old))
    return src.replace(old,new,1)
if mode=="b":
    s=once(s,"val full=v84LastFullAt==0L || now-v84LastFullAt>=60_000L","val full=true")
    s=once(s,"| completo=60s |","| completo=15s |")
elif mode=="c":
    # Retain startup/arming warm; disable only periodic work.
    s=once(s,"handler.postDelayed(this, OCR_WARM_INTERVAL_V66_MS)","// V85.2 C: periodic warm disabled")
    s=once(s,"handler.postDelayed(ocrWarmRunnableV66, OCR_WARM_INTERVAL_V66_MS)","// V85.2 C: periodic warm disabled")
    s=once(s,"| intervalo=15s | completo=60s |","| intervalo=OFF | completo=OFF |")
# Observe completion with a direct executor; original success/failure callbacks
# remain on their original executor. This is a proxy, not native inference time.
anchor="    private var v84Destroyed=false"
s=once(s,anchor,'''    private var v852BairroTiming="NA"
    private var v852CageTiming="NA"
    private val v852DirectExecutor=java.util.concurrent.Executor { it.run() }
'''+anchor)
def instrument(src,name,call,callback,field):
    a=src.index("    private fun "+name+"(")
    b=src.index("\n    private fun ",a+20)
    t=src[a:b]
    old=call+"\n            .addOnSuccessListener { "+callback+" ->"
    new='''val v852Submitted=SystemClock.elapsedRealtimeNanos()
        val v852Completed=java.util.concurrent.atomic.AtomicLong(0L)
        '''+call+'''
            .addOnCompleteListener(v852DirectExecutor) {
                v852Completed.set(SystemClock.elapsedRealtimeNanos())
            }
            .addOnSuccessListener { '''+callback+''' ->
                val v852Callback=SystemClock.elapsedRealtimeNanos()
                val v852Done=v852Completed.get()
                '''+field+'''=if(v852Done>=v852Submitted && v852Done<=v852Callback)
                    "task="+((v852Done-v852Submitted)/1000000L)+"ms,callback="+((v852Callback-v852Done)/1000000L)+"ms"
                else "task=NA,callback=NA"'''
    return src[:a]+once(t,old,new)+src[b:]
s=instrument(s,"readDenseBairroFirst","recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))","text","v852BairroTiming")
s=instrument(s,"readDenseCageOnly","recognizer.process(input)","cageText","v852CageTiming")
s=once(s,'        v84Requested="NOT_USED"\n','        v852BairroTiming="NA"\n        v852CageTiming="NA"\n        v84Requested="NOT_USED"\n')
anchor='            appendLine("V84 WARM |'
assert s.count(anchor)==1
s=s.replace(anchor,'            appendLine("V85.2 S24 OCR | modo='+mode.upper()+' | bairro="+v852BairroTiming+" | gaiola="+v852CageTiming)\n'+anchor,1)
p.write_text(s,encoding="utf-8")
p=Path("app/build.gradle.kts")
s=p.read_text(encoding="utf-8")
p.write_text(once(s,'applicationIdSuffix = ".pocotextv851"','applicationIdSuffix = ".s24v852'+mode+'"'),encoding="utf-8")
p=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
p.write_text(once(s,"Rota Rápida (POCO TEXT V85.1)","Rota Rápida (S24 V85.2 "+mode.upper()+")"),encoding="utf-8")
print("V85.2 mode",mode,"applied; original OCR callbacks, crops, parser and send preserved")
