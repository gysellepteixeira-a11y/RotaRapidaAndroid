"""Patch V91 release into V94 visual-bairro shadow experiment (no routing changes)."""
from pathlib import Path
import xml.etree.ElementTree as ET

def once(src, old, new):
    assert src.count(old) == 1, (old[:100],src.count(old))
    return src.replace(old, new, 1)

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
st=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=st.read_text(encoding="utf-8")
assert 'V91 IMAGEM |' in s and 'V91 BUILD |' in s
assert 'V94 VISUAL' not in s
assert Path("app/src/main/java/com/gy/rotarapida/VisualBairroV94.kt").exists()

gradle=once(gradle,'applicationIdSuffix = ".s24releasev91"','applicationIdSuffix = ".s24visualv94"')
gradle=once(gradle,"        versionCode = 91\n","        versionCode = 94\n")
gradle=once(gradle,'        versionName = "91.0"\n','        versionName = "94.0"\n')
strings=once(strings,"Rota Rápida (S24 V91)</string>","Rota Rápida (S24 V94 VISUAL)</string>")
strings=once(strings,"Rota Rápida (S24 V91) — WhatsApp","Rota Rápida (S24 V94 VISUAL) — WhatsApp")
ET.fromstring(strings)

s=once(s,"    private var v91SourceWidth = 0\n",'''    private var v94VisualSamples = 0

    // V94: no recognition result from here is used for navigation or sending.
    private fun runVisualShadowV94(sample: Bitmap, copyMs: Long) {
        try {
            if (processing || !Prefs.isEnabled(this) || !Prefs.searchArmed(this)) {
                android.util.Log.i("RR94_VISUAL", "V94 VISUAL | pulado=OCUPADO_OU_DESARMADO")
                return
            }
            val configured = Prefs.neighborhoods(this)
            val result = VisualBairroV94.evaluate(sample, configured)
            // Only read idNeighborhood after the original OCR/route completed.
            val baseline = idNeighborhood
            val same = RouteParser.normalize(result.candidate) == RouteParser.normalize(baseline)
            android.util.Log.i("RR94_VISUAL",
                "V94 VISUAL | candidatos="+configured.size+
                " | candidato="+result.candidate+
                " | OCRoriginal="+baseline+
                " | igual="+same+
                " | confiavel="+result.confident+
                " | pontuacao="+String.format(java.util.Locale.US,"%.3f",result.score)+
                " | segundo="+String.format(java.util.Locale.US,"%.3f",result.runnerUp)+
                " | linhas="+result.rows+
                " | linhaY="+result.y+
                " | copia="+copyMs+"ms"+
                " | deteccao="+result.elapsedMs+"ms"+
                " | decisao=V91_ORIGINAL")
        } catch (e: Throwable) {
            android.util.Log.w("RR94_VISUAL","V94 VISUAL | erro="+e.javaClass.simpleName)
        } finally {
            try { sample.recycle() } catch (_: Throwable) {}
        }
    }

    private var v91SourceWidth = 0
''')
start=s.index("    private fun readDenseBairroFirst(")
end=s.index("    private fun readDenseFullFallback(",start)
block=s[start:end]
old="        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))\n"
new='''        // V94 visual comparison: captured at most once per three dense tables.
        // Never changes the Bitmap sent to ML Kit or the success/error callbacks.
        if ((++v94VisualSamples % 3) == 0) {
            val v94CopyAt = SystemClock.elapsedRealtime()
            val v94Copy = try {
                bairroBitmap.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) { null }
            val v94CopyMs = SystemClock.elapsedRealtime() - v94CopyAt
            if (v94Copy != null) {
                handler.postDelayed({
                    runVisualShadowV94(v94Copy, v94CopyMs)
                }, 1600L)
            }
        }
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
'''
block=once(block,old,new)
s=s[:start]+block+s[end:]
s=once(s,'            appendLine("V91 IMAGEM | original="+v91SourceWidth',
'''            appendLine("V94 VISUAL | comparador=GLIFOS_RENDERIZADOS | a_cada=3 | decisao=V91_ORIGINAL | resultados=LOGCAT_RR94_VISUAL")
            appendLine("V91 IMAGEM | original="+v91SourceWidth''')

assert s.count("recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))") == 1
assert s.count("readDenseCageOnly(") >= 2
assert 'ModalFilter.filter(' in s
assert 'hasExactNativeRouteProofV70(' in s
assert 'sendSmsOnlyV664(' not in s
assert 'v94VisualSamples' in s and "runVisualShadowV94(v94Copy, v94CopyMs)" in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
st.write_text(strings,encoding="utf-8")
print("V94 VISUAL shadow-only; original ML Kit OCR and route send unchanged.")
