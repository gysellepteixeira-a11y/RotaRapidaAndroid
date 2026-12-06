"""S24 V85.7: one persistent, foreground-priority executor for ML Kit.
Applies AFTER V85.6 FD-first. No changes to image pixels, warm, crop or send.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")

def once(src,old,new):
    count=src.count(old)
    assert count==1,(old[:150],count)
    return src.replace(old,new,1)

# The recognizer and the warm share the same existing TextRecognizer instance.
# This only changes the executor given to the ML Kit SDK. Core worker persists
# until AccessibilityService.onDestroy() so no thread is recreated per image.
s=once(s,'''    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }''',
'''    private val v857OcrExecutor=java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread({
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND)
            } catch (_: SecurityException) {}
            task.run()
        }, "RR-S24-V857-OCR")
    }
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.Builder().setExecutor(v857OcrExecutor).build())
    }''')

# Preserve the original recognizer shutdown and then stop our service-owned worker.
s=once(s,"        recognizer.close()","        recognizer.close()\n        v857OcrExecutor.shutdown()")

gradle=once(gradle,'applicationIdSuffix = ".s24fdv856"','applicationIdSuffix = ".s24ocrv857"')
gradle=once(gradle,'versionCode = 856','versionCode = 857')
gradle=once(gradle,'versionName = "85.6-s24-fd-first"','versionName = "85.7-s24-ocr-foreground"')
assert strings.count("Rota Rápida (S24 V85.6 FD FIRST)")==2
strings=strings.replace("Rota Rápida (S24 V85.6 FD FIRST)","Rota Rápida (S24 V85.7 OCR FOREGROUND)")
ET.fromstring(strings)

for marker in ('val streamFirst=false','recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))',
    'verifySendResult(route, 0, 0)','ModalFilter.filter(','isFeuRosaRowV684',
    'V69 GRUPO FECHADO','readMediaOriginalFull(media)'):
    assert marker in s,marker
assert s.count('v857OcrExecutor.shutdown()')==1
assert s.count('setExecutor(v857OcrExecutor)')==1
assert s.count('THREAD_PRIORITY_FOREGROUND')==1
assert "sendSmsOnlyV664(" not in s

p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.7: unchanged V85.6 FD-first and routing, ML Kit foreground executor only.")
