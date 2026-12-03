"""V95 controlled test: replace the V94 zero-row matcher with row-grid diagnostic.

The production OCR and send pipeline inherited from V91 is untouched.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

def once(src, old, new):
    assert src.count(old) == 1, (old[:120], src.count(old))
    return src.replace(old, new, 1)

service=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gradle=Path("app/build.gradle.kts")
strings=Path("app/src/main/res/values/strings.xml")
s=service.read_text(encoding="utf-8")
g=gradle.read_text(encoding="utf-8")
t=strings.read_text(encoding="utf-8")
assert Path("app/src/main/java/com/gy/rotarapida/VisualBairroV95.kt").exists()
assert 'V94 VISUAL |' in s and 'V91 IMAGEM |' in s

g=once(g,'applicationIdSuffix = ".s24visualv94"','applicationIdSuffix = ".s24visualv95"')
g=once(g,"        versionCode = 94\n","        versionCode = 95\n")
g=once(g,'        versionName = "94.0"\n','        versionName = "95.0"\n')
t=once(t,"Rota Rápida (S24 V94 VISUAL)</string>","Rota Rápida (S24 V95 VISUAL)</string>")
t=once(t,"Rota Rápida (S24 V94 VISUAL) — WhatsApp","Rota Rápida (S24 V95 VISUAL) — WhatsApp")
ET.fromstring(t)

a=s.index('    // V94: no recognition result')
b=s.index('    private var v91SourceWidth = 0',a)
old=s[a:b]
new='''    // V95: never supply visual candidate to the parser or sender.
    private fun runVisualShadowV95(
        sample: Bitmap, copyMs: Long, expectedRows: Int, baseline: String
    ) {
        try {
            if (processing) {
                android.util.Log.i("RR95_VISUAL",
                    "V95 VISUAL | pulado=OCUPADO_NOVA_ROTA")
                return
            }
            val candidates = Prefs.neighborhoods(this)
            val result = VisualBairroV95.evaluate(sample, candidates, expectedRows)
            val equal = RouteParser.normalize(result.candidate) ==
                RouteParser.normalize(baseline)
            android.util.Log.i("RR95_VISUAL",
                "V95 VISUAL | candidatos="+candidates.size+
                " | esperadoLinhas="+expectedRows+
                " | candidato="+result.candidate+
                " | OCRoriginal="+baseline+
                " | igual="+equal+
                " | confiavel="+result.confident+
                " | pontuacao="+String.format(java.util.Locale.US,"%.3f",result.score)+
                " | segundo="+String.format(java.util.Locale.US,"%.3f",result.runnerUp)+
                " | linhasExaminadas="+result.examinedRows+
                " | linhasUtilizaveis="+result.usableRows+
                " | pixelsTexto="+result.foregroundPixels+
                " | linhaY="+result.y+
                " | copia="+copyMs+"ms"+
                " | deteccao="+result.elapsedMs+"ms"+
                " | modo="+result.status+
                " | decisao=V91_ORIGINAL")
        } catch (e: Throwable) {
            android.util.Log.w("RR95_VISUAL",
                "V95 VISUAL | erro="+e.javaClass.simpleName)
        } finally {
            try { sample.recycle() } catch (_: Throwable) {}
        }
    }

'''
s=once(s,old,new)
# Delayed report must capture the correct original OCR bairro text and row count
# before later images start. Sampling remains 1 in 3, with no effect on send.
s=once(s,'''                handler.postDelayed({
                    runVisualShadowV94(v94Copy, v94CopyMs)
                }, 1600L)
''','''                val expectedRowsV95 = v74DetectedRows
                handler.postDelayed({
                    runVisualShadowV95(
                        v94Copy, v94CopyMs, expectedRowsV95, idNeighborhood
                    )
                }, 1600L)
''')
s=once(s,'''            appendLine("V94 VISUAL | comparador=GLIFOS_RENDERIZADOS | a_cada=3 | decisao=V91_ORIGINAL | resultados=LOGCAT_RR94_VISUAL")
''','''            appendLine("V95 VISUAL | comparador=ROW_GRID_LOCAL_CONTRAST | a_cada=3 | decisao=V91_ORIGINAL | resultados=LOGCAT_RR95_VISUAL")
''')
assert 'runVisualShadowV94(' not in s
assert 'runVisualShadowV95(' in s
assert s.count('recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))')==1
assert 'ModalFilter.filter(' in s
assert 'hasExactNativeRouteProofV70(' in s
assert 'sendSmsOnlyV664(' not in s
service.write_text(s,encoding="utf-8")
gradle.write_text(g,encoding="utf-8")
strings.write_text(t,encoding="utf-8")
print("V95 row-grid shadow only; V91 OCR, selection, fallback, and send unchanged")
