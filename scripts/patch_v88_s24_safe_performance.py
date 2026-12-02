from pathlib import Path
import re
root=Path("app/src/main/java/com/gy/rotarapida")
p=root/"WhatsRouteAccessibilityService.kt"
q=root/"RouteParser.kt"
s=p.read_text(encoding="utf-8")
t=q.read_text(encoding="utf-8")
def once(src,old,new):
    assert src.count(old)==1, ("V88 anchor",old,src.count(old))
    return src.replace(old,new,1)

# Exact same matcher and guard, but normalize each raw string once per callback.
# No recognition model, crop, row association, priority, modal or send change.
old='''    private fun priorityFor(text: String): Pair<Int, String>? {
        val normalized = normalize(text)
'''
new='''    private fun priorityFor(text: String): Pair<Int, String>? =
        matchPriorityNormalizedV88(normalize(text))

    internal fun matchPriorityNormalizedV88(normalized: String): Pair<Int, String>? {
'''
t=once(t,old,new)
t=once(t,"    private fun isFeuRosaNormalizedV684(n: String): Boolean {",
         "    internal fun isFeuRosaNormalizedV684(n: String): Boolean {")
a=s.index("    private fun readDenseBairroFirst(")
z=s.index("\n    private fun readDenseFullFallback(",a)
block=s[a:z]
block=once(block,"                val v79FeuRows=HashMap<String, Boolean>()\n",'''                val v79FeuRows=HashMap<String, Boolean>()
                val v88Norm=HashMap<String, String>()
                fun normalizedV88(raw: String): String =
                    v88Norm.getOrPut(raw) { RouteParser.normalize(raw) }
''')
block=once(block,"matchBairroFirstPriority(rawText).also { v79Matches[rawText]=it }",
           "RouteParser.matchPriorityNormalizedV88(normalizedV88(rawText)).also { v79Matches[rawText]=it }")
block=once(block,"RouteParser.isFeuRosaRowV684(line.text) }) continue",
           "RouteParser.isFeuRosaNormalizedV684(normalizedV88(line.text)) }) continue")
s=s[:a]+block+s[z:]

# ADPF: optional cooperative OS scheduling, not a frequency/affinity lock.
# Keep the existing foreground worker and exact recognition operations.
# Session state only accessed by the dedicated executor worker.
s=once(s,'    @Volatile private var v87OcrWorkerReport="NOT_RUN"\n','''    @Volatile private var v87OcrWorkerReport="NOT_RUN"
    @Volatile private var v88HintState="NOT_RUN"
    private val v88HintSession=ThreadLocal<android.os.PerformanceHintManager.Session?>()
    @Volatile private var v88HintUnsupported=false

    private fun v88CloseHint() {
        try { v88HintSession.get()?.close() } catch (_: Exception) {}
        v88HintSession.remove()
    }

    private fun v88BeginHint() {
        if(android.os.Build.VERSION.SDK_INT<31 || v88HintUnsupported) {
            v88HintState="UNAVAILABLE"
            return
        }
        if(v87Thermal()>=2) {
            v88CloseHint()
            v88HintState="THERMAL_SKIP"
            return
        }
        if(v88HintSession.get()!=null) return
        try {
            val manager=getSystemService(android.os.PerformanceHintManager::class.java)
            val session=manager?.createHintSession(
                intArrayOf(android.os.Process.myPid(),android.os.Process.myTid()),50_000_000L)
            v88HintSession.set(session)
            if(session==null) {
                v88HintUnsupported=true
                v88HintState="UNAVAILABLE"
            } else {
                v88HintState="ACTIVE"
            }
        } catch (_: Exception) {
            v88HintUnsupported=true
            v88HintState="UNAVAILABLE"
        }
    }
''')
s=once(s,'''                work.run()
            }, "RR-S24-OCR")''','''                try { work.run() } finally { v88CloseHint() }
            }, "RR-S24-OCR")''')
s=once(s,'''            try {
                work.run()
            } finally {
                v87OcrWorkerReport=''','''            v88BeginHint()
            val v88At=System.nanoTime()
            try {
                work.run()
            } finally {
                if(android.os.Build.VERSION.SDK_INT>=31) {
                    try {
                        v88HintSession.get()?.reportActualWorkDuration((System.nanoTime()-v88At).coerceAtLeast(1L))
                    } catch (_: Exception) {
                        v88CloseHint()
                        v88HintUnsupported=true
                        v88HintState="REPORT_UNAVAILABLE"
                    }
                }
                v87OcrWorkerReport=''')
# Do not add new OCR calls. Keep V87's same warm cadence and thermal gates.
s=once(s,'            appendLine("V87 S24 OCR | executor=DEDICATED | thermalInicio="+v87ThermalAtImage+" | thermalFim="+v87Thermal()+" | ultimoWorker="+v87OcrWorkerReport)\n',
'''            appendLine("V87 S24 OCR | executor=DEDICATED | thermalInicio="+v87ThermalAtImage+" | thermalFim="+v87Thermal()+" | ultimoWorker="+v87OcrWorkerReport)
            appendLine("V88 SAFE | ADPF="+v88HintState+" | target=50ms | parser=EXACT_SHARED_NORMALIZE | OCR=UNCHANGED | fallback=UNCHANGED")
''')
# The earlier CI tests require the original public Feu Rosa guard and the
# original matcher in other paths. Preserve both, plus all original fallbacks.
for marker in ["UltraThinProofV80.accept(route,screenItems)","ModalFilter.filter(","V69 GRUPO FECHADO","hasExactNativeRouteProofV70(","isFeuRosaNormalizedV684","readMediaOriginalFull(media)","readDenseCageOnly(","verifySendResult(route, 0, 0)","V84 AB"]:
    assert marker in s,marker
assert "sendSmsOnlyV664(" not in s
assert "fun isFeuRosaRowV684(" in t
p.write_text(s,encoding="utf-8")
q.write_text(t,encoding="utf-8")
g=Path("app/build.gradle.kts")
x=g.read_text(encoding="utf-8")
g.write_text(once(x,'applicationIdSuffix = ".s24ocrv87"','applicationIdSuffix = ".s24safev88"'),encoding="utf-8")
g=Path("app/src/main/res/values/strings.xml")
x=g.read_text(encoding="utf-8")
g.write_text(once(x,"Rota Rápida (S24 V87)","Rota Rápida (S24 V88)"),encoding="utf-8")
# Verify the public/raw and normalized paths agree across dynamic priorities.
test=Path("app/src/test/java/com/gy/rotarapida/V88NormalizedPriorityTest.kt")
test.parent.mkdir(parents=True,exist_ok=True)
test.write_text(r'''package com.gy.rotarapida

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class V88NormalizedPriorityTest {
    @Test fun exactGuardAndPriority() {
        val configs=listOf(
            listOf("Rosário de Fátima","Mata da Praia","Morada de Laranjeiras","Eurico"),
            listOf("Valparaiso","Colina de Laranjeiras","Praia da Baleia","Manoel Plaza","Feu Rosa"),
            listOf("Mata da Praia","Rosário","Jardim América","Morada de Laranjeiras"))
        val samples=listOf("Feu Rosa","Fev Roza","Rosa rio","Rosário de Fátima","de Fátima",
            "Mata da Praia","Morada de Laranjeiras","Valparaiso","Colina","Eurico","",
            "A-26 Mata da Praia","Jardim América","ROSARIO","Rosa","plaza","Praia da Baleia")
        val rng=Random(88)
        try {
            for(config in configs) {
                RouteParser.configurePriorities(config)
                val fuzz=List(500) {
                    val base=samples[rng.nextInt(samples.size)]
                    if(base.isEmpty()) base else base.replaceRange(rng.nextInt(base.length).let { it..it }, " ")
                }
                for(raw in samples+fuzz) {
                    val norm=RouteParser.normalize(raw)
                    assertEquals(raw,RouteParser.matchPriority(raw),RouteParser.matchPriorityNormalizedV88(norm))
                    assertEquals(raw,RouteParser.isFeuRosaRowV684(raw),RouteParser.isFeuRosaNormalizedV684(norm))
                }
            }
        } finally {
            RouteParser.configurePriorities(listOf("Eurico","Rosario","Manoel Plaza","Mata da Praia","Praia da Baleia","Morada de Laranjeiras"))
        }
    }
}
''',encoding="utf-8")
print("V88 SAFE: identical crops, recognizer and fallbacks; exact shared normalization, optional ADPF, image diagnostics.")
