"""V85.12 B: ML Kit default executor with V85.11 comparable OCR instrumentation.
Exactly one processing difference: the configured ML Kit executor.
ADPF wrapper remains in source but receives no OCR jobs in mode B.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src,a,b):
    n=src.count(a)
    assert n==1,(a[:100],n)
    return src.replace(a,b,1)
s=once(s,
    'TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v859OcrHintExecutor).build())',
    'TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)'
)
# V85.11's diagnostic remains; default executor produces no custom worker jobs.
a=s.index("    private fun idReport(")
b=s.index("    private fun ",a+25)
t=s[a:b]
t=once(t,'            appendLine("RESUMO")','''            appendLine("V85.12 AB | modo=B_DEFAULT_MLKIT | customExecutor=false | ADPF_OCROFF=true")
            appendLine("RESUMO")''')
s=s[:a]+t+s[b:]
gradle=once(gradle,'applicationIdSuffix = ".s24ocrdiagv8511"','applicationIdSuffix = ".s24ocrdefaultv8512"')
gradle=once(gradle,'versionCode = 8511','versionCode = 8512')
gradle=once(gradle,'versionName = "85.11-s24-ocr-deep-diagnostic"','versionName = "85.12-s24-default-mlkit-ab"')
assert strings.count("Rota Rápida (S24 V85.11 OCR DIAG)")==2
strings=strings.replace("Rota Rápida (S24 V85.11 OCR DIAG)","Rota Rápida (S24 V85.12 B DEFAULT)")
ET.fromstring(strings)
for marker in ('readDenseCageOnly(','verifySendResult(route, 0, 0)','runOcrWarmV66()','v8511BairroCallbackWall','v858ConfirmEditorItems(root)'):
    assert marker in s,marker
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.12 B: ML Kit default executor; exact OCR inputs, warm, UI, sends preserved")
