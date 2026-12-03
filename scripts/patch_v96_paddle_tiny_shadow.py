"""V96 PaddleOCR v6 Tiny ONNX shadow: preserve all V91 send decisions."""
from pathlib import Path
import xml.etree.ElementTree as ET

def once(src: str, old: str, new: str) -> str:
    assert src.count(old) == 1, (old[:150], src.count(old))
    return src.replace(old, new, 1)

svc_path = Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gradle_path = Path("app/build.gradle.kts")
settings_path = Path("settings.gradle.kts")
strings_path = Path("app/src/main/res/values/strings.xml")
svc = svc_path.read_text(encoding="utf-8")
gradle = gradle_path.read_text(encoding="utf-8")
settings = settings_path.read_text(encoding="utf-8")
strings = strings_path.read_text(encoding="utf-8")

assert "V91 IMAGEM |" in svc and "V91 BUILD |" in svc
assert "RR96_PADDLE" not in svc
assert Path("ppocr-sdk/src/main/java/com/paddle/ocr/PaddleOCR.kt").exists()
assert Path("ppocr-sdk/src/main/assets/models/det/inference.onnx").stat().st_size > 100_000
assert Path("ppocr-sdk/src/main/assets/models/rec/inference.onnx").stat().st_size > 100_000
assert Path("ppocr-sdk/src/main/assets/models/rec/inference.yml").exists()

settings = once(settings, 'include(":app")', 'include(":app")\ninclude(":ppocr-sdk")')
gradle = once(gradle, 'applicationIdSuffix = ".s24releasev91"', 'applicationIdSuffix = ".s24paddlev96"')
gradle = once(gradle, "        versionCode = 91\n", "        versionCode = 96\n")
gradle = once(gradle, '        versionName = "91.0"\n', '        versionName = "96.0"\n')
gradle = once(gradle, 'dependencies {\n', '''dependencies {
    implementation(project(":ppocr-sdk"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
''')
strings = once(strings,"Rota Rápida (S24 V91)</string>","Rota Rápida (S24 V96 PADDLE)</string>")
strings = once(strings,"Rota Rápida (S24 V91) — WhatsApp","Rota Rápida (S24 V96 PADDLE) — WhatsApp")
ET.fromstring(strings)

svc=once(svc, "    private var v91SourceWidth = 0\n",'''    // V96: deferred inference outside the critical path and completely read-only.
    private var v96SampleCount = 0
    private val v96Paddle by lazy { PaddleShadowV96(applicationContext) }
    private var v91SourceWidth = 0
''')

start = svc.index("    private fun readDenseBairroFirst(")
end = svc.index("    private fun readDenseFullFallback(", start)
block = svc[start:end]
block = once(block, "        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))\n",'''
        // Compare same bairro bitmap on every third dense image, strictly AFTER
        // the V91 route/send operations. Never change recognizer or callbacks.
        if ((++v96SampleCount % 3) == 0) {
            val v96CopyAt = SystemClock.elapsedRealtime()
            val v96Copy = try {
                bairroBitmap.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) { null }
            val v96CopyMs = SystemClock.elapsedRealtime() - v96CopyAt
            if (v96Copy != null) {
                handler.postDelayed({
                    if (processing) {
                        try { v96Copy.recycle() } catch (_: Throwable) {}
                        android.util.Log.i("RR96_PADDLE",
                            "V96 PADDLE | pulado=ROTA_ATIVA | decisao=V91_ORIGINAL")
                    } else {
                        v96Paddle.sample(v96Copy, idNeighborhood, v96CopyMs)
                    }
                }, 2000L)
            }
        }
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
''')
svc = svc[:start] + block + svc[end:]
svc=once(svc, '            appendLine("V91 IMAGEM | original="+v91SourceWidth',
'''            appendLine("V96 PADDLE | motor=PP-OCRv6_tiny_ONNX | amostra=1/3 | decisao=V91_ORIGINAL | logcat=RR96_PADDLE")
            appendLine("V91 IMAGEM | original="+v91SourceWidth''')
assert svc.count("recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))") == 1
assert "v96Paddle.sample(v96Copy, idNeighborhood, v96CopyMs)" in svc
for marker in ["ModalFilter.filter(","hasExactNativeRouteProofV70(","readDenseCageOnly(","verifySendResult(route, 0, 0)"]:
    assert marker in svc, marker
assert "sendSmsOnlyV664(" not in svc

svc_path.write_text(svc,encoding="utf-8")
gradle_path.write_text(gradle,encoding="utf-8")
settings_path.write_text(settings,encoding="utf-8")
strings_path.write_text(strings,encoding="utf-8")
print("V96 Paddle v6 Tiny ONNX shadow integrated. Original ML Kit route/send untouched.")
