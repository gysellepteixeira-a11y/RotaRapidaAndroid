"""V85.2 S24 OCR LAB: post-send same-bitmap shadow ML Kit microbenchmark.

Base V85.1 CPU DIAG. Only adds a bitmap copy for every third image, then
benchmarks after the normal report. No additional OCR drives route or sending.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

path=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gp=Path("app/build.gradle.kts")
sp=Path("app/src/main/res/values/strings.xml")
s=path.read_text(encoding="utf-8")
g=gp.read_text(encoding="utf-8")
r=sp.read_text(encoding="utf-8")

def once(src,a,b):
    assert src.count(a)==1,("V852 anchor",a[:110],src.count(a))
    return src.replace(a,b,1)

anchor='    private val cpuDiagCounterV851=java.util.concurrent.atomic.AtomicInteger(0)\n'
new=r'''    // V85.2: a controlled, post-send-only benchmark; never influences route.
    private var v852SeenImages=0
    private var v852Eligible=false
    private var v852PendingBitmap:android.graphics.Bitmap?=null
    private var v852PendingCopyMs=0L
    private var v852LabInFlight=false
    private var v852LabRound=0

    private fun v852BeginImage() {
        v852SeenImages++
        v852Eligible=(v852SeenImages%3==0)
        // Do not recycle a bitmap that belongs to an active shadow OCR.
        if(!v852LabInFlight) {
            v852PendingBitmap?.recycle()
            v852PendingBitmap=null
        }
        v852PendingCopyMs=0L
    }

    private fun v852SaveBairro(input:android.graphics.Bitmap) {
        if(!v852Eligible || v852LabInFlight || v852PendingBitmap!=null) return
        try {
            val start=SystemClock.elapsedRealtimeNanos()
            v852PendingBitmap=input.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
            v852PendingCopyMs=(SystemClock.elapsedRealtimeNanos()-start)/1_000_000L
        } catch (ex:Throwable) {
            v852PendingBitmap=null
            android.util.Log.w("RR852_LAB","capturaFalhou="+ex.javaClass.simpleName)
        }
    }

    private fun v852ShadowAfterNormalReport(route:RouteResult) {
        val shot=v852PendingBitmap ?: return
        if(!v852Eligible || v852LabInFlight) return
        v852PendingBitmap=null
        v852LabInFlight=true
        val target=route.neighborhood
        val round=++v852LabRound
        android.util.Log.i("RR852_LAB","round="+round+
            " | capturada=true | bitmap="+shot.width+"x"+shot.height+
            " | copy="+v852PendingCopyMs+"ms | inicio=APOS_ENVIO")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if(processing) {
                android.util.Log.i("RR852_LAB","round="+round+" | pulando=ROTA_ATIVA")
                shot.recycle()
                v852LabInFlight=false
            } else {
                v852RunShadow(round,target,shot)
            }
        },2200L)
    }

    private fun v852RunShadow(round:Int,target:String,shot:android.graphics.Bitmap) {
        // This is NOT the production recognizer, except for the explicitly
        // labeled shared path; all results are log-only.
        val fresh=try {
            com.google.mlkit.vision.text.TextRecognition.getClient(
                com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
        } catch(ex:Throwable) {
            android.util.Log.e("RR852_LAB","round="+round+" | criarClienteFalhou="+ex.javaClass.simpleName)
            shot.recycle()
            v852LabInFlight=false
            return
        }
        var completed=false
        fun finish(reason:String) {
            if(completed) return
            completed=true
            try { fresh.close() } catch (_:Throwable) {}
            try { shot.recycle() } catch (_:Throwable) {}
            v852LabInFlight=false
            android.util.Log.i("RR852_LAB","round="+round+" | fim="+reason)
        }
        fun runStep(index:Int) {
            if(processing) {
                finish("ABORTADO_ROTA_ATIVA")
                return
            }
            if(index>=4) {
                finish("OK")
                return
            }
            val variant=if(index==0) "FRESH" else "SHARED"
            val client=if(index==0) fresh else recognizer
            val start=SystemClock.elapsedRealtimeNanos()
            val cookie=round*10+index
            android.os.Trace.beginAsyncSection("RR_V852_LAB_"+variant,cookie)
            try {
                client.process(com.google.mlkit.vision.common.InputImage.fromBitmap(shot,0))
                    .addOnCompleteListener { task ->
                        android.os.Trace.endAsyncSection("RR_V852_LAB_"+variant,cookie)
                        val wall=(SystemClock.elapsedRealtimeNanos()-start)/1_000_000L
                        var candidate="NONE"
                        var lines=0
                        if(task.isSuccessful) {
                            val all=task.result.textBlocks.flatMap { it.lines }
                            lines=all.size
                            candidate=all.mapNotNull { RouteParser.matchPriority(it.text) }
                                .minByOrNull { it.first }?.second ?: "NONE"
                        }
                        val same=RouteParser.normalize(candidate)==RouteParser.normalize(target)
                        android.util.Log.i("RR852_LAB","round="+round+
                            " | iter="+index+" | client="+variant+
                            " | wall="+wall+"ms | sucesso="+task.isSuccessful+
                            " | linhas="+lines+" | candidato="+candidate+
                            " | esperado="+target+" | igual="+same+
                            " | somenteDiagnostico=true")
                        runStep(index+1)
                    }
            } catch(ex:Throwable) {
                android.os.Trace.endAsyncSection("RR_V852_LAB_"+variant,cookie)
                android.util.Log.e("RR852_LAB","round="+round+" | erro="+ex.javaClass.simpleName)
                finish("ERRO")
            }
        }
        runStep(0)
    }

'''
s=once(s,anchor,new+anchor)

# Images are counted at the existing diagnostic start; no change to other
# recognition/decision paths. Bitmap is captured just before original OCR.
begin='    private fun idBegin(start:Long, found:Long, mediaMs:Long, height:Int){\n'
s=once(s,begin,begin+'        v852BeginImage()\n')
original='        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))\n'
s=once(s,original,'        v852SaveBairro(bairroBitmap)\n'+original)
report='    private fun idReport(route:RouteResult){\n'
s=once(s,report,report+'        v852ShadowAfterNormalReport(route)\n')

# Destroy cleanup only for a bitmap still waiting for the delayed shadow.
# Active shadow completion owns and recycles its bitmap.
destroy='    override fun onDestroy() {\n'
s=once(s,destroy,destroy+'''        if(!v852LabInFlight) {
            v852PendingBitmap?.recycle()
            v852PendingBitmap=null
        }
''')

assert g.count('applicationIdSuffix = ".s24cpudiagv851"')==2,g.count('applicationIdSuffix = ".s24cpudiagv851"')
g=g.replace('applicationIdSuffix = ".s24cpudiagv851"','applicationIdSuffix = ".s24ocrlabv852"')
assert r.count("Rota Rápida (S24 V85.1 CPU)")>=1
r=r.replace("Rota Rápida (S24 V85.1 CPU)","Rota Rápida (S24 V85.2 OCR LAB)")
ET.fromstring(r)
for guard in ['hasExactNativeRouteProofV70(','verifySendResult(route, 0, 0)','ModalFilter.filter(','V85.1 TEXT GUARD |','readDenseCageOnly(']:
    assert guard in s,guard
assert 'sendSmsOnlyV664(' not in s
assert s.count(original)==1
assert s.count('v852ShadowAfterNormalReport(route)')==1

path.write_text(s,encoding="utf-8")
gp.write_text(g,encoding="utf-8")
sp.write_text(r,encoding="utf-8")
print("V85.2 OCR LAB: every third image shadow, delayed >=2.2s post-report, 1 fresh + 3 shared on identical bitmap; original OCR/route/send preserved.")
