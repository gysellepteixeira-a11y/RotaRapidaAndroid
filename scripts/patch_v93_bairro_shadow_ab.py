"""V93: shadow-only A/B OCR for dense bairro. Route decision stays V91."""
from pathlib import Path
import xml.etree.ElementTree as ET

def once(s,a,b):
    assert s.count(a)==1,(a[:120],s.count(a))
    return s.replace(a,b,1)

gp=Path("app/build.gradle.kts")
sp=Path("app/src/main/res/values/strings.xml")
kp=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=gp.read_text(encoding="utf-8")
strings=sp.read_text(encoding="utf-8")
s=kp.read_text(encoding="utf-8")
assert "V91 IMAGEM |" in s and "V91 BUILD |" in s
assert "V93 SHADOW" not in s
assert 'applicationIdSuffix = ".s24releasev91"' in g
g=once(g,'applicationIdSuffix = ".s24releasev91"','applicationIdSuffix = ".s24shadowv93"')
g=once(g,"        versionCode = 91\n","        versionCode = 93\n")
g=once(g,'        versionName = "91.0"\n','        versionName = "93.0"\n')
strings=once(strings,"Rota Rápida (S24 V91)</string>","Rota Rápida (S24 V93 SHADOW)</string>")
strings=once(strings,"Rota Rápida (S24 V91) — WhatsApp","Rota Rápida (S24 V93 SHADOW) — WhatsApp")
ET.fromstring(strings)

# Strict containment limits the change to the dense-bairro callback only.
begin="    private fun readDenseBairroFirst(\n"
end="    private fun readDenseFullFallback(\n"
assert s.count(begin)==1 and s.count(end)==1
i=s.index(begin);j=s.index(end,i)
part=s[i:j]
old='        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))\n'
assert part.count(old)==1
new='''        // V93 SHADOW: one in three dense images; original bitmap remains the
        // only OCR input used by route choice. Snapshot is independent.
        val v93Snapshot = if ((++v93DenseCounter % 3) == 0) {
            try { bairroBitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false) }
            catch (_: Throwable) { null }
        } else null
        val v93OriginalStarted = SystemClock.elapsedRealtime()
        val v93OriginalTask = recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
        v93OriginalTask.addOnCompleteListener { originalTask ->
            if (v93Snapshot != null) {
                val baseline = if (originalTask.isSuccessful) {
                    originalTask.result.text
                } else ""
                val baselineMs = SystemClock.elapsedRealtime()-v93OriginalStarted
                // Schedule beyond normal send, so alternative cannot compete
                // with the bairro/gaiola OCR or change chosen route.
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    runBairroShadowV93(v93Snapshot, baseline, baselineMs)
                }, 1800L)
            }
        }
        v93OriginalTask
'''
part=once(part,old,new)
s=s[:i]+part+s[j:]

helper='''    private var v93DenseCounter = 0

    // V93 diagnostic only: NEVER feed the result back to the parser or sender.
    private fun runBairroShadowV93(
        source: Bitmap, baseline: String, baselineMs: Long
    ) {
        // If a new route is in progress, do not compete for its CPU.
        if (processing || v84Destroyed) {
            try { source.recycle() } catch (_: Throwable) {}
            android.util.Log.i("RR93_SHADOW", "V93 SHADOW | skipped=BUSY_OR_DESTROYED")
            return
        }
        val ratio = if ((v93DenseCounter / 3) % 2 == 0) 0.90f else 0.80f
        val width = kotlin.math.max(1, (source.width * ratio).toInt())
        val height = kotlin.math.max(1, (source.height * ratio).toInt())
        var scaled: Bitmap? = null
        val prepAt = SystemClock.elapsedRealtime()
        try {
            val shadowBitmap = Bitmap.createScaledBitmap(source, width, height, true)
            scaled = shadowBitmap
            val prepMs = SystemClock.elapsedRealtime() - prepAt
            try { source.recycle() } catch (_: Throwable) {}
            val input = InputImage.fromBitmap(shadowBitmap, 0)
            val originalLines = baseline.split("\\n").map { RouteParser.normalize(it) }
                .filter { it.length >= 4 }.toSet()
            val activeBitmap = shadowBitmap
            val at = SystemClock.elapsedRealtime()
            recognizer.process(input).addOnCompleteListener { alternative ->
                val ms = SystemClock.elapsedRealtime()-at
                try {
                    val altText = if (alternative.isSuccessful) alternative.result.text else ""
                    val altLines = altText.split("\\n").map { RouteParser.normalize(it) }
                        .filter { it.length >= 4 }.toSet()
                    val retained = originalLines.intersect(altLines).size
                    android.util.Log.i("RR93_SHADOW",
                        "V93 SHADOW | scale="+(ratio*100).toInt()+"%"+
                        " | originalOCR="+baselineMs+"ms"+
                        " | altOCR="+ms+"ms | preparo="+prepMs+"ms"+
                        " | linhasOriginal="+originalLines.size+
                        " | linhasAlt="+altLines.size+
                        " | linhasEmComum="+retained+
                        " | sucesso="+alternative.isSuccessful+
                        " | decisao=V91_ORIGINAL")
                } finally {
                    try { activeBitmap.recycle() } catch (_: Throwable) {}
                }
            }
        } catch (e: Throwable) {
            try { source.recycle() } catch (_: Throwable) {}
            try { scaled?.recycle() } catch (_: Throwable) {}
            android.util.Log.w("RR93_SHADOW", "V93 SHADOW | falhou="+e.javaClass.simpleName)
        }
    }

'''
anchor="    private var v91SourceWidth = 0\n"
s=once(s,anchor,helper+anchor)
assert 'v93OriginalTask\n                .addOnSuccessListener' in s or 'v93OriginalTask\n            .addOnSuccessListener' in s, "Original success chain not preserved"
assert 'v93OriginalTask' in s
assert s.count("recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))")==1
assert 'readMediaOriginalFull(media, source)' in s
assert 'sendSmsOnlyV664(' not in s
# Add a report marker but shadow results go to logcat after the send.
marker='            appendLine("V91 IMAGEM | original="+v91SourceWidth'
assert s.count(marker)==1
at=s.index("\n",s.index(marker))
s=s[:at+1]+'            appendLine("V93 SHADOW | 1_em_3 | escala=80_ou_90 | decisao=V91_ORIGINAL | resultados=LOGCAT_RR93_SHADOW")\n'+s[at+1:]
gp.write_text(g,encoding="utf-8")
sp.write_text(strings,encoding="utf-8")
kp.write_text(s,encoding="utf-8")
print("V93 SHADOW: isolated, original route OCR unchanged; 1/3 images shadow OCR after send.")
