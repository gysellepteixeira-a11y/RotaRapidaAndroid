"""V85.9 TURBO OCR80 test: only shrink Bairro OCR input, retaining V85.9 UI and features."""
from pathlib import Path
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")

def once(src, old, new):
    n=src.count(old)
    assert n == 1, (old[:90], n)
    return src.replace(old, new, 1)

s=once(s, '''        val bairroBitmap = try {
            Bitmap.createBitmap(
                denseBitmap,
                x1,
                0,
                bairroWidth,
                denseBitmap.height
            )
        } catch (_: Throwable) {
            null
        }
''', '''        // V85.9 OCR80: only scale the input for Bairro recognition.
        // Keep the original denseBitmap for Gaiola and existing fallbacks.
        val bairroOcrScale = 0.80f
        val bairroBitmap = try {
            val originalBairro = Bitmap.createBitmap(
                denseBitmap,
                x1,
                0,
                bairroWidth,
                denseBitmap.height
            )
            val scaledBairro = Bitmap.createScaledBitmap(
                originalBairro,
                (originalBairro.width * bairroOcrScale).toInt().coerceAtLeast(1),
                (originalBairro.height * bairroOcrScale).toInt().coerceAtLeast(1),
                true
            )
            if (scaledBairro !== originalBairro) originalBairro.recycle()
            scaledBairro
        } catch (_: Throwable) {
            null
        }
''')

s=once(s, '''                        centerY = (box.top + box.bottom) / 2,
                        top = box.top,
''', '''                        // Undo scaling: cage crop uses coordinates of denseBitmap.
                        centerY = ((box.top + box.bottom) / (2f * bairroOcrScale)).toInt()
                            .coerceIn(0, denseBitmap.height - 1),
                        top = (box.top / bairroOcrScale).toInt(),
''')
gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24turbov859ocr80"')
gradle=once(gradle,'versionCode = 859','versionCode = 85980')
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.9-s24-adpf-ocr80"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V85.9 TURBO OCR80)")
ET.fromstring(strings)
assert "v859OcrHintExecutor" in s
assert "recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))" in s
assert "readDenseCageOnly(" in s
p.write_text(s, encoding="utf-8")
g.write_text(gradle, encoding="utf-8")
r.write_text(strings, encoding="utf-8")
print("V85.9 Turbo OCR80 applied, UI and send unchanged; different package suffix")
