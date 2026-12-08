from pathlib import Path

# Experimental A/B: reduce only the first (neighborhood) OCR bitmap to 80%.
# The cage OCR, priority rules, MediaStore, and send path remain unchanged.
# Safe fallback: if neighborhood isn't recognized, use the existing full dense OCR.
p = Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s = p.read_text(encoding="utf-8")

old = """        val bairroBitmap = try {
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
"""
new = """        // V85 TURBO A/B: test a smaller ML Kit input, preserving row coordinates.
        val bairroOcrScale = 0.80f
        val bairroBitmap = try {
            val rawBairro = Bitmap.createBitmap(
                denseBitmap,
                x1,
                0,
                bairroWidth,
                denseBitmap.height
            )
            val scaledBairro = Bitmap.createScaledBitmap(
                rawBairro,
                (rawBairro.width * bairroOcrScale).toInt().coerceAtLeast(1),
                (rawBairro.height * bairroOcrScale).toInt().coerceAtLeast(1),
                true
            )
            if (scaledBairro !== rawBairro) rawBairro.recycle()
            scaledBairro
        } catch (_: Throwable) {
            null
        }
"""
assert s.count(old) == 1, "Unexpected Bairro crop implementation"
s=s.replace(old,new,1)
old_hit="""                        centerY = (box.top + box.bottom) / 2,
                        top = box.top,
"""
new_hit="""                        centerY = ((box.top + box.bottom) / (2f * bairroOcrScale)).toInt()
                            .coerceIn(0, denseBitmap.height - 1),
                        top = (box.top / bairroOcrScale).toInt(),
"""
assert s.count(old_hit)==1, "Expected bairro hit center/top not found"
s=s.replace(old_hit,new_hit,1)
# Diagnostic marker, without changing correctness or the send logic.
old_diag='        val started = SystemClock.elapsedRealtime()\n\n        // Comeca o OCR imediatamente; evita SharedPreferences no caminho critico.\n'
new_diag='        val started = SystemClock.elapsedRealtime()\n        android.util.Log.i("RR_BAIRRO_AB", "scale=0.80 input=${bairroBitmap.width}x${bairroBitmap.height} source=${bairroWidth}x${denseBitmap.height}")\n\n        // Comeca o OCR imediatamente; evita SharedPreferences no caminho critico.\n'
# This workflow's base does not necessarily include IMAGE TURBO RAW; allow either position.
if old_diag in s:
    s=s.replace(old_diag,new_diag,1)
else:
    old_diag='        val started = SystemClock.elapsedRealtime()\n        Prefs.setStatus(\n'
    if old_diag in s:
        s=s.replace(old_diag,'        val started = SystemClock.elapsedRealtime()\n        android.util.Log.i("RR_BAIRRO_AB", "scale=0.80 input=${bairroBitmap.width}x${bairroBitmap.height} source=${bairroWidth}x${denseBitmap.height}")\n        Prefs.setStatus(\n',1)
    else:
        raise AssertionError("Bairro OCR instrumentation anchor missing")

p.write_text(s, encoding="utf-8")
print("V85 experimental bairro OCR input scale 0.80 (fallback original preserved)")
